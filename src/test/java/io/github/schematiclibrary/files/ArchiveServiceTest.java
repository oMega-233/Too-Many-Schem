package io.github.schematiclibrary.files;

import com.google.gson.GsonBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveServiceTest {
    @TempDir Path temporaryDirectory;

    @Test
    void bothArchiveModesPreserveBytesAndUndoQuicklyWithoutOverwritingANameCollision() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path archiveDirectory = Files.createDirectory(library.getParent().resolve("_archive"));
        Files.writeString(archiveDirectory.resolve("plan.msch"), "keep this existing file");
        byte[] original = "reviewed schematic bytes".getBytes(StandardCharsets.UTF_8);
        Path source = library.resolve("plan.msch");
        Files.write(source, original);
        ArchiveService service = new ArchiveService(temporaryDirectory.resolve("data/archive-history"));

        ArchiveRecord moved = service.archive(source, sha256(original), library,
                ArchiveMode.MOVE_TO_ARCHIVE_FOLDER, "batch-a");

        assertEquals(ArchiveStatus.APPLIED, moved.status());
        assertEquals("batch-a", moved.batchId());
        assertEquals(archiveDirectory.resolve("plan (2).msch").toAbsolutePath(), Path.of(moved.archivedPath()));
        assertFalse(Files.exists(source));
        assertFalse(Files.exists(library.resolve("_archive")));
        assertEquals(library.getParent(), Path.of(moved.archivedPath()).getParent().getParent());
        assertEquals("keep this existing file", Files.readString(archiveDirectory.resolve("plan.msch")));
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(Path.of(moved.archivedPath()))));
        assertEquals(ArchiveStatus.UNDONE, service.undo(moved.operationId()).status());
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(source)));

        Path secondSource = library.resolve("second.msch");
        byte[] second = "another schematic".getBytes(StandardCharsets.UTF_8);
        Files.write(secondSource, second);
        ArchiveRecord renamed = service.archive(secondSource, sha256(second), library,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION);

        assertEquals(ArchiveStatus.APPLIED, renamed.status());
        assertEquals(secondSource.resolveSibling("second.msch.archived").toAbsolutePath(),
                Path.of(renamed.archivedPath()));
        assertEquals(ArchiveStatus.UNDONE, service.undo(renamed.operationId()).status());
        assertTrue(java.util.Arrays.equals(second, Files.readAllBytes(secondSource)));
    }

    @Test
    void undoRecreatesARemovedOriginalFolderAndReportsAFolderBlockedByAFile() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path category = Files.createDirectory(library.resolve("category"));
        Path blockedFolder = Files.createDirectory(library.resolve("blocked"));
        byte[] original = "schematic in a folder".getBytes(StandardCharsets.UTF_8);
        Path source = category.resolve("x.msch"), blockedSource = blockedFolder.resolve("y.msch");
        Files.write(source, original); Files.write(blockedSource, original);
        ArchiveService service = new ArchiveService(temporaryDirectory.resolve("history"));
        ArchiveRecord moved = service.archive(source, sha256(original), library, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER);
        ArchiveRecord blocked = service.archive(blockedSource, sha256(original), library, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER);
        Files.delete(category);
        Files.delete(blockedFolder);
        Files.writeString(blockedFolder, "a file where the folder was");

        assertEquals(ArchiveStatus.UNDONE, service.undo(moved.operationId()).status());
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(source)));

        ArchiveRecord refused = service.undo(blocked.operationId());
        assertEquals(ArchiveStatus.APPLIED, refused.status());
        assertTrue(refused.error().contains(blockedFolder.toString()), refused.error());
        assertEquals("a file where the folder was", Files.readString(blockedFolder));
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(Path.of(blocked.archivedPath()))));
    }

    @Test
    void latestAppliedUsesArchiveCreationOrderInsteadOfLastUpdatedTime() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path history = Files.createDirectory(temporaryDirectory.resolve("history"));
        String digest = sha256("schematic".getBytes(StandardCharsets.UTF_8));
        String olderCreatedAt = "2026-09-01T00:00:00Z";
        String newerCreatedAt = "2026-09-02T00:00:00Z";
        ArchiveRecord older = recordAt(library.resolve("older.msch"), library.resolve("older.msch.archived"),
                ArchiveMode.APPEND_ARCHIVED_EXTENSION, digest, olderCreatedAt, "2026-09-03T00:00:00Z");
        ArchiveRecord newer = recordAt(library.resolve("newer.msch"), library.resolve("newer.msch.archived"),
                ArchiveMode.APPEND_ARCHIVED_EXTENSION, digest, newerCreatedAt, newerCreatedAt);
        writeRecord(history, older);
        writeRecord(history, newer);

        ArchiveService service = new ArchiveService(history);
        assertEquals(newer.operationId(), service.latestApplied().operationId());
        writeRecord(history, newer.withState(ArchiveStatus.UNDONE, null, null, Instant.now().toString()));
        assertEquals(older.operationId(), service.latestApplied().operationId());
    }

    @Test
    void refusesChangedSourceBeforeCreatingAnOperation() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path source = library.resolve("plan.msch");
        Files.writeString(source, "new bytes");
        ArchiveService service = new ArchiveService(temporaryDirectory.resolve("history"));

        ArchiveService.ContentChangedException changed = assertThrows(ArchiveService.ContentChangedException.class,
                () -> service.archive(source, sha256("reviewed bytes".getBytes(StandardCharsets.UTF_8)), library,
                        ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));

        assertEquals(source.toAbsolutePath(), changed.sourcePath());
        assertTrue(Files.exists(source));
        assertTrue(service.history().isEmpty());
    }

    @Test
    void onlyArchivesDirectMschFilesFromTheSelectedLibrary() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path nestedDirectory = Files.createDirectory(library.resolve("_archive"));
        Path nestedSchematic = nestedDirectory.resolve("old.msch");
        Path wrongExtension = library.resolve("old.msch.archived");
        Path externalSchematic = temporaryDirectory.resolve("outside.msch");
        byte[] bytes = "schematic".getBytes(StandardCharsets.UTF_8);
        Files.write(nestedSchematic, bytes);
        Files.write(wrongExtension, bytes);
        Files.write(externalSchematic, bytes);
        ArchiveService service = new ArchiveService(temporaryDirectory.resolve("history"));
        String digest = sha256(bytes);

        assertThrows(IllegalArgumentException.class, () -> service.archive(nestedSchematic, digest, library,
                ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));
        assertThrows(IllegalArgumentException.class, () -> service.archive(wrongExtension, digest, library,
                ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));
        assertThrows(IllegalArgumentException.class, () -> service.archive(externalSchematic, digest, library,
                ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));
        assertTrue(Files.exists(nestedSchematic));
        assertTrue(Files.exists(wrongExtension));
        assertTrue(Files.exists(externalSchematic));
    }

    @Test
    void failedPreparedRecordWriteNeverMovesTheSource() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path source = library.resolve("plan.msch");
        byte[] original = "schematic".getBytes(StandardCharsets.UTF_8);
        Files.write(source, original);
        Path historyPath = temporaryDirectory.resolve("history-is-a-file");
        Files.writeString(historyPath, "not a directory");
        ArchiveService service = new ArchiveService(historyPath);

        assertThrows(IOException.class, () -> service.archive(source, sha256(original), library,
                ArchiveMode.MOVE_TO_ARCHIVE_FOLDER));

        assertTrue(Files.exists(source));
        try (var archivedFiles = Files.list(library.getParent().resolve("_archive"))) {
            assertEquals(0, archivedFiles.count());
        }
    }

    @Test
    void moveCompletionIsRecoveredWhenTheCallerSeesAnInterruptionBeforeTheFinalRecordWrite() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path source = library.resolve("plan.msch");
        byte[] original = "schematic".getBytes(StandardCharsets.UTF_8);
        Files.write(source, original);
        Path history = temporaryDirectory.resolve("history");
        ArchiveService interruptedArchive = new ArchiveService(history, (from, to) -> {
            Files.move(from, to);
            throw new IOException("simulated interruption after archive move");
        });

        ArchiveRecord applied = interruptedArchive.archive(source, sha256(original), library,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION);
        assertEquals(ArchiveStatus.APPLIED, applied.status());
        assertTrue(Files.exists(Path.of(applied.archivedPath())));
        assertFalse(Files.exists(source));

        ArchiveService interruptedUndo = new ArchiveService(history, (from, to) -> {
            Files.move(from, to);
            throw new IOException("simulated interruption after undo move");
        });
        ArchiveRecord undone = interruptedUndo.undo(applied.operationId());
        assertEquals(ArchiveStatus.UNDONE, undone.status());
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(source)));
        assertFalse(Files.exists(Path.of(applied.archivedPath())));
    }

    @Test
    void undoKeepsAnOccupiedOriginalAndRestoresToTheChosenAlternative() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path source = library.resolve("plan.msch");
        byte[] original = "archived bytes".getBytes(StandardCharsets.UTF_8);
        Files.write(source, original);
        ArchiveService service = new ArchiveService(temporaryDirectory.resolve("history"));
        ArchiveRecord applied = service.archive(source, sha256(original), library,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION);
        Files.writeString(source, "new unrelated file");

        ArchiveRecord conflict = service.undo(applied.operationId());

        assertEquals(ArchiveStatus.APPLIED, conflict.status());
        assertTrue(conflict.error().contains("occupied"));
        assertEquals("new unrelated file", Files.readString(source));
        assertTrue(Files.exists(Path.of(applied.archivedPath())));

        Path alternate = library.resolve("restored-plan.msch");
        ArchiveRecord undone = service.undo(applied.operationId(), alternate);
        assertEquals(ArchiveStatus.UNDONE, undone.status());
        assertEquals(alternate.toAbsolutePath(), Path.of(undone.restorePath()));
        assertEquals("new unrelated file", Files.readString(source));
        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(alternate)));
    }

    @Test
    void startupReconciliationResolvesPreparedAndInterruptedUndoStatesFromDisk() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        Path archiveDirectory = Files.createDirectory(library.resolve("_archive"));
        byte[] bytes = "same content".getBytes(StandardCharsets.UTF_8);
        String digest = sha256(bytes);
        Path preparedSource = library.resolve("prepared.msch");
        Path preparedTarget = archiveDirectory.resolve("prepared.msch");
        Files.write(preparedSource, bytes);
        ArchiveRecord prepared = record(preparedSource, preparedTarget, null, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER,
                digest, ArchiveStatus.PREPARED);
        Path movedSource = library.resolve("moved.msch");
        Path movedTarget = archiveDirectory.resolve("moved.msch");
        Files.write(movedTarget, bytes);
        ArchiveRecord moved = record(movedSource, movedTarget, null, ArchiveMode.MOVE_TO_ARCHIVE_FOLDER,
                digest, ArchiveStatus.PREPARED);

        Path archiveForUndo = library.resolve("undo.msch.archived");
        Path restoredUndo = library.resolve("undo.msch");
        Files.write(restoredUndo, bytes);
        ArchiveRecord undoAfterMove = record(restoredUndo, archiveForUndo, null,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION, digest, ArchiveStatus.UNDO_PREPARED);
        Path archiveForRetry = library.resolve("retry.msch.archived");
        Path restoreForRetry = library.resolve("retry.msch");
        Files.write(archiveForRetry, bytes);
        ArchiveRecord undoBeforeMove = record(restoreForRetry, archiveForRetry, null,
                ArchiveMode.APPEND_ARCHIVED_EXTENSION, digest, ArchiveStatus.UNDO_PREPARED);

        Path history = Files.createDirectory(temporaryDirectory.resolve("history"));
        writeRecord(history, prepared);
        writeRecord(history, moved);
        writeRecord(history, undoAfterMove);
        writeRecord(history, undoBeforeMove);

        var statuses = new java.util.HashMap<String, ArchiveStatus>();
        for (ArchiveRecord result : new ArchiveService(history).reconcile()) {
            statuses.put(result.operationId(), result.status());
        }

        assertEquals(ArchiveStatus.FAILED, statuses.get(prepared.operationId()));
        assertEquals(ArchiveStatus.APPLIED, statuses.get(moved.operationId()));
        assertEquals(ArchiveStatus.UNDONE, statuses.get(undoAfterMove.operationId()));
        assertEquals(ArchiveStatus.APPLIED, statuses.get(undoBeforeMove.operationId()));
        assertTrue(Files.exists(preparedSource));
        assertTrue(Files.exists(movedTarget));
        assertTrue(Files.exists(restoredUndo));
        assertTrue(Files.exists(archiveForRetry));
    }

    @Test
    void ambiguousRecoveryPreservesBothFilesAndRequestsReview() throws Exception {
        Path library = Files.createDirectory(temporaryDirectory.resolve("library"));
        byte[] bytes = "content".getBytes(StandardCharsets.UTF_8);
        Path source = library.resolve("plan.msch");
        Path archived = library.resolve("plan.msch.archived");
        Files.write(source, bytes);
        Files.write(archived, bytes);
        ArchiveRecord undo = record(source, archived, null, ArchiveMode.APPEND_ARCHIVED_EXTENSION,
                sha256(bytes), ArchiveStatus.UNDO_PREPARED);
        Path history = Files.createDirectory(temporaryDirectory.resolve("history"));
        writeRecord(history, undo);

        ArchiveRecord recovered = new ArchiveService(history).reconcile().getFirst();

        assertEquals(ArchiveStatus.NEEDS_REVIEW, recovered.status());
        assertTrue(Files.exists(source));
        assertTrue(Files.exists(archived));
    }

    private static ArchiveRecord record(Path original, Path archived, String restore, ArchiveMode mode,
                                        String digest, ArchiveStatus status) {
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        return new ArchiveRecord(1, id, null, original.toAbsolutePath().toString(), archived.toAbsolutePath().toString(),
                restore, mode, digest, status, null, now, now);
    }

    private static ArchiveRecord recordAt(Path original, Path archived, ArchiveMode mode, String digest,
                                          String createdAt, String updatedAt) {
        return new ArchiveRecord(1, UUID.randomUUID().toString(), null, original.toAbsolutePath().toString(),
                archived.toAbsolutePath().toString(), null, mode, digest, ArchiveStatus.APPLIED, null,
                createdAt, updatedAt);
    }

    private static void writeRecord(Path history, ArchiveRecord record) throws IOException {
        Path file = history.resolve(record.operationId() + ".json");
        Files.writeString(file, new GsonBuilder().serializeNulls().create().toJson(record), StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
