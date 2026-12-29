package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import io.github.schematiclibrary.schematic.LibraryFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Moves library schematics without replacing files and keeps one JSON history file per operation. */
public final class ArchiveService {
    private static final int SCHEMA_VERSION = 1;
    private static final int BUFFER_SIZE = 64 * 1024;

    private final Path historyDirectory;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private final MoveOperation moveOperation;

    public ArchiveService(Path historyDirectory) {
        this(historyDirectory, Files::move);
    }

    ArchiveService(Path historyDirectory, MoveOperation moveOperation) {
        if (historyDirectory == null) throw new IllegalArgumentException("archive history directory is required");
        if (moveOperation == null) throw new IllegalArgumentException("move operation is required");
        this.historyDirectory = historyDirectory.toAbsolutePath().normalize();
        this.moveOperation = moveOperation;
    }

    /**
     * Archive one file after verifying it still has the digest shown during review.
     * A move failure is reconciled against the source and destination and returned as a durable
     * FAILED or NEEDS_REVIEW record when that state can be written.
     */
    public synchronized ArchiveRecord archive(Path source, String expectedSha256,
                                              Path libraryDirectory, ArchiveMode mode) throws IOException {
        return archive(source, expectedSha256, libraryDirectory, mode, null);
    }

    /** Same as {@link #archive(Path, String, Path, ArchiveMode)}, with an optional batch label. */
    public synchronized ArchiveRecord archive(Path source, String expectedSha256,
                                              Path libraryDirectory, ArchiveMode mode,
                                              String batchId) throws IOException {
        return archive(source, expectedSha256, libraryDirectory, mode, batchId, null);
    }

    synchronized ArchiveRecord archive(Path source, String expectedSha256, Path libraryDirectory,
                                       ArchiveMode mode, String batchId, String schematicName) throws IOException {
        Path sourcePath = requiredPath(source, "source");
        Path libraryPath = requiredPath(libraryDirectory, "library directory");
        if (mode == null) throw new IllegalArgumentException("archive mode is required");
        String expectedDigest = normalizeDigest(expectedSha256);
        if (!Files.isDirectory(libraryPath)) throw new NoSuchFileException("Library directory does not exist: " + libraryPath);
        if (!LibraryFiles.contains(libraryPath, sourcePath)) {
            throw new IllegalArgumentException("source must be a supported schematic inside the selected library directory");
        }
        verifySource(sourcePath, expectedDigest);

        if (mode == ArchiveMode.MOVE_TO_ARCHIVE_FOLDER) {
            Path targetDirectory = archiveFolder(sourcePath, libraryPath);
            StoredPaths.requireUnlinked(targetDirectory);
            Files.createDirectories(targetDirectory);
            if (!Files.isDirectory(targetDirectory)) {
                throw new IOException("Archive destination is not a directory: " + targetDirectory);
            }
        }

        Target next = () -> firstAvailableTarget(sourcePath, libraryPath, mode);
        return move(sourcePath, expectedDigest, batchId, schematicName, ArchiveRecord.Move.valueOf(mode.name()), next.get(), next);
    }

    /** A rename must use the exact name shown during preview, even if another name has since become free. */
    synchronized ArchiveRecord rename(Path source, String expectedDigest, String batchId, Path target) throws IOException {
        StoredPaths.requireUnlinked(source);
        return move(source, expectedDigest, batchId, null, ArchiveRecord.Move.RENAME, target, null);
    }

    @FunctionalInterface
    private interface Target { Path get() throws IOException; }

    private ArchiveRecord move(Path sourcePath, String expectedDigest, String batchId, String schematicName,
                               ArchiveRecord.Move mode, Path target, Target retry) throws IOException {
        String now = now();
        ArchiveRecord record = new ArchiveRecord(SCHEMA_VERSION, UUID.randomUUID().toString(), batchId,
                sourcePath.toString(), target.toString(), null, mode, expectedDigest,
                ArchiveStatus.PREPARED, null, now, now, schematicName);

        // This write must finish before the file move begins.
        writeRecord(record, false);

        while (true) {
            try {
                if (!matches(sourcePath, expectedDigest)) {
                    // No move has run. A failed rename must not block undo of the completed subset.
                    var status = mode == ArchiveRecord.Move.RENAME ? ArchiveStatus.FAILED : ArchiveStatus.NEEDS_REVIEW;
                    record = record.withState(status, null, "Source content changed after the operation was prepared.", now());
                    writeRecord(record, true);
                    return record;
                }
                moveOperation.move(sourcePath, StoredPaths.resolve(record.archivedPath()));
                return finishArchiveMove(record);
            } catch (FileAlreadyExistsException collision) {
                // The no-replace move is the final authority. If another process took the name
                // after it was selected, persist a new candidate and retry without overwriting it.
                if (retry == null) {
                    writeRecord(record.withState(ArchiveStatus.FAILED, null, collision.toString(), now()), true);
                    throw collision;
                }
                record = record.withArchivedPath(retry.get().toString(), now());
                writeRecord(record, true);
            } catch (IOException failure) {
                return recoverArchiveFailure(record, failure);
            }
        }
    }

    /** Undo an applied operation, restoring to its original path unless it is already occupied. */
    public synchronized ArchiveRecord undo(String operationId) throws IOException {
        return undo(operationId, null);
    }

    /**
     * Undo an applied operation. An optional restore path is a full destination file path and is
     * useful when the original path has since been reused.
     */
    public synchronized ArchiveRecord undo(String operationId, Path selectedRestorePath) throws IOException {
        ArchiveRecord record = readRecord(operationId);
        if (record.status() == ArchiveStatus.UNDO_PREPARED) {
            record = settleUndo(record, "Recovered an interrupted undo before retrying it.");
            writeRecord(record, true);
        } else if (record.status() == ArchiveStatus.PREPARED) {
            record = settleArchive(record, "Recovered an interrupted archive before undoing it.");
            writeRecord(record, true);
        }
        if (record.status() == ArchiveStatus.UNDONE) return record;
        if (record.status() != ArchiveStatus.APPLIED) {
            throw new IOException("Operation cannot be undone while its status is " + record.status());
        }

        Path archivedPath = StoredPaths.resolve(record.archivedPath());
        if (!hasUndoContent(record)) {
            record = record.withState(ArchiveStatus.NEEDS_REVIEW, record.restorePath(),
                    "Archived file is missing or its content no longer matches the operation.", now());
            writeRecord(record, true);
            return record;
        }

        Path restorePath;
        if (selectedRestorePath != null) {
            restorePath = selectedRestorePath.toAbsolutePath().normalize();
        } else if (record.restorePath() != null) {
            restorePath = StoredPaths.resolve(record.restorePath());
        } else {
            restorePath = StoredPaths.resolve(record.originalPath());
        }
        if (exists(restorePath)) {
            record = record.withState(ArchiveStatus.APPLIED, record.restorePath(),
                    "Restore path is already occupied; choose another location to preserve both files.", now());
            writeRecord(record, true);
            return record;
        }
        // The user may have removed the folder the archive emptied; restore recreates it.
        Path restoreFolder = restorePath.getParent();
        if (restoreFolder != null) {
            String folderProblem = null;
            try {
                StoredPaths.requireUnlinked(restoreFolder);
                Files.createDirectories(restoreFolder);
                if (!Files.isDirectory(restoreFolder)) folderProblem = "Restore folder is not a directory: " + restoreFolder;
            } catch (FileAlreadyExistsException blocked) {
                folderProblem = "Cannot recreate the restore folder because a file occupies its path: " + restoreFolder;
            } catch (IOException failure) {
                folderProblem = "Cannot recreate the restore folder " + restoreFolder + ": " + failure.getMessage();
            }
            if (folderProblem != null) {
                record = record.withState(ArchiveStatus.APPLIED, record.restorePath(), folderProblem, now());
                writeRecord(record, true);
                return record;
            }
        }

        String restorePathText = restorePath.equals(StoredPaths.resolve(record.originalPath()))
                ? null : restorePath.toString();
        record = record.withState(ArchiveStatus.UNDO_PREPARED, restorePathText, null, now());
        writeRecord(record, true);
        try {
            moveOperation.move(archivedPath, restorePath);
            if (matches(restorePath, record.contentDigest())) {
                record = record.withState(ArchiveStatus.UNDONE, restorePathText, null, now());
            } else {
                record = record.withState(ArchiveStatus.NEEDS_REVIEW, restorePathText,
                        "Restored file content does not match the operation digest.", now());
            }
            writeRecord(record, true);
            return record;
        } catch (IOException failure) {
            return recoverUndoFailure(record, failure);
        }
    }

    /** Reconcile unfinished records with the files currently on disk. */
    public synchronized List<ArchiveRecord> reconcile() throws IOException {
        List<ArchiveRecord> records = readAllRecords();
        List<ArchiveRecord> reconciled = new ArrayList<>(records.size());
        for (ArchiveRecord record : records) {
            ArchiveRecord next = switch (record.status()) {
                case PREPARED -> settleArchive(record, "Recovered an interrupted archive operation.");
                case UNDO_PREPARED -> settleUndo(record, "Recovered an interrupted undo operation.");
                default -> record;
            };
            if (next != record) writeRecord(next, true);
            reconciled.add(next);
        }
        return newestFirst(reconciled);
    }

    /** Read persisted operation history without changing it. */
    public synchronized List<ArchiveRecord> history() throws IOException {
        return newestFirst(readAllRecords());
    }

    /** Delete archive undo metadata only. Archived schematic files and unrelated logs remain intact. */
    public synchronized int clearHistory() throws IOException {
        StoredPaths.requireUnlinked(historyDirectory);
        if (!Files.exists(historyDirectory)) return 0;
        if (!Files.isDirectory(historyDirectory)) throw new IOException("Archive history path is not a directory: " + historyDirectory);
        int removed = 0;
        try (DirectoryStream<Path> records = StoredPaths.historyFiles(historyDirectory, false)) {
            for (Path record : records) { Files.delete(record); removed++; }
        }
        return removed;
    }

    /** Return the most recently archived operation that is still available to undo. */
    public synchronized ArchiveRecord latestApplied() throws IOException {
        return readAllRecords().stream()
                .filter(record -> record.status() == ArchiveStatus.APPLIED)
                .max(Comparator.comparing((ArchiveRecord record) -> Instant.parse(record.createdAt()))
                        .thenComparing(ArchiveRecord::operationId))
                .orElse(null);
    }

    private ArchiveRecord finishArchiveMove(ArchiveRecord record) throws IOException {
        ArchiveRecord finished;
        if (matches(StoredPaths.resolve(record.archivedPath()), record.contentDigest())) {
            finished = record.withState(ArchiveStatus.APPLIED, null, null, now());
        } else {
            finished = record.withState(ArchiveStatus.NEEDS_REVIEW, null,
                    "Archived file content does not match the operation digest.", now());
        }
        try {
            writeRecord(finished, true);
            return finished;
        } catch (IOException writeFailure) {
            // The disk state is still authoritative if the final state update could not be saved.
            return recoverArchiveFailure(record, writeFailure);
        }
    }

    private ArchiveRecord recoverArchiveFailure(ArchiveRecord record, IOException failure) throws IOException {
        ArchiveRecord recovered = settleArchive(record, failure.toString());
        try {
            writeRecord(recovered, true);
            return recovered;
        } catch (IOException recordFailure) {
            failure.addSuppressed(recordFailure);
            throw failure;
        }
    }

    private ArchiveRecord recoverUndoFailure(ArchiveRecord record, IOException failure) throws IOException {
        ArchiveRecord recovered = settleUndo(record, failure.toString());
        try {
            writeRecord(recovered, true);
            return recovered;
        } catch (IOException recordFailure) {
            failure.addSuppressed(recordFailure);
            throw failure;
        }
    }

    private ArchiveRecord settleArchive(ArchiveRecord record, String explanation) {
        Path source = StoredPaths.resolve(record.originalPath());
        Path target = StoredPaths.resolve(record.archivedPath());
        try {
            boolean sourceExists = exists(source);
            boolean targetExists = exists(target);
            boolean sourceMatches = matches(source, record.contentDigest());
            boolean targetMatches = matches(target, record.contentDigest());
            if (sourceMatches && !targetExists) {
                return record.withState(ArchiveStatus.FAILED, null,
                        "Archive move was not applied. " + explanation, now());
            }
            if (!sourceExists && targetMatches) {
                return record.withState(ArchiveStatus.APPLIED, null, null, now());
            }
        } catch (IOException ignored) {
            // A failed identity read is itself ambiguous; preserve files and require review.
        }
        return record.withState(ArchiveStatus.NEEDS_REVIEW, null,
                "Source and archive files do not match a safe recovery state. " + explanation, now());
    }

    private ArchiveRecord settleUndo(ArchiveRecord record, String explanation) {
        Path archived = StoredPaths.resolve(record.archivedPath());
        Path restore = effectiveRestorePath(record);
        try {
            boolean archivedExists = exists(archived);
            boolean restoreExists = exists(restore);
            boolean archivedMatches = matches(archived, record.contentDigest());
            boolean restoreMatches = matches(restore, record.contentDigest());
            if (archivedMatches && !restoreExists) {
                return record.withState(ArchiveStatus.APPLIED, record.restorePath(),
                        "Undo was not applied; it can be retried. " + explanation, now());
            }
            if (!archivedExists && restoreMatches) {
                return record.withState(ArchiveStatus.UNDONE, record.restorePath(), null, now());
            }
        } catch (IOException ignored) {
            // A failed identity read is itself ambiguous; preserve files and require review.
        }
        return record.withState(ArchiveStatus.NEEDS_REVIEW, record.restorePath(),
                "Archive and restore files do not match a safe recovery state. " + explanation, now());
    }

    /** A resumed batch may already have moved this file back to its restore path. */
    static boolean hasUndoContent(ArchiveRecord record) throws IOException {
        Path path = switch (record.status()) {
            case APPLIED -> StoredPaths.resolve(record.archivedPath());
            case UNDONE -> effectiveRestorePath(record);
            default -> null;
        };
        return path != null && StoredPaths.unlinked(path) && matches(path, record.contentDigest());
    }

    static Path effectiveRestorePath(ArchiveRecord record) {
        return record.restorePath() == null ? StoredPaths.resolve(record.originalPath()) : StoredPaths.resolve(record.restorePath());
    }

    /** A missing folder can only be recreated under a writable, unredirected directory. */
    static boolean restoreFolderBlocked(Path folder) throws IOException {
        while (folder != null && !exists(folder)) folder = folder.getParent();
        return folder == null || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
            || !Files.isWritable(folder) || !StoredPaths.unlinked(folder);
    }

    static Path archiveFolder(Path source, Path library) throws IOException {
        if (library.getParent() == null) throw new IOException("A filesystem root cannot have a sibling archive directory.");
        return library.getParent().resolve("_archive").resolve(library.relativize(source)).getParent();
    }

    private Path firstAvailableTarget(Path source, Path library, ArchiveMode mode) throws IOException {
        for (int suffix = 1; ; suffix++) {
            Path candidate = targetFor(source, library, mode, suffix);
            if (!exists(candidate)) return candidate;
        }
    }

    private Path targetFor(Path source, Path library, ArchiveMode mode, int suffix) throws IOException {
        String filename = source.getFileName().toString();
        String numberedName;
        if (mode == ArchiveMode.MOVE_TO_ARCHIVE_FOLDER) {
            numberedName = addNumberBeforeExtension(filename, suffix);
            return archiveFolder(source, library).resolve(numberedName);
        }

        numberedName = addNumberBeforeExtension(filename, suffix) + ".archived";
        return source.resolveSibling(numberedName);
    }

    static String addNumberBeforeExtension(String filename, int suffix) {
        int dot = filename.lastIndexOf('.');
        if (dot <= 0) return filename + numberSuffix(suffix);
        return filename.substring(0, dot) + numberSuffix(suffix) + filename.substring(dot);
    }

    private static String numberSuffix(int suffix) {
        return suffix == 1 ? "" : " (" + suffix + ")";
    }

    private ArchiveRecord readRecord(String operationId) throws IOException {
        if (operationId == null || !operationId.matches("[0-9a-fA-F-]{36}")) {
            throw new IllegalArgumentException("invalid operation id");
        }
        Path recordPath = historyDirectory.resolve(operationId + ".json").normalize();
        if (!recordPath.getParent().equals(historyDirectory)) throw new IllegalArgumentException("invalid operation id");
        if (!Files.isRegularFile(recordPath)) throw new NoSuchFileException("Archive history not found: " + operationId);
        return parseRecord(recordPath);
    }

    private List<ArchiveRecord> readAllRecords() throws IOException {
        if (!Files.exists(historyDirectory)) return new ArrayList<>();
        if (!Files.isDirectory(historyDirectory)) throw new IOException("Archive history path is not a directory: " + historyDirectory);
        List<ArchiveRecord> records = new ArrayList<>();
        try (DirectoryStream<Path> files = StoredPaths.historyFiles(historyDirectory, false)) {
            for (Path file : files) records.add(parseRecord(file));
        }
        return records;
    }

    private ArchiveRecord parseRecord(Path path) throws IOException {
        try {
            ArchiveRecord record = gson.fromJson(Files.readString(path, StandardCharsets.UTF_8), ArchiveRecord.class);
            String filename = path.getFileName().toString();
            if (record == null || !filename.equals(record.operationId() + ".json")
                    || record.schemaVersion() != SCHEMA_VERSION || record.mode() == null || record.status() == null
                    || record.originalPath() == null || record.archivedPath() == null
                    || record.contentDigest() == null || record.createdAt() == null || record.updatedAt() == null
                    || !record.contentDigest().matches("(?i)[0-9a-f]{64}")) {
                throw new IOException("Invalid archive history record: " + path);
            }
            return record;
        } catch (JsonParseException | IllegalStateException error) {
            throw new IOException("Cannot read archive history record: " + path, error);
        }
    }

    private void writeRecord(ArchiveRecord record, boolean replace) throws IOException {
        AtomicFiles.write(historyDirectory, record.operationId() + ".json", "." + record.operationId() + "-",
                gson.toJson(record).getBytes(StandardCharsets.UTF_8), replace);
    }

    private static List<ArchiveRecord> newestFirst(List<ArchiveRecord> records) {
        records.sort(Comparator.comparing((ArchiveRecord record) -> Instant.parse(record.updatedAt())).reversed());
        return List.copyOf(records);
    }

    private static Path requiredPath(Path path, String label) {
        if (path == null) throw new IllegalArgumentException(label + " is required");
        return path.toAbsolutePath().normalize();
    }

    private static String normalizeDigest(String digest) {
        if (digest == null || !digest.matches("(?i)[0-9a-f]{64}")) {
            throw new IllegalArgumentException("expected SHA-256 must contain 64 hexadecimal characters");
        }
        return digest.toLowerCase(Locale.ROOT);
    }

    static void verifySource(Path path, String expected) throws IOException {
        StoredPaths.requireUnlinked(path);
        if (!Files.isRegularFile(path)) throw new NoSuchFileException("Schematic file does not exist: " + path);
        String actual = sha256(path);
        if (!expected.equals(actual)) throw new ContentChangedException(path, expected, actual);
    }

    private static String sha256(Path path) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static boolean matches(Path path, String expectedDigest) throws IOException {
        return Files.isRegularFile(path) && expectedDigest.equals(sha256(path));
    }

    private static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static String now() {
        return Instant.now().toString();
    }

    @FunctionalInterface
    interface MoveOperation {
        void move(Path source, Path destination) throws IOException;
    }

    /** Thrown before a move when the reviewed source file has changed. */
    public static final class ContentChangedException extends IOException {
        private final Path sourcePath;
        private final String expectedDigest;
        private final String actualDigest;

        public ContentChangedException(Path sourcePath, String expectedDigest, String actualDigest) {
            super("Source content changed since it was reviewed: " + sourcePath);
            this.sourcePath = sourcePath;
            this.expectedDigest = expectedDigest;
            this.actualDigest = actualDigest;
        }

        public Path sourcePath() { return sourcePath; }
        public String expectedDigest() { return expectedDigest; }
        public String actualDigest() { return actualDigest; }
    }
}
