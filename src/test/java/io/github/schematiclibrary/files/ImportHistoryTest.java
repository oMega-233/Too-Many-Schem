package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.Prepared;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.SearchOptions;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class ImportHistoryTest {
    @TempDir Path root;

    @Test void mergePreservesBinaryAndTextBytesAndOneUndoAfterRestartRestoresTheReplacedOriginal() throws Exception {
        Path old = Files.createDirectory(root.resolve("old")), incoming = Files.createDirectory(root.resolve("incoming"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old version", 0), newBytes = schematic("New version", 0, 1), secondBytes = schematic("Second new", 3);
        Path oldFile = old.resolve("old.msch"); Files.write(oldFile, oldBytes);
        Path newFile = incoming.resolve("new.msch"); Files.write(newFile, newBytes);
        byte[] txt = ("\uFEFFmsch: " + Base64.getEncoder().encodeToString(secondBytes) + "\r\n").getBytes(StandardCharsets.UTF_8);
        Path txtFile = incoming.resolve("second.txt"); Files.write(txtFile, txt);
        SchematicInput oldInput = input(oldFile), newInput = input(newFile), txtInput = input(txtFile);
        MergePlan plan = compared(incoming, List.of(oldInput), List.of(newInput, txtInput)).choose(newInput.id(), true);
        OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
        ArchiveService archive = new ArchiveService(data.resolve("archive-history"));
        ImportHistory history = new ImportHistory(data.resolve("import-history"), archive, log);

        ImportHistory.Record merged = history.commitMerge(plan, old, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();

        assertEquals(ArchiveStatus.APPLIED, merged.status());
        assertEquals(2, merged.files().size());
        Path copiedBinary = old.resolve("incoming/new.msch"), copiedText = old.resolve("incoming/second.txt");
        assertArrayEquals(newBytes, Files.readAllBytes(copiedBinary));
        assertArrayEquals(txt, Files.readAllBytes(copiedText));
        assertEquals(1, merged.archives().size());
        ImportHistory restarted = new ImportHistory(data.resolve("import-history"),
            new ArchiveService(data.resolve("archive-history")), new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(merged.operationId(), restarted.latestApplied().operationId());
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(merged.operationId()).status());
        assertArrayEquals(oldBytes, Files.readAllBytes(oldFile));
        assertFalse(Files.exists(copiedBinary)); assertFalse(Files.exists(copiedText));
        assertEquals(List.of("logImport", "logImport", "logArchive", "logMerge", "logUndoImport", "logUndoImport",
            "logUndoArchive", "logUndoMerge"), log.read().stream().map(OperationLog.Entry::messageKey).toList());
        assertEquals("New version", log.read().getFirst().arguments().getFirst());
        assertEquals("new.msch", log.read().getFirst().arguments().get(1));
        assertEquals(List.of("2", "0", "1", "0"), log.read().get(3).arguments());
    }

    @Test void directAdditionDoesNotArchiveMatchesAndUndoOnlyRemovesTheCopy() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var external = Files.createDirectory(root.resolve("incoming"));
        var data = Files.createDirectory(root.resolve("data"));
        var first = input(Files.write(old.resolve("one.msch"), schematic("One", 0)));
        var second = input(Files.write(old.resolve("two.msch"), schematic("Two", 1)));
        var add = input(Files.write(external.resolve("new.msch"), schematic("New", 2)));
        var initial = compared(external, List.of(first, second), List.of(add));
        assertEquals(2, initial.pending().size());
        var plan = initial.withChoices(Map.of(add.id(), MergePlan.Decision.ADD)).keepAllExactOriginals();
        assertTrue(plan.pending().isEmpty());
        assertTrue(plan.replacements().isEmpty());
        assertEquals(List.of(add), plan.additions());
        var history = new ImportHistory(data.resolve("import-history"),
            new ArchiveService(data.resolve("archive-history")), new OperationLog(data.resolve("operations.jsonl")));
        var record = history.commitMerge(plan, old, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER).record();
        assertTrue(record.archives().isEmpty());
        var copy = old.resolve("incoming/new.msch");
        assertArrayEquals(add.sourceBytes(), Files.readAllBytes(copy));
        assertEquals(ArchiveStatus.UNDONE, history.undo(record.operationId()).status());
        assertFalse(Files.exists(copy));
        for (var file : List.of(first, second, add))
            assertArrayEquals(file.sourceBytes(), Files.readAllBytes(file.source().orElseThrow()));
    }

    @Test void identicalExistingFilenameIsNotMistakenForAnImportDuringRestartUndo() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] bytes = schematic("Same", 0);
        Files.write(library.resolve("same.msch"), bytes); // A pre-existing, byte-identical filename.
        Path destination = Files.createDirectories(library.resolve("external"));
        Files.write(destination.resolve("same.msch"), bytes);
        Path source = external.resolve("same.msch"); Files.write(source, bytes);
        MergePlan plan = new MergePlan(external, List.of(), List.of(input(source)));
        ImportHistory.Record record = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")))
            .commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();
        assertEquals(library.resolve("external/same (2).msch"), Path.of(record.files().getFirst().path()));
        ImportHistory restarted = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(ArchiveStatus.APPLIED, restarted.reconcile().getFirst().status());
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(record.operationId()).status());
        assertArrayEquals(bytes, Files.readAllBytes(library.resolve("same.msch")));
        assertArrayEquals(bytes, Files.readAllBytes(destination.resolve("same.msch")));
        assertFalse(Files.exists(library.resolve("external/same (2).msch")));
        assertNull(restarted.latestApplied(), "Undo removed this operation from the active stack");
    }

    @Test void recursiveIncomingFilesAreFlattenedAndSameNamesAreNumberedWithOneRestartUndo() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path external = Files.createDirectory(root.resolve("incoming"));
        Path firstFolder = Files.createDirectories(external.resolve("nested/first"));
        Path secondFolder = Files.createDirectories(external.resolve("nested/second"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] firstBytes = schematic("First nested", 0), secondBytes = schematic("Second nested", 2);
        Path firstSource = firstFolder.resolve("shared.msch"), secondSource = secondFolder.resolve("shared.msch");
        Files.write(firstSource, firstBytes); Files.write(secondSource, secondBytes);
        MergePlan plan = new MergePlan(external, List.of(), List.of(input(firstSource), input(secondSource)));
        ImportHistory.Record merged = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")))
            .commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();

        Path importedFolder = library.resolve("incoming");
        assertArrayEquals(firstBytes, Files.readAllBytes(importedFolder.resolve("shared.msch")));
        assertArrayEquals(secondBytes, Files.readAllBytes(importedFolder.resolve("shared (2).msch")));
        assertArrayEquals(firstBytes, Files.readAllBytes(firstSource));
        assertArrayEquals(secondBytes, Files.readAllBytes(secondSource));
        ImportHistory restarted = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(merged.operationId()).status());
        assertFalse(Files.exists(importedFolder.resolve("shared.msch")));
        assertFalse(Files.exists(importedFolder.resolve("shared (2).msch")));
        assertTrue(Files.isDirectory(importedFolder), "Undo may leave the empty source-named directory.");
    }

    @Test void uncreatableImportDirectoryFailsBeforeCopyingOrArchivingAnything() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path external = Files.createDirectory(root.resolve("incoming"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
        Path conflictingFile = Files.writeString(library.resolve("incoming"), "destination is not a directory");
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
        ArchiveService archive = new ArchiveService(data.resolve("archives"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), archive, log);

        IOException failure = assertThrows(IOException.class,
            () -> history.commitMerge(plan, library, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));

        assertInstanceOf(MergeTargetException.class, failure, "the merge can be retried without losing choices");
        assertTrue(failure.getMessage().contains("file already exists"));
        assertArrayEquals(oldBytes, Files.readAllBytes(oldPath));
        assertArrayEquals(newBytes, Files.readAllBytes(newPath));
        assertEquals("destination is not a directory", Files.readString(conflictingFile));
        assertTrue(archive.history().isEmpty());
        assertTrue(log.read().isEmpty());
        assertFalse(Files.exists(data.resolve("imports")));
    }

    @Test void incomingDestinationSymlinkIsRejectedBeforeCopyArchiveOrHistoryWrites() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path external = Files.createDirectory(root.resolve("incoming"));
        Path outside = Files.createDirectory(root.resolve("outside"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
        createDirectorySymlink(library.resolve("incoming"), outside);
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
        ArchiveService archive = new ArchiveService(data.resolve("archives"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), archive, log);

        IOException failure = assertThrows(IOException.class,
            () -> history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION));

        assertInstanceOf(MergeTargetException.class, failure);
        assertTrue(failure.getMessage().toLowerCase().contains("symbolic link"));
        assertTrue(Files.isSymbolicLink(library.resolve("incoming")));
        assertArrayEquals(oldBytes, Files.readAllBytes(oldPath));
        assertArrayEquals(newBytes, Files.readAllBytes(newPath));
        try (var files = Files.list(outside)) { assertEquals(0, files.count()); }
        assertTrue(archive.history().isEmpty());
        assertTrue(log.read().isEmpty());
        assertFalse(Files.exists(data.resolve("imports")));
    }

    @Test void incomingDestinationLinkIntoLibraryIsRejectedToKeepImportsVisible() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path hidden = Files.createDirectory(library.resolve("hidden"));
        Path external = Files.createDirectory(root.resolve("incoming"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] bytes = schematic("New", 0);
        Path source = external.resolve("new.msch"); Files.write(source, bytes);
        createDirectorySymlink(library.resolve("incoming"), hidden);
        ImportHistory history = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));

        IOException failure = assertThrows(IOException.class,
            () -> history.commitMerge(new MergePlan(external, List.of(), List.of(input(source))), library,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION));

        assertTrue(failure.getMessage().toLowerCase().contains("symbolic link"));
        try (var files = Files.list(hidden)) { assertEquals(0, files.count()); }
        assertTrue(history.history().isEmpty());
    }

    @Test void libraryRootAliasCanUseItsOrdinaryIncomingDirectory() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path libraryAlias = root.resolve("library-alias");
        Path external = Files.createDirectory(root.resolve("incoming"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] bytes = schematic("New", 0);
        Path source = external.resolve("new.msch"); Files.write(source, bytes);
        createDirectorySymlink(libraryAlias, library);
        ImportHistory history = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));

        ImportHistory.Record merged = history.commitMerge(
            new MergePlan(external, List.of(), List.of(input(source))), libraryAlias,
            ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();

        assertEquals(ArchiveStatus.APPLIED, merged.status());
        assertArrayEquals(bytes, Files.readAllBytes(library.resolve("incoming/new.msch")));
    }

    @Test void nestedReplacementsKeepTheirPathsInBothArchiveModesAndUndoAfterRestart() throws Exception {
        for (ArchiveMode mode : ArchiveMode.values()) {
            Path testRoot = Files.createDirectory(root.resolve(mode.name()));
            Path library = Files.createDirectory(testRoot.resolve("library"));
            Path external = Files.createDirectory(testRoot.resolve("incoming"));
            Path data = Files.createDirectory(testRoot.resolve("data"));
            Path oldFolder = Files.createDirectories(library.resolve("factories/old"));
            Path newFolder = Files.createDirectories(external.resolve("designs/current"));
            byte[] oldBytes = schematic("Old nested", 0), newBytes = schematic("New nested", 0, 1);
            Path oldPath = oldFolder.resolve("plan.msch"), newPath = newFolder.resolve("plan.msch");
            Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
            SchematicInput incoming = input(newPath);
            MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
            ImportHistory.Record merged = new ImportHistory(data.resolve("imports"),
                new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")))
                .commitMerge(plan, library, mode).record();

            Path imported = library.resolve("incoming/plan.msch");
            Path archived = mode == ArchiveMode.MOVE_TO_ARCHIVE_FOLDER
                ? library.getParent().resolve("_archive/factories/old/plan.msch")
                : oldPath.resolveSibling("plan.msch.archived");
            assertArrayEquals(newBytes, Files.readAllBytes(imported));
            assertArrayEquals(oldBytes, Files.readAllBytes(archived));
            assertFalse(Files.exists(oldPath));

            ImportHistory restarted = new ImportHistory(data.resolve("imports"),
                new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));
            assertEquals(ArchiveStatus.UNDONE, restarted.undo(merged.operationId()).status());
            assertArrayEquals(oldBytes, Files.readAllBytes(oldPath));
            assertFalse(Files.exists(imported));
            assertArrayEquals(newBytes, Files.readAllBytes(newPath));
        }
    }

    @Test void reconciliationJoinsAnAppliedChildArchiveRecordToAnInterruptedMerge() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        ArchiveService archive = new ArchiveService(data.resolve("archives"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), archive, new OperationLog(data.resolve("operations.jsonl")));
        ImportHistory.Record record = history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();
        ImportHistory.Record interruptedBeforeLinkSave = new ImportHistory.Record(record.version(), record.operationId(),
            record.kind(), record.createdAt(), ArchiveStatus.PREPARED, record.files(), List.of(), record.addCount(),
            record.identicalCount(), record.keptNewCount(), record.keptOldCount(), null);
        Files.writeString(data.resolve("imports").resolve(record.operationId() + ".json"),
            new Gson().toJson(interruptedBeforeLinkSave), StandardCharsets.UTF_8);

        ImportHistory restarted = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        ImportHistory.Record recovered = restarted.reconcile().getFirst();
        assertEquals(ArchiveStatus.APPLIED, recovered.status()); assertEquals(1, recovered.archives().size());
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(record.operationId()).status());
        assertArrayEquals(oldBytes, Files.readAllBytes(oldPath)); assertFalse(Files.exists(library.resolve("external/new.msch")));
    }

    @Test void childArchiveNeedingReviewBlocksMergeUndoInsteadOfClaimingSuccess() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        ArchiveService archive = new ArchiveService(data.resolve("archives"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), archive,
            new OperationLog(data.resolve("operations.jsonl")));
        ImportHistory.Record record = history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();
        ArchiveRecord archived = archive.history().getFirst();
        ArchiveRecord blocked = archived.withState(ArchiveStatus.NEEDS_REVIEW, null,
            "Injected ambiguous archive state.", archived.updatedAt());
        Files.writeString(data.resolve("archives").resolve(archived.operationId() + ".json"),
            new GsonBuilder().serializeNulls().create().toJson(blocked), StandardCharsets.UTF_8);

        ImportHistory.Record result = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl"))).undo(record.operationId());
        assertEquals(ArchiveStatus.NEEDS_REVIEW, result.status());
        assertEquals("Injected ambiguous archive state.", result.error());
        assertTrue(Files.exists(library.resolve("external/new.msch")), "Do not delete the added file if an old-file archive blocks undo");
        assertFalse(Files.exists(oldPath)); assertTrue(Files.exists(Path.of(archived.archivedPath())));
    }

    @Test void changedOldArchiveBlocksUndoBeforeRemovingTheReplacement() throws Exception {
        var merged = replacement();
        Files.writeString(merged.archived(), "changed archive");
        var result = merged.history().undo(merged.record().operationId());
        assertEquals(ArchiveStatus.NEEDS_REVIEW, result.status());
        assertArrayEquals(schematic("New", 0, 1), Files.readAllBytes(merged.copy()));
        assertEquals("changed archive", Files.readString(merged.archived()));
    }

    @Test void missingChildJournalBlocksUndoBeforeRemovingTheReplacement() throws Exception {
        var merged = replacement();
        Files.delete(merged.data().resolve("archives").resolve(merged.childId() + ".json"));
        var result = merged.history().undo(merged.record().operationId());
        assertEquals(ArchiveStatus.NEEDS_REVIEW, result.status());
        assertArrayEquals(schematic("New", 0, 1), Files.readAllBytes(merged.copy()));
        assertArrayEquals(schematic("Old", 0), Files.readAllBytes(merged.archived()));
    }

    @Test void restartRechecksTheActualArchiveBeforeContinuingUndo() throws Exception {
        var merged = replacement();
        merged.interruptUndo();
        Files.delete(merged.archived());
        var recovered = merged.history().reconcile().getFirst();
        assertEquals(ArchiveStatus.NEEDS_REVIEW, recovered.status());
        assertArrayEquals(schematic("New", 0, 1), Files.readAllBytes(merged.copy()));
    }

    @Test void restartCanFinishUndoAfterAChildWasAlreadyRestored() throws Exception {
        var merged = replacement();
        merged.interruptUndo();
        assertEquals(ArchiveStatus.UNDONE, merged.archives().undo(merged.childId()).status());
        assertEquals(ArchiveStatus.UNDONE, merged.history().reconcile().getFirst().status());
        assertArrayEquals(schematic("Old", 0), Files.readAllBytes(merged.original()));
        assertFalse(Files.exists(merged.copy()));
    }

    @Test void archiveOutputInsideTheIncomingTreeRejectsTheMergeBeforePublication() throws Exception {
        Path game = Files.createDirectory(root.resolve("game"));
        Path incoming = Files.createDirectories(root.resolve("_archive/group"));
        Path old = game.resolve("group/nested/old.msch");
        MergePlan plan = replacementPlan(old, incoming);
        var store = new LibraryFilesStore(root.resolve("data"), game);
        assertThrows(MergeTargetException.class,
            () -> store.merge(plan, game, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));
        assertTrue(store.history().isEmpty());
        assertTrue(Files.exists(old));
        assertFalse(Files.exists(incoming.resolve("nested")));
        assertFalse(Files.exists(game.resolve("group/new.msch")));
        store.merge(plan, game, ArchiveMode.APPEND_ARCHIVED_EXTENSION);
        assertTrue(Files.exists(game.resolve("group/new.msch")));
        assertFalse(Files.exists(incoming.resolve("nested")));
    }

    @Test void archiveOutputBesideTheIncomingTreeIsAllowed() throws Exception {
        Path game = Files.createDirectory(root.resolve("game"));
        Path incoming = Files.createDirectories(root.resolve("_archive/group"));
        Path old = game.resolve("other/old.msch");
        MergePlan plan = replacementPlan(old, incoming);
        var store = new LibraryFilesStore(root.resolve("data"), game);
        store.merge(plan, game, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER);
        assertTrue(Files.exists(root.resolve("_archive/other/old.msch")));
        assertTrue(Files.exists(game.resolve("group/new.msch")));
        assertFalse(Files.exists(incoming.resolve("old.msch")));
    }

    private record Replacement(Path data, Path original, ImportHistory.Record record) {
        Path archived() { return original.resolveSibling("old.msch.archived"); }
        Path copy() { return Path.of(record.files().getFirst().path()); }
        String childId() { return record.archives().getFirst().operationId(); }
        ArchiveService archives() { return new ArchiveService(data.resolve("archives")); }
        ImportHistory history() {
            return new ImportHistory(data.resolve("imports"), archives(), new OperationLog(data.resolve("operations.jsonl")));
        }
        void interruptUndo() throws IOException {
            Files.writeString(data.resolve("imports").resolve(record.operationId() + ".json"),
                new Gson().toJson(record.withStatus(ArchiveStatus.UNDO_PREPARED, null)));
        }
    }

    private Replacement replacement() throws Exception {
        Path data = root.resolve("data");
        Path old = root.resolve("library/old.msch");
        MergePlan plan = replacementPlan(old, root.resolve("incoming"));
        var history = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        return new Replacement(data, old,
            history.commitMerge(plan, old.getParent(), ArchiveMode.APPEND_ARCHIVED_EXTENSION).record());
    }

    private static MergePlan replacementPlan(Path old, Path incoming) throws IOException {
        Files.createDirectories(old.getParent());
        Files.write(old, schematic("Old", 0));
        Path fresh = Files.createDirectories(incoming).resolve("new.msch");
        SchematicInput addition = input(Files.write(fresh, schematic("New", 0, 1)));
        return compared(incoming, List.of(input(old)), List.of(addition)).choose(addition.id(), true);
    }

    @Test void partiallyCommittedArchiveBatchRemainsOneUndoStepAfterRestart() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] one = schematic("Old one", 0), two = schematic("Old two", 0, 1), replacement = schematic("Incoming", 0, 2);
        Path oldOne = library.resolve("old1.msch"), oldTwo = library.resolve("old2.msch");
        Files.write(oldOne, one); Files.write(oldTwo, two);
        Path fresh = external.resolve("fresh.msch"); Files.write(fresh, replacement);
        SchematicInput incoming = input(fresh);
        MergePlan plan = compared(external, List.of(input(oldOne), input(oldTwo)), List.of(incoming))
            .choose(incoming.id(), true);
        ArchiveService failingArchive = new ArchiveService(data.resolve("archives"), (source, target) -> {
            if (source.equals(oldTwo)) throw new IOException("injected second move failure");
            Files.move(source, target);
        });
        ImportHistory history = new ImportHistory(data.resolve("imports"), failingArchive,
            new OperationLog(data.resolve("operations.jsonl")));
        IOException failure = assertThrows(IOException.class,
            () -> history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION));
        var progress = assertInstanceOf(ImportHistory.PartialWrite.class, failure);
        assertEquals(1, progress.plannedAdditions);
        assertEquals(2, progress.plannedArchives);
        assertEquals(List.of(library.resolve("external/fresh.msch").toString()), progress.added);
        assertEquals(1, progress.archived.size());
        assertTrue(failure.getMessage().contains("injected second move failure"), failure.getMessage());
        ImportHistory.Record partial = history.latestApplied();
        assertNotNull(partial); assertEquals(1, partial.archives().size());
        assertEquals(ArchiveStatus.APPLIED, partial.status());
        assertFalse(Files.exists(oldOne)); assertArrayEquals(two, Files.readAllBytes(oldTwo));
        assertTrue(Files.exists(library.resolve("external/fresh.msch")));

        ImportHistory restarted = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(partial.operationId()).status());
        assertArrayEquals(one, Files.readAllBytes(oldOne)); assertArrayEquals(two, Files.readAllBytes(oldTwo));
        assertFalse(Files.exists(library.resolve("external/fresh.msch")));
    }

    @Test void modifiedImportedFileIsPreservedAndClearUndoNeverDeletesFilesOrLogs() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] bytes = schematic("Plan", 0); Path source = external.resolve("plan.msch"); Files.write(source, bytes);
        OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
        ArchiveService archive = new ArchiveService(data.resolve("archives"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), archive, log);
        Path archiveSource = library.resolve("separately archived.msch");
        byte[] archivedBytes = schematic("Archived", 0); Files.write(archiveSource, archivedBytes);
        ArchiveRecord archived = archive.archive(archiveSource, MergePlan.digest(archivedBytes), library,
            ArchiveMode.APPEND_ARCHIVED_EXTENSION);
        ImportHistory.Record imported = history.commitMerge(new MergePlan(external, List.of(), List.of(input(source))),
            library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();
        Path copy = Path.of(imported.files().getFirst().path()); Files.writeString(copy, "user edited this after import");
        assertEquals(ArchiveStatus.NEEDS_REVIEW, history.undo(imported.operationId()).status());
        byte[] kept = Files.readAllBytes(copy);
        log.append("logArchive", "archive title", "archived.msch");
        int beforeClearEntries = log.read().size();
        history.clearHistory();
        assertEquals(0, history.history().size()); assertTrue(archive.history().isEmpty());
        assertArrayEquals(kept, Files.readAllBytes(copy));
        assertArrayEquals(archivedBytes, Files.readAllBytes(Path.of(archived.archivedPath())));
        assertEquals(beforeClearEntries + 1, log.read().size());
        assertEquals("logClearUndo", log.read().getLast().messageKey());
    }

    @Test void txtClipboardSaveKeepsTextEncodingAndUndoSurvivesRecreatedHistory() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), data = Files.createDirectory(root.resolve("data"));
        byte[] bytes = schematic("Clip", 0);
        Path txtSource = root.resolve("copied.txt");
        byte[] text = ("\uFEFF" + Base64.getEncoder().encodeToString(bytes) + "\r\n").getBytes(StandardCharsets.UTF_8);
        Files.write(txtSource, text);
        SchematicInput input = input(txtSource);
        ImportHistory history = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        ImportHistory.SaveOutcome outcome = history.saveClipboard(input, library, "clip.txt");
        ImportHistory.Record saved = outcome.record();
        assertNull(outcome.logFailure());
        Path target = Path.of(saved.files().getFirst().path());
        assertTrue(target.getFileName().toString().endsWith(".txt")); assertArrayEquals(text, Files.readAllBytes(target));
        assertEquals(ArchiveStatus.UNDONE, new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")))
            .undo(saved.operationId()).status());
        assertFalse(Files.exists(target));
    }

    @Test void clipboardSaveReturnsPublishedUndoableResultWhenOperationLogCannotBeWritten() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path data = Files.createDirectory(root.resolve("data"));
        Path source = root.resolve("clipboard.msch");
        byte[] bytes = schematic("Clip", 0);
        Files.write(source, bytes);
        Path logPath = Files.createDirectory(data.resolve("operations.jsonl"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(logPath));

        ImportHistory.SaveOutcome outcome = assertDoesNotThrow(() -> history.saveClipboard(input(source), library, "clip"));
        ImportHistory.Record saved = outcome.record();

        assertNotNull(outcome.logFailure());
        assertEquals(ArchiveStatus.APPLIED, saved.status());
        Path target = Path.of(saved.files().getFirst().path());
        assertTrue(saved.files().getFirst().published());
        assertArrayEquals(bytes, Files.readAllBytes(target));
        Files.delete(logPath);
        assertEquals(ArchiveStatus.UNDONE, history.undo(saved.operationId()).status());
        assertFalse(Files.exists(target));
    }

    @Test void nestedBinaryAndTextArchiveBatchUndoesTogetherAfterRestartInBothModes() throws Exception {
        for (ArchiveMode mode : ArchiveMode.values()) {
            Path testRoot = Files.createDirectory(root.resolve(mode.name()));
            Path library = Files.createDirectory(testRoot.resolve("library"));
            Path nested = Files.createDirectories(library.resolve("factories/nested"));
            Path data = Files.createDirectory(testRoot.resolve("data"));
            byte[] binaryBytes = schematic("Nested binary", 0);
            byte[] textBytes = ("\uFEFFmsch: " + Base64.getEncoder().encodeToString(schematic("Nested text", 2))
                + "\r\n").getBytes(StandardCharsets.UTF_8);
            Path binary = nested.resolve("binary.msch"), text = nested.resolve("text.txt");
            Files.write(binary, binaryBytes); Files.write(text, textBytes);
            OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
            ImportHistory history = new ImportHistory(data.resolve("imports"),
                new ArchiveService(data.resolve("archives")), log);

            ImportHistory.Record batch = history.archiveBatch(List.of(input(binary), input(text)), library, mode).record();

            assertEquals("ARCHIVE_BATCH", batch.kind());
            assertEquals(ArchiveStatus.APPLIED, batch.status());
            assertTrue(batch.files().isEmpty());
            assertEquals(2, batch.archives().size());
            assertEquals(batch.operationId(), history.latestApplied().operationId());
            for (Path source : List.of(binary, text)) {
                Path archived = mode == ArchiveMode.MOVE_TO_ARCHIVE_FOLDER
                    ? library.getParent().resolve("_archive").resolve(library.relativize(source))
                    : source.resolveSibling(source.getFileName() + ".archived");
                assertArrayEquals(source.equals(binary) ? binaryBytes : textBytes, Files.readAllBytes(archived));
                assertFalse(Files.exists(source));
            }
            List<ArchiveRecord> childRecords = new ArchiveService(data.resolve("archives")).history().stream()
                .filter(record -> record.batchId().equals(batch.operationId())).toList();
            assertEquals(2, childRecords.size());
            assertTrue(childRecords.stream().allMatch(record -> record.status() == ArchiveStatus.APPLIED));

            ImportHistory restarted = new ImportHistory(data.resolve("imports"),
                new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));
            assertEquals(ArchiveStatus.UNDONE, restarted.undo(batch.operationId()).status());
            assertArrayEquals(binaryBytes, Files.readAllBytes(binary));
            assertArrayEquals(textBytes, Files.readAllBytes(text));
            List<OperationLog.Entry> entries = log.read();
            assertEquals(List.of("logArchive", "logArchive", "logArchiveBatch", "logUndoArchive", "logUndoArchive",
                "logUndoArchiveBatch"), entries.stream().map(OperationLog.Entry::messageKey).toList());
            assertEquals(List.of("2"), entries.get(2).arguments());
            assertEquals(List.of("2"), entries.get(5).arguments());
        }
    }

    @Test void partialArchiveBatchFailureLeavesEarlierMovesUndoableAfterRestart() throws Exception {
        Path library = Files.createDirectory(root.resolve("library"));
        Path firstFolder = Files.createDirectories(library.resolve("nested/first"));
        Path secondFolder = Files.createDirectories(library.resolve("nested/second"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] firstBytes = schematic("Archived first", 0);
        byte[] secondBytes = ("msch: " + Base64.getEncoder().encodeToString(schematic("Still present", 3)) + "\n")
            .getBytes(StandardCharsets.UTF_8);
        Path first = firstFolder.resolve("first.msch"), second = secondFolder.resolve("second.txt");
        Files.write(first, firstBytes); Files.write(second, secondBytes);
        ArchiveService failingArchive = new ArchiveService(data.resolve("archives"), (source, target) -> {
            if (source.equals(second)) throw new IOException("injected second move failure");
            Files.move(source, target);
        });
        OperationLog log = new OperationLog(data.resolve("operations.jsonl"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), failingArchive, log);

        var progress = assertThrows(ImportHistory.PartialWrite.class, () ->
            history.archiveBatch(List.of(input(first), input(second)), library, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));
        assertTrue(progress.added.isEmpty());
        assertEquals(1, progress.archived.size());
        assertEquals(2, progress.plannedArchives);

        ImportHistory.Record partial = history.latestApplied();
        assertNotNull(partial);
        assertEquals("ARCHIVE_BATCH", partial.kind());
        assertEquals(1, partial.archives().size());
        assertFalse(Files.exists(first));
        assertArrayEquals(secondBytes, Files.readAllBytes(second));
        Path archivedFirst = library.getParent().resolve("_archive/nested/first/first.msch");
        assertArrayEquals(firstBytes, Files.readAllBytes(archivedFirst));
        assertEquals(partial.operationId(), new ArchiveService(data.resolve("archives")).history().stream()
            .filter(record -> record.status() == ArchiveStatus.APPLIED).findFirst().orElseThrow().batchId());

        ImportHistory restarted = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(partial.operationId()).status());
        assertArrayEquals(firstBytes, Files.readAllBytes(first));
        assertArrayEquals(secondBytes, Files.readAllBytes(second));
        assertFalse(Files.exists(archivedFirst));
        assertEquals(List.of("logArchive", "logFailure", "logUndoArchive", "logUndoArchiveBatch"),
            log.read().stream().map(OperationLog.Entry::messageKey).toList());
        assertEquals(List.of("1"), log.read().getLast().arguments());
    }

    @Test void missingOriginalLibraryIsAMergeTargetFailureBeforeAnyWrite() throws Exception {
        Path external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        Path source = external.resolve("new.msch"); Files.write(source, schematic("New", 0));
        ImportHistory history = new ImportHistory(data.resolve("imports"),
            new ArchiveService(data.resolve("archives")), new OperationLog(data.resolve("operations.jsonl")));

        assertThrows(MergeTargetException.class, () -> history.commitMerge(
            new MergePlan(external, List.of(), List.of(input(source))), root.resolve("missing-library"),
            ArchiveMode.APPEND_ARCHIVED_EXTENSION));
        assertFalse(Files.exists(data.resolve("imports")));
    }

    @Test void mergeAndArchiveBatchFinishUndoablyWhenOperationLogCannotBeWritten() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1), batchBytes = schematic("Batch", 5);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch"), batchPath = library.resolve("batch.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes); Files.write(batchPath, batchBytes);
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        Path logPath = Files.createDirectory(data.resolve("operations.jsonl"));
        ImportHistory history = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(logPath));

        ImportHistory.SaveOutcome merged = assertDoesNotThrow(
            () -> history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION));
        assertNotNull(merged.logFailure());
        assertEquals(ArchiveStatus.APPLIED, merged.record().status());
        assertEquals(1, merged.record().files().size());
        assertTrue(merged.record().files().getFirst().published());
        assertEquals(1, merged.record().archives().size());
        assertArrayEquals(newBytes, Files.readAllBytes(library.resolve("external/new.msch")));
        assertFalse(Files.exists(oldPath));

        ImportHistory.SaveOutcome batch = assertDoesNotThrow(() -> history.archiveBatch(List.of(input(batchPath)),
            library, ArchiveMode.APPEND_ARCHIVED_EXTENSION));
        assertNotNull(batch.logFailure());
        assertEquals(ArchiveStatus.APPLIED, batch.record().status());
        assertEquals(1, batch.record().archives().size());
        assertFalse(Files.exists(batchPath));

        Files.delete(logPath);
        assertEquals(ArchiveStatus.UNDONE, history.undo(batch.record().operationId()).status());
        assertEquals(ArchiveStatus.UNDONE, history.undo(merged.record().operationId()).status());
        assertArrayEquals(batchBytes, Files.readAllBytes(batchPath));
        assertArrayEquals(oldBytes, Files.readAllBytes(oldPath));
        assertFalse(Files.exists(library.resolve("external/new.msch")));
    }

    @Test void mergeUndoBlockedByAnOccupiedRestorePathStaysUndoableAndCanBeRetried() throws Exception {
        Path library = Files.createDirectory(root.resolve("library")), external = Files.createDirectory(root.resolve("external"));
        Path data = Files.createDirectory(root.resolve("data"));
        byte[] oldBytes = schematic("Old", 0), newBytes = schematic("New", 0, 1);
        Path oldPath = library.resolve("old.msch"), newPath = external.resolve("new.msch");
        Files.write(oldPath, oldBytes); Files.write(newPath, newBytes);
        SchematicInput incoming = input(newPath);
        MergePlan plan = compared(external, List.of(input(oldPath)), List.of(incoming)).choose(incoming.id(), true);
        ImportHistory history = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        ImportHistory.Record merged = history.commitMerge(plan, library, ArchiveMode.APPEND_ARCHIVED_EXTENSION).record();
        Files.writeString(oldPath, "a new file reused the original name");

        ImportHistory.Record blocked = history.undo(merged.operationId());

        assertEquals(ArchiveStatus.APPLIED, blocked.status());
        assertNotNull(blocked.error());
        assertEquals("a new file reused the original name", Files.readString(oldPath));
        assertTrue(Files.exists(library.resolve("external/new.msch")));
        assertEquals(merged.operationId(), history.latestApplied().operationId());

        Files.delete(oldPath);
        ImportHistory restarted = new ImportHistory(data.resolve("imports"), new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        assertEquals(ArchiveStatus.UNDONE, restarted.undo(merged.operationId()).status());
        assertArrayEquals(oldBytes, Files.readAllBytes(oldPath));
        assertNull(restarted.latestApplied());
    }

    @Test void clearHistoryRemovesAnUnreadableRecordThatBlocksTheHistory() throws Exception {
        Path data = Files.createDirectory(root.resolve("data"));
        Path imports = Files.createDirectory(data.resolve("imports"));
        String id = java.util.UUID.randomUUID().toString();
        ImportHistory.Record badTime = new ImportHistory.Record(1, id, "SAVE", "not a time", ArchiveStatus.APPLIED,
            List.of(), List.of(), 1, 0, 0, 0, null);
        Files.writeString(imports.resolve(id + ".json"), new Gson().toJson(badTime), StandardCharsets.UTF_8);
        Files.writeString(imports.resolve(java.util.UUID.randomUUID() + ".json"), "{\"version\": 2}", StandardCharsets.UTF_8);
        ImportHistory history = new ImportHistory(imports, new ArchiveService(data.resolve("archives")),
            new OperationLog(data.resolve("operations.jsonl")));
        assertThrows(IOException.class, history::history);

        assertEquals(2, history.clearHistory());

        assertTrue(history.history().isEmpty());
    }

    private static MergePlan compared(Path external, List<SchematicInput> old, List<SchematicInput> incoming) {
        BlockCatalog catalog = BlockCatalog.loadDefault();
        List<Prepared> left = old.stream().map(input -> ProjectionBuilder.prepare(input, catalog, Rules.defaults()).prepared()).toList();
        List<Prepared> right = incoming.stream().map(input -> ProjectionBuilder.prepare(input, catalog, Rules.defaults()).prepared()).toList();
        MatchIndex.Result matches = MatchIndex.compareAcross(left, right, new SearchOptions(0), () -> false);
        return new MergePlan(external, old, incoming).compared(matches);
    }
    private static SchematicInput input(Path path) { return SchematicInput.read(path).assessLegacyConfigs(BlockCatalog.loadDefault()); }
    private static void createDirectorySymlink(Path link, Path target) throws Exception {
        try { Files.createSymbolicLink(link, target); }
        catch (IOException | UnsupportedOperationException failure) {
            String detail = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase();
            boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
            if (windows && (failure instanceof UnsupportedOperationException
                    || failure instanceof java.nio.file.AccessDeniedException
                    || detail.contains("privilege") || detail.contains("not supported")))
                org.junit.jupiter.api.Assumptions.assumeTrue(false, "directory symlinks are not available: " + failure);
            throw failure;
        }
    }
    private static byte[] schematic(String name, int x) throws IOException { return schematic(name, x, 0); }
    private static byte[] schematic(String name, int x, int rotation) throws IOException {
        // A non-square frame prevents a diagonal mirror from equating these test revisions.
        return MschSchematic.write(MschSchematic.create(8, 7, Map.of("name", name),
            List.of(MschSchematic.tile("conveyor", x, 0, null, 0, rotation))));
    }
}
