package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.SearchOptions;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.schematiclibrary.files.ArchiveMode.*;
import static io.github.schematiclibrary.files.ArchiveStatus.*;
import static org.junit.jupiter.api.Assertions.*;

final class LibraryFilesStoreTest {
    @TempDir Path root;
    private Path data, game;
    private byte[] before, after;

    @BeforeEach void createProfile() throws IOException {
        game = Files.createDirectory(root.resolve("蓝图库"));
        data = root.resolve("profile");
        before = schematic("First", 1);
        after = schematic("Second", 2);
    }

    @Test void renamePreviewReservesNamesPerFolderAndUndoRestoresExactFilesAfterRestart() throws Exception {
        Path folder = Files.createDirectory(game.resolve("folder"));
        byte[] raw = schematic("[red]合金（新）[]:组", 2);
        Path first = Files.write(folder.resolve("a.msch"), raw);
        Path second = Files.write(folder.resolve("b.msch"), raw);
        Path collision = Files.write(folder.resolve("合金（新）_组.msch"), after);
        Path text = Files.writeString(game.resolve("plain.TXT"), Base64.getEncoder().encodeToString(raw) + "\n");
        byte[] wrapped = Files.readAllBytes(text);
        Path existing = Files.write(game.resolve("First.msch"), before);
        var files = List.of(first, second, text, existing).stream().map(SchematicInput::read).toList();
        var plan = store().planRenames(files);
        var targets = List.of(folder.resolve("合金（新）_组 (2).msch"), folder.resolve("合金（新）_组 (3).msch"),
            game.resolve("合金（新）_组.TXT"));
        assertEquals(targets, List.copyOf(plan.values()));
        assertEquals(files.subList(0, 3), List.copyOf(plan.keySet()));
        assertFalse(Files.exists(data));
        assertTrue(Files.exists(first));
        var changed = store().renameAll(plan);
        assertEquals(Set.of(first, second, text, targets.get(0), targets.get(1), targets.get(2)), Set.copyOf(changed.changed()));
        assertTrue(store().planRenames(targets.stream().map(SchematicInput::read).toList()).isEmpty());
        assertArrayEquals(raw, Files.readAllBytes(targets.get(0)));
        assertArrayEquals(raw, Files.readAllBytes(targets.get(1)));
        assertArrayEquals(wrapped, Files.readAllBytes(targets.get(2)));
        assertArrayEquals(after, Files.readAllBytes(collision));
        assertEquals("RENAME", store().latest().kind());
        assertEquals(3, store().latest().paths().size());
        assertEquals(Set.copyOf(changed.changed()), Set.copyOf(store().undo().changed()));
        assertNull(store().latest());
        assertArrayEquals(raw, Files.readAllBytes(first));
        assertArrayEquals(raw, Files.readAllBytes(second));
        assertArrayEquals(wrapped, Files.readAllBytes(text));
        assertArrayEquals(after, Files.readAllBytes(collision));
        assertTrue(targets.stream().noneMatch(Files::exists));
    }

    @Test void preflightRenamesBeforeWritingAndNeverRetargetAcceptedNames() throws Exception {
        Path first = Files.write(game.resolve("a.msch"), before);
        Path second = Files.write(game.resolve("b.msch"), after);
        var plan = store().planRenames(List.of(SchematicInput.read(first), SchematicInput.read(second)));
        Files.write(second, before);
        assertThrows(ArchiveService.ContentChangedException.class, () -> store().renameAll(plan));
        Files.write(second, after);
        Path occupied = Files.write(game.resolve("Second.msch"), before);
        assertThrows(IOException.class, () -> store().renameAll(plan));
        assertTrue(store().history().isEmpty());
        assertTrue(Files.exists(first));
        assertTrue(Files.exists(second));
        assertArrayEquals(before, Files.readAllBytes(occupied));
        assertThrows(IOException.class, () -> store().renameAll(Map.of(SchematicInput.read(first), root.resolve("escape.msch"))));
        assertThrows(IOException.class, () -> store().renameAll(Map.of(SchematicInput.read(first), game.resolve("wrong.txt"))));
    }

    @Test void aConcurrentCollisionDoesNotRetargetOrBlockUndoOfCompletedRenames() throws Exception {
        Path first = Files.write(game.resolve("a.msch"), before);
        Path second = Files.write(game.resolve("b.msch"), after);
        var plan = store().planRenames(List.of(SchematicInput.read(first), SchematicInput.read(second)));
        var archive = new ArchiveService(data.resolve("archive-history"), (source, target) -> {
            if (source.equals(second)) Files.write(target, before);
            Files.move(source, target);
        });
        var imports = new ImportHistory(data.resolve("import-history"), archive, new OperationLog(data.resolve("operations.jsonl")));
        assertThrows(ImportHistory.PartialWrite.class, () -> imports.renameBatch(plan));
        assertEquals(List.of(first), store().latest().paths());
        assertFalse(Files.exists(game.resolve("Second (2).msch")));
        store().undo();
        assertArrayEquals(before, Files.readAllBytes(game.resolve("Second.msch")));
        assertArrayEquals(before, Files.readAllBytes(first));
        assertArrayEquals(after, Files.readAllBytes(second));
    }

    @Test void interruptedRenameRecoversAndOffersAnAlternateUndoWithoutOverwriting() throws Exception {
        Path file = Files.write(game.resolve("before.msch"), before);
        var plan = store().planRenames(List.of(SchematicInput.read(file)));
        store().renameAll(plan);
        var batch = store().latest();
        Path moved = plan.values().iterator().next();
        setStatus(data.resolve("archive-history").resolve(batch.batchArchives().getFirst().operationId() + ".json"), PREPARED);
        setStatus(data.resolve("import-history").resolve(batch.id() + ".json"), PREPARED);
        assertEquals(Set.of(file, moved), Set.copyOf(store().reconcile().changed()));
        Files.write(file, after);
        var conflicts = store().latest().restoreConflicts();
        assertEquals(Map.of(file, game.resolve("before (2).msch")), conflicts);
        assertThrows(IOException.class, () -> store().undo());
        store().undoTo(batch.id(), conflicts);
        assertArrayEquals(after, Files.readAllBytes(file));
        assertArrayEquals(before, Files.readAllBytes(conflicts.get(file)));
        assertFalse(Files.exists(moved));
    }

    @Test void renameSkipsMissingTitlesAndNonLibraryFiles() throws Exception {
        var blank = SchematicInput.read(Files.write(game.resolve("a.msch"), schematic("[red][]", 3)));
        var invalid = SchematicInput.read(Files.write(game.resolve("b.msch"), new byte[]{0}));
        var outside = SchematicInput.read(Files.write(root.resolve("other.msch"), before));
        assertTrue(store().planRenames(List.of(blank, invalid, outside, SchematicInput.read(before, null))).isEmpty());
        assertTrue(store().renameAll(Map.of()).changed().isEmpty());
        assertFalse(Files.exists(data));
    }

    @Test void recoverSelectedArchiveWithoutUndoingNewerChangesOrSplittingBatches() throws Exception {
        Path old = Files.write(game.resolve("old.msch"), before);
        Path recent = Files.write(game.resolve("recent.msch"), after);
        store().archive(List.of(SchematicInput.read(old)), game, MOVE_TO_ARCHIVE_FOLDER);
        var selection = store().latest();
        assertArrayEquals(before, Files.readAllBytes(selection.archived()));
        store().archive(List.of(SchematicInput.read(recent)), game, APPEND_ARCHIVED_EXTENSION);
        Files.write(old, after);
        assertThrows(IOException.class, () -> store().restoreArchive(selection.id(), null));
        Path copy = game.resolve("copy.msch");
        assertEquals(List.of(copy), store().restoreArchive(selection.id(), copy).changed());
        assertArrayEquals(before, Files.readAllBytes(copy));
        assertArrayEquals(after, Files.readAllBytes(old));
        assertEquals(List.of(recent), store().latest().paths());
        store().undo();
        store().archive(List.of(SchematicInput.read(old), SchematicInput.read(recent)), game, MOVE_TO_ARCHIVE_FOLDER);
        var batch = store().latest();
        assertThrows(IOException.class, () -> store().restoreArchive(batch.id(), null));
        assertEquals(batch, store().latest());
        store().undo();
        assertArrayEquals(after, Files.readAllBytes(recent));
    }

    @Test void restartUndoAcrossSavesEditsSingleArchivesAndBatches() throws Exception {
        LibraryFilesStore store = store();
        Path file = store.save(SchematicInput.read(before, null), game, "一").changed().getFirst();
        Path other = Files.write(game.resolve("另一个.msch"), after);
        assertEquals(List.of(file), store.edit(SchematicInput.read(file), after).changed());
        assertArrayEquals(after, Files.readAllBytes(file));
        store.archive(List.of(SchematicInput.read(file), SchematicInput.read(other)), game, MOVE_TO_ARCHIVE_FOLDER);
        Path third = Files.write(game.resolve("three.msch"), before);
        store.archive(List.of(SchematicInput.read(third)), game, APPEND_ARCHIVED_EXTENSION);

        assertEquals(List.of("ARCHIVE", "ARCHIVE_BATCH", "EDIT", "SAVE"),
            store().history().stream().map(LibraryFilesStore.Item::kind).toList());
        assertTrue(store().reconcile().changed().isEmpty());
        assertEquals(List.of(third), store().undo().changed());
        assertTrue(store().undo().changed().containsAll(List.of(file, other)));
        assertArrayEquals(after, Files.readAllBytes(file));
        assertEquals("EDIT", store().latest().kind());
        assertEquals(List.of(file), store().undo().changed());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(List.of(file), store().undo().changed());
        assertFalse(Files.exists(file));
        assertNull(store().latest());
        assertTrue(store().history().stream().allMatch(item -> item.status() == UNDONE));
    }

    @Test void editRequiresAReadableLocalMschAndRejectsStaleOrUnchangedRevisionsWithoutJournaling() throws Exception {
        Path file = Files.write(game.resolve("a.MSCH"), before);
        SchematicInput original = SchematicInput.read(file);
        assertTrue(store().edit(original, before).changed().isEmpty());
        assertFalse(Files.exists(data));
        Files.write(file, schematic("External change", 3));
        assertThrows(ArchiveService.ContentChangedException.class, () -> store().edit(original, after));
        assertArrayEquals(schematic("External change", 3), Files.readAllBytes(file));
        assertThrows(IOException.class, () -> store().edit(SchematicInput.read(file), new byte[3]));
        for (Path invalid : List.of(root.resolve("outside.msch"), game.resolve("copy.txt"),
            Files.createDirectories(game.resolve("_archive")).resolve("ignored.msch"))) {
            Files.write(invalid, before);
            assertThrows(IOException.class, () -> store().edit(SchematicInput.read(before, invalid), after));
            assertArrayEquals(before, Files.readAllBytes(invalid));
        }
        assertTrue(store().history().isEmpty());
    }

    @Test void batchTagSelectionLeavesReadOnlyFilesAlone() throws Exception {
        Path one = Files.write(game.resolve("editable.msch"), before);
        Path two = Files.write(game.resolve("locked.msch"), before);
        try {
            two.toFile().setWritable(false, false);
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isWritable(two));
            var counts = new java.util.ArrayList<Integer>();
            assertEquals(Set.of(one), store().writableEditTargets(List.of(one, two), OrderedWork.SERIAL, () -> false, counts::add));
            assertEquals(List.of(1, 2), counts);
        } finally {
            two.toFile().setWritable(true, true);
        }
    }

    @Test void batchHistoryKeepsActualNumberedArchivePathsAcrossRestart() throws Exception {
        Path first = Files.write(game.resolve("one.msch"), before);
        Path collision = Files.write(game.resolve("one.msch.archived"), after);
        Path second = Files.write(game.resolve("two.msch"), after);
        store().archive(List.of(SchematicInput.read(first), SchematicInput.read(second)), game, APPEND_ARCHIVED_EXTENSION);
        var item = store().latest();
        assertEquals(List.of(first, second), item.paths());
        assertEquals(2, item.batchArchives().size());
        var stored = StoredPaths.resolve(item.batchArchives().getFirst().archivedPath());
        assertNotEquals(collision, stored);
        assertArrayEquals(before, Files.readAllBytes(stored));
        assertArrayEquals(after, Files.readAllBytes(collision));
        store().undo();
        assertTrue(store().history().getFirst().batchArchives().stream().allMatch(a -> a.status() == UNDONE));
    }

    @Test void filteredTagEditIsOneRestartSafeUndoAndSkipsUnchangedFiles() throws Exception {
        Path one = Files.write(game.resolve("one.msch"), before);
        Path two = Files.write(game.resolve("two.msch"), before);
        Path same = Files.write(game.resolve("same.msch"), after);
        var change = store().editAll(Map.of(SchematicInput.read(one), after, SchematicInput.read(two), after,
            SchematicInput.read(same), after));
        assertEquals(2, change.changed().size());
        assertEquals(1, store().history().size());
        assertEquals(change.changed(), store().latest().paths());
        assertEquals(change.changed(), store().undo().changed());
        assertNull(store().latest());
        assertEquals(1, store().history().size());
        assertArrayEquals(before, Files.readAllBytes(one));
        assertArrayEquals(before, Files.readAllBytes(two));
        assertArrayEquals(after, Files.readAllBytes(same));
    }

    @Test void staleLaterEditOrUndoBlocksEarlierWritesAndKeepsTheRestRecoverable() throws Exception {
        Path one = Files.write(game.resolve("one.msch"), before);
        Path two = Files.write(game.resolve("two.msch"), before);
        var changes = new LinkedHashMap<SchematicInput, byte[]>();
        changes.put(SchematicInput.read(one), after);
        changes.put(SchematicInput.read(two), after);
        byte[] foreign = schematic("External change", 3);
        Files.write(two, foreign);
        assertThrows(IOException.class, () -> store().editAll(changes));
        assertArrayEquals(before, Files.readAllBytes(one));
        assertTrue(store().history().isEmpty());
        Files.write(two, before);
        store().editAll(changes);
        Files.write(two, foreign);
        assertThrows(IOException.class, () -> store().undo());
        assertArrayEquals(after, Files.readAllBytes(one));
        assertArrayEquals(foreign, Files.readAllBytes(two));
        assertEquals(List.of(one), store().undo().changed());
        assertArrayEquals(before, Files.readAllBytes(one));
    }

    @Test void changedFileOrDamagedBackupMustSurviveAnUndoAttempt() throws Exception {
        Path file = Files.write(game.resolve("a.msch"), before);
        store().edit(SchematicInput.read(file), after);
        byte[] foreign = schematic("Third", 3);
        Files.write(file, foreign);
        assertThrows(IOException.class, () -> store().undo());
        assertArrayEquals(foreign, Files.readAllBytes(file));
        assertEquals(NEEDS_REVIEW, store().history().getFirst().status());
        store().edit(SchematicInput.read(file), after);
        Files.write(data.resolve("edit-history").resolve(store().latest().id() + ".bak"), before);
        assertThrows(IOException.class, () -> store().undo());
        assertArrayEquals(after, Files.readAllBytes(file));
        assertEquals(NEEDS_REVIEW, store().history().getFirst().status());
    }

    @Test void recoverBothSidesOfAnInterruptedAtomicMoveWithoutWritingOverAThirdRevision() throws Exception {
        Path file = Files.write(game.resolve("a.msch"), before);
        store().edit(SchematicInput.read(file), after);
        Path record = data.resolve("edit-history").resolve(store().latest().id() + ".json");
        for (ArchiveStatus pending : List.of(PREPARED, UNDO_PREPARED)) {
            for (byte[] current : List.of(before, after, schematic("Unexpected", 7))) {
                Files.write(file, current);
                setStatus(record, pending);
                assertEquals(List.of(file), store().reconcile().changed());
                ArchiveStatus expected = current == before ? (pending == PREPARED ? FAILED : UNDONE)
                    : current == after ? APPLIED : NEEDS_REVIEW;
                assertEquals(expected, store().history().getFirst().status());
                assertArrayEquals(current, Files.readAllBytes(file));
                assertTrue(store().reconcile().changed().isEmpty());
            }
        }
    }

    @Test void unsupportedAtomicMoveLeavesBothAnEditAndItsUndoIntact() throws Exception {
        Path file = Files.write(game.resolve("a.msch"), before);
        EditHistory unavailable = new EditHistory(data.resolve("edit-history"), game, (temporary, target) -> {
            assertEquals(file.getParent(), temporary.getParent());
            assertEquals(file, target);
            throw new AtomicMoveNotSupportedException(temporary.toString(), target.toString(), "not supported");
        });
        assertThrows(AtomicMoveNotSupportedException.class, () -> unavailable.edit(SchematicInput.read(file), after));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(FAILED, store().history().getFirst().status());
        store().edit(SchematicInput.read(file), after);
        String id = store().latest().id();
        assertThrows(AtomicMoveNotSupportedException.class, () -> unavailable.undo(id));
        assertArrayEquals(after, Files.readAllBytes(file));
        assertEquals(id, store().latest().id());
        store().undo();
        assertArrayEquals(before, Files.readAllBytes(file));
        try (var files = Files.list(game)) { assertEquals(List.of(file), files.toList()); }
    }

    @Test void staleLaterTargetBlocksTheBatchBeforeItsFirstMove() throws Exception {
        Path first = Files.write(game.resolve("one.msch"), before);
        Path second = Files.write(game.resolve("two.msch"), before);
        var targets = List.of(SchematicInput.read(first), SchematicInput.read(second));
        Files.write(second, after);
        assertThrows(ArchiveService.ContentChangedException.class,
            () -> store().archive(targets, game, MOVE_TO_ARCHIVE_FOLDER));
        assertArrayEquals(before, Files.readAllBytes(first));
        assertArrayEquals(after, Files.readAllBytes(second));
        assertTrue(store().history().isEmpty());
    }

    @Test void clearHistoryDeletesEditBackupsAndPreservesFilesArchivesAndLog() throws Exception {
        Path file = Files.write(game.resolve("a.msch"), before);
        store().edit(SchematicInput.read(file), after);
        Path backup = data.resolve("edit-history").resolve(store().latest().id() + ".bak");
        assertArrayEquals(before, Files.readAllBytes(backup));
        Path other = store().save(SchematicInput.read(before, null), game, "other").changed().getFirst();
        store().archive(List.of(SchematicInput.read(other)), game, APPEND_ARCHIVED_EXTENSION);
        store().clearHistory();
        assertFalse(Files.exists(backup));
        assertTrue(store().history().isEmpty());
        assertArrayEquals(after, Files.readAllBytes(file));
        assertArrayEquals(before, Files.readAllBytes(game.resolve("other.msch.archived")));
        assertEquals(List.of("logEdit", "logSave", "logArchive", "logClearUndo"),
            store().log().stream().map(OperationLog.Entry::messageKey).toList());
    }

    @Test void unrelatedFilesInHistoryFoldersDoNotBelongToTheUndoJournal() throws Exception {
        List<Path> extras = List.of(data.resolve("import-history/settings.json"),
            data.resolve("archive-history/export.json"), data.resolve("edit-history/notes.json"),
            data.resolve("edit-history/" + "a".repeat(36) + ".bak"));
        for (Path file : extras) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "unrelated content");
        }
        store().clearHistory();
        for (Path file : extras) assertEquals("unrelated content", Files.readString(file));
        assertTrue(store().history().isEmpty());
        assertTrue(store().reconcile().changed().isEmpty());
    }

    @Test void aRedirectedLogCannotAppendToTheEditedSchematic() throws Exception {
        Path file = Files.write(game.resolve("one.msch"), before);
        Path log = Files.createDirectories(data).resolve("operations.jsonl");
        try { Files.createSymbolicLink(log, file); }
        catch (IOException | UnsupportedOperationException unavailable) {
            org.junit.jupiter.api.Assumptions.abort("File symlinks unavailable: " + unavailable);
        }
        LibraryFilesStore.Change edit = store().edit(SchematicInput.read(file), after);
        assertArrayEquals(after, Files.readAllBytes(file));
        assertNotNull(edit.warning());
        assertNotNull(store().undo().warning());
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test void missingMergeRootIsRetryableBeforePublication() throws Exception {
        Path incoming = Files.createDirectory(root.resolve("incoming"));
        var input = SchematicInput.read(Files.write(incoming.resolve("new.msch"), before));
        var plan = new MergePlan(incoming, List.of(), List.of(input));
        Path moved = Files.move(game, root.resolve("moved"));
        assertThrows(MergeTargetException.class, () -> store().merge(plan, game, APPEND_ARCHIVED_EXTENSION));
        assertTrue(store().history().isEmpty());
        Files.move(moved, game);
        assertEquals(List.of(game.resolve("incoming/new.msch")),
            store().merge(plan, game, APPEND_ARCHIVED_EXTENSION).changed());
    }

    @Test void unwritableRestoreFolderBlocksRemovalOfMergeAdditions() throws Exception {
        Path incoming = Files.createDirectory(root.resolve("incoming"));
        Path folder = Files.createDirectory(game.resolve("old"));
        Path old = Files.write(folder.resolve("old.msch"), before);
        var original = SchematicInput.read(old);
        var addition = SchematicInput.read(Files.write(incoming.resolve("new.msch"), after));
        var catalog = BlockCatalog.loadDefault();
        var matches = MatchIndex.compareAcross(
            List.of(ProjectionBuilder.prepare(original, catalog, Rules.defaults()).prepared()),
            List.of(ProjectionBuilder.prepare(addition, catalog, Rules.defaults()).prepared()),
            new SearchOptions(0), () -> false);
        var plan = new MergePlan(incoming, List.of(original), List.of(addition)).compared(matches).choose(addition.id(), true);
        assertEquals(List.of(original), plan.replacements());
        store().merge(plan, game, MOVE_TO_ARCHIVE_FOLDER);
        Path imported = game.resolve("incoming/new.msch");
        try {
            folder.toFile().setWritable(false, false);
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isWritable(folder));
            assertThrows(IOException.class, () -> store().undo());
            assertArrayEquals(after, Files.readAllBytes(imported));
            assertEquals(Map.of(old, old), store().latest().restoreConflicts());
        } finally {
            folder.toFile().setWritable(true, true);
        }
        store().undo();
        assertFalse(Files.exists(imported));
        assertArrayEquals(before, Files.readAllBytes(old));
    }

    @Test void gameMergeConvertsFromConfirmedBytesBeforeNumberingWhileExternalCopiesRetainTxt() throws Exception {
        Path incoming = Files.createDirectory(root.resolve("incoming"));
        byte[] txt = ("msch: " + Base64.getEncoder().encodeToString(before) + "\r\n").getBytes(StandardCharsets.UTF_16);
        Path text = Files.write(incoming.resolve("shared.TxT"), txt);
        Path binary = Files.write(incoming.resolve("shared.MSCH"), after);
        SchematicInput confirmedText = SchematicInput.read(text);
        MergePlan plan = new MergePlan(incoming, List.of(), List.of(confirmedText, SchematicInput.read(binary)));
        Path target = Files.createDirectories(game.resolve("incoming"));
        Files.writeString(target.resolve("shared.msch"), "preserve");
        Files.writeString(text, "changed after confirmation");
        Path first = target.resolve("shared (2).msch"), second = target.resolve("shared (3).msch");
        assertEquals(List.of(first, second), store().merge(plan, game, APPEND_ARCHIVED_EXTENSION).changed());
        assertArrayEquals(before, Files.readAllBytes(first));
        assertArrayEquals(after, Files.readAllBytes(second));
        assertEquals(List.of(first, second), store().undo().changed());
        assertEquals("preserve", Files.readString(target.resolve("shared.msch")));
        assertFalse(Files.exists(first));
        assertFalse(Files.exists(second));
        assertEquals("changed after confirmation", Files.readString(text));

        Path external = Files.createDirectory(root.resolve("external"));
        store().merge(plan, external, APPEND_ARCHIVED_EXTENSION);
        assertArrayEquals(txt, Files.readAllBytes(external.resolve("incoming/shared.txt")));
        Path copy = store().save(confirmedText, game, "copy").changed().getFirst();
        assertEquals(game.resolve("copy.msch"), copy);
        assertArrayEquals(before, Files.readAllBytes(copy));
    }

    @Test void noLoggingFailureCanStopAnEditSaveOrTheirUndo() throws Exception {
        Files.createDirectories(data.resolve("operations.jsonl"));
        LibraryFilesStore.Change save = store().save(SchematicInput.read(before, null), game, "a");
        assertNotNull(save.warning());
        Path path = save.changed().getFirst();
        assertNotNull(store().edit(SchematicInput.read(path), after).warning());
        assertNotNull(store().undo().warning());
        assertArrayEquals(before, Files.readAllBytes(path));
        assertNotNull(store().undo().warning());
        assertFalse(Files.exists(path));
        assertNull(store().latest());
    }

    @Test void restartCompletesPartialUndoAgainstTheConvertedBytesOnly() throws Exception {
        Path incoming = Files.createDirectory(root.resolve("new"));
        Path a = Files.write(incoming.resolve("a.msch"), before);
        String code = Base64.getEncoder().encodeToString(after);
        Path b = Files.writeString(incoming.resolve("b.txt"), code);
        MergePlan plan = new MergePlan(incoming, List.of(), List.of(SchematicInput.read(a), SchematicInput.read(b)));
        var paths = store().merge(plan, game, APPEND_ARCHIVED_EXTENSION).changed();
        Path journal = data.resolve("import-history").resolve(store().latest().id() + ".json");
        setStatus(journal, UNDO_PREPARED);
        Files.delete(paths.getFirst());
        assertEquals(paths, store().reconcile().changed());
        assertFalse(Files.exists(paths.getLast()));
        assertArrayEquals(before, Files.readAllBytes(a));
        assertEquals(code, Files.readString(b));
        assertEquals(UNDONE, store().history().getFirst().status());
        assertNull(store().latest());
    }

    @Test void occupiedArchiveRestoreCanBeRetriedAtAnAlternatePath() throws Exception {
        Path file = Files.write(game.resolve("one.msch"), before);
        store().archive(List.of(SchematicInput.read(file)), game, APPEND_ARCHIVED_EXTENSION);
        Files.write(file, after);
        assertThrows(IOException.class, () -> store().undo());
        assertEquals(file, store().latest().paths().getFirst());
        assertNotNull(store().latest().error());
        Path alternate = game.resolve("nested/different.msch");
        assertEquals(List.of(alternate), store().undo(alternate).changed());
        assertArrayEquals(before, Files.readAllBytes(alternate));
        assertArrayEquals(after, Files.readAllBytes(file));
    }

    @Test void batchReservesAllOriginalNamesAndChecksLateCollisionsBeforeMovingAnyFile() throws Exception {
        Path first = Files.write(game.resolve("one.msch"), before);
        Path reserved = Files.write(game.resolve("one (2).msch"), after);
        Path second = Files.write(game.resolve("two.msch"), before);
        store().archive(List.of(SchematicInput.read(first), SchematicInput.read(reserved), SchematicInput.read(second)),
            game, MOVE_TO_ARCHIVE_FOLDER);
        Files.write(first, after);
        Files.write(second, after);
        var batch = store().latest();
        Path alternate = game.resolve("one (3).msch"), other = game.resolve("two (2).msch");
        assertEquals(Map.of(first, alternate, second, other), batch.restoreConflicts());
        assertThrows(IOException.class, () -> store().undoTo(batch.id(), Map.of(first, alternate, second, alternate)));
        assertThrows(IOException.class, () -> store().undoTo(batch.id(), Map.of(first, reserved, second, alternate)));
        Files.write(alternate, after);
        assertThrows(IOException.class, () -> store().undoTo(batch.id(), Map.of(first, alternate, second, other)));
        assertFalse(Files.exists(reserved));
        assertFalse(Files.exists(other));
        assertEquals(batch.id(), store().latest().id());
        Path selected = root.resolve("other/备份.msch");
        var change = store().undoTo(batch.id(), Map.of(first, selected, second, other));
        assertTrue(change.changed().containsAll(List.of(selected, other, reserved)));
        assertArrayEquals(before, Files.readAllBytes(selected));
        assertArrayEquals(before, Files.readAllBytes(other));
        for (Path unchanged : List.of(first, second, reserved, alternate))
            assertArrayEquals(after, Files.readAllBytes(unchanged));
        var restored = store().history().getFirst();
        assertEquals(UNDONE, restored.status());
        assertEquals(List.of(selected, reserved, other), restored.paths());
        assertTrue(restored.restoreConflicts().isEmpty());
        assertNull(store().latest());
    }

    @Test void restartUsesTheConfirmedDestinationsForEveryFileAfterAnInterruptedMove() throws Exception {
        Path first = Files.write(game.resolve("a.msch"), before), second = Files.write(game.resolve("b.msch"), after);
        store().archive(List.of(SchematicInput.read(first), SchematicInput.read(second)), game, APPEND_ARCHIVED_EXTENSION);
        Files.write(first, after);
        Files.write(second, before);
        var batch = store().latest();
        Path a = game.resolve("恢复/a.msch"), b = game.resolve("恢复/b.msch");
        class Interrupt extends Error {}
        var archives = new ArchiveService(data.resolve("archive-history"), (source, target) -> {
            Files.move(source, target);
            throw new Interrupt();
        });
        var imports = new ImportHistory(data.resolve("import-history"), archives, new OperationLog(data.resolve("operations.jsonl")));
        assertThrows(Interrupt.class, () -> imports.undo(batch.id(), Map.of(first, a, second, b)));
        assertEquals(UNDO_PREPARED, store().history().getFirst().status());
        assertTrue(store().reconcile().changed().containsAll(List.of(a, b)));
        assertArrayEquals(before, Files.readAllBytes(a));
        assertArrayEquals(after, Files.readAllBytes(b));
        assertArrayEquals(after, Files.readAllBytes(first));
        assertArrayEquals(before, Files.readAllBytes(second));
        assertNull(store().latest());
        assertTrue(store().reconcile().changed().isEmpty());
    }

    @Test void blockedParentOffersAnAlternateAndAStalePromptNeverUndoesANewerOperation() throws Exception {
        Path parent = Files.createDirectory(game.resolve("gone"));
        Path old = Files.write(parent.resolve("old.msch"), before);
        Path other = Files.write(game.resolve("other.msch"), after);
        store().archive(List.of(SchematicInput.read(old), SchematicInput.read(other)), game, MOVE_TO_ARCHIVE_FOLDER);
        Files.delete(parent);
        Files.write(parent, after);
        var batch = store().latest();
        assertEquals(Map.of(old, old), batch.restoreConflicts());
        Path copy = game.resolve("copy.msch");
        Path added = store().save(SchematicInput.read(after, null), game, "recent").changed().getFirst();
        assertThrows(IOException.class, () -> store().undoTo(batch.id(), Map.of(old, copy)));
        assertArrayEquals(after, Files.readAllBytes(added));
        store().undo();
        assertThrows(IOException.class, () -> store().undo());
        assertFalse(Files.exists(other));
        store().undoTo(batch.id(), Map.of(old, copy));
        assertArrayEquals(before, Files.readAllBytes(copy));
        assertArrayEquals(after, Files.readAllBytes(other));
        assertArrayEquals(after, Files.readAllBytes(parent));
    }

    @Test void reconcileSurfacesAnAmbiguousArchivePairWithoutTouchingEitherFile() throws Exception {
        Path file = Files.write(game.resolve("a.msch"), before);
        store().archive(List.of(SchematicInput.read(file)), game, APPEND_ARCHIVED_EXTENSION);
        setStatus(data.resolve("archive-history").resolve(store().latest().id() + ".json"), PREPARED);
        Files.write(file, after);
        LibraryFilesStore.Change recovery = store().reconcile();
        assertEquals(List.of(file), recovery.changed());
        assertNotNull(recovery.warning());
        assertEquals(NEEDS_REVIEW, store().history().getFirst().status());
        assertArrayEquals(after, Files.readAllBytes(file));
        assertArrayEquals(before, Files.readAllBytes(game.resolve("a.msch.archived")));
    }

    @Test void refuseOverlappingRootsAndRedirectedPathsEvenWhenReplacementIsByteIdentical() throws Exception {
        Path nested = Files.createDirectory(game.resolve("nested"));
        Path foreign = Files.createDirectory(root.resolve("other"));
        Path file = Files.write(nested.resolve("src.msch"), before);
        MergePlan plan = new MergePlan(nested, List.of(), List.of(SchematicInput.read(file)));
        assertThrows(IOException.class, () -> store().merge(plan, game, APPEND_ARCHIVED_EXTENSION));
        store().edit(SchematicInput.read(file), after);
        Files.move(nested, foreign.resolve("moved"));
        try { Files.createSymbolicLink(nested, foreign.resolve("moved")); }
        catch (IOException | UnsupportedOperationException unavailable) {
            org.junit.jupiter.api.Assumptions.abort("Directory symlinks unavailable: " + unavailable);
        }
        assertThrows(IOException.class, () -> store().undo());
        assertThrows(IOException.class, () -> store().edit(SchematicInput.read(file), before));
        assertThrows(IOException.class, () -> store().archive(List.of(SchematicInput.read(file)), game,
            APPEND_ARCHIVED_EXTENSION));
        assertArrayEquals(after, Files.readAllBytes(foreign.resolve("moved/src.msch")));
    }

    private LibraryFilesStore store() { return new LibraryFilesStore(data, game); }

    private static void setStatus(Path record, ArchiveStatus pending) throws IOException {
        JsonObject body = new Gson().fromJson(Files.readString(record), JsonObject.class);
        body.addProperty("status", pending.name());
        Files.writeString(record, body.toString());
    }

    private static byte[] schematic(String name, int x) throws IOException {
        return MschSchematic.write(MschSchematic.create(8, 8, Map.of("name", name),
            List.of(MschSchematic.tile("router", x, 0, null, 0, 0))));
    }
}
