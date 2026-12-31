package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Durable operation groups for imports, saves and batch moves. ArchiveService owns file moves. */
public final class ImportHistory {
    private static final int SCHEMA = 1;
    private final Path directory;
    private final ArchiveService archive;
    private final OperationLog log;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

    public ImportHistory(Path historyDirectory, ArchiveService archive, OperationLog log) {
        if (historyDirectory == null || archive == null || log == null) throw new IllegalArgumentException("history, archive and log are required");
        directory = historyDirectory.toAbsolutePath().normalize(); this.archive = archive; this.log = log;
    }

    /**
     * Copy the plan's additions into the library and archive its replacements as one undo step.
     * Every destination check runs before anything is written and fails with MergeTargetException.
     * An operation-log failure does not stop the merge; it is returned beside the record.
     */
    public synchronized SaveOutcome commitMerge(MergePlan plan, Path originalDirectory, ArchiveMode mode) throws IOException {
        return commitMerge(plan, originalDirectory, mode, false);
    }

    synchronized SaveOutcome commitMerge(MergePlan plan, Path originalDirectory, ArchiveMode mode,
                                         boolean gameTarget) throws IOException {
        if (mode == null) throw new IllegalArgumentException("archive mode is required");
        List<SchematicInput> additions = plan.additions();
        List<SchematicInput> replacements = plan.replacements();
        MergeTarget target = mergeTarget(plan, additions, replacements, originalDirectory, mode);

        String id = UUID.randomUUID().toString();
        List<ArchiveLink> archived = new ArrayList<>();
        Record record = new Record(SCHEMA, id, "MERGE", now(), ArchiveStatus.PREPARED, List.of(), archived,
            additions.size(), plan.identical().size(), plan.keptNewCount(), plan.keptOldCount(), null);
        write(record, false);
        IOException logFailure = null;
        try {
            for (SchematicInput input : additions) {
                Path source = input.source().orElseThrow();
                String filename = source.getFileName().toString();
                String name = displayName(input, source);
                String ext = SchematicInput.supportedExtension(source);
                if (ext.isEmpty()) throw new IOException("Unsupported incoming schematic: " + filename);
                // Name collisions and undo digests must describe the file actually published.
                if (gameTarget) filename = filename.substring(0, filename.length() - ext.length()) + ".msch";
                SchematicSaver.SaveResult saved = publish(record, gameTarget ? input.rawBytes() : input.sourceBytes(),
                    target.importDirectory(), filename, gameTarget ? ".msch" : ext, name);
                record = read(id).markPublished(saved.path()); write(record, true);
                logFailure = tryLog(logFailure, "logImport", name, saved.savedFileName());
            }
            for (SchematicInput input : replacements) {
                archived.add(archiveOne(id, input, target.library(), mode, "Could not archive replaced schematic: "));
                logFailure = tryLog(logFailure, "logArchive", archived.get(archived.size() - 1).schematicName(),
                    input.source().orElseThrow().getFileName().toString());
            }
            record = record.withArchives(archived).withStatus(record.files().isEmpty() && archived.isEmpty()
                ? ArchiveStatus.UNDONE : ArchiveStatus.APPLIED, null);
            write(record, true);
        } catch (IOException | RuntimeException failure) {
            var result = recordFailure(id, "merge", failure);
            if (result != null && result.status() == ArchiveStatus.APPLIED)
                throw new PartialWrite(failure, result, replacements.size());
            throw failure;
        }
        logFailure = tryLog(logFailure, "logMerge", Integer.toString(record.files().size()),
            Integer.toString(plan.identical().size()), Integer.toString(plan.keptNewCount()),
            Integer.toString(plan.keptOldCount()));
        return new SaveOutcome(record, logFailure);
    }

    private record MergeTarget(Path library, Path importDirectory) { }

    /** Check every merge source and destination before anything is written. */
    private static MergeTarget mergeTarget(MergePlan plan, List<SchematicInput> additions,
                                           List<SchematicInput> replacements, Path originalDirectory,
                                           ArchiveMode mode) throws IOException {
        try {
            Path library = requiredLibrary(originalDirectory);
            Path externalLibrary = requiredLibrary(plan.directory());
            for (SchematicInput input : additions) {
                Path source = input.source().orElseThrow(
                    () -> new MergeTargetException("Every imported schematic must have an external source path."));
                if (!LibraryFiles.contains(externalLibrary, source))
                    throw new MergeTargetException("An imported schematic is outside the selected external library: " + source);
                StoredPaths.requireUnlinked(source);
            }
            for (SchematicInput old : replacements) {
                Path source = old.source().orElseThrow(() -> new IllegalArgumentException("Replacement has no original source path"));
                if (!LibraryFiles.contains(library, source))
                    throw new MergeTargetException("A replaced schematic is outside the selected original library: " + source);
                StoredPaths.requireUnlinked(source);
                if (mode == ArchiveMode.MOVE_TO_ARCHIVE_FOLDER) {
                    Path folder = ArchiveService.archiveFolder(source, library);
                    StoredPaths.requireUnlinked(folder);
                    if (folder.startsWith(externalLibrary))
                        throw new MergeTargetException("Archiving an original would write into the incoming library: " + folder);
                }
            }

            Path sourceFolderName = externalLibrary.getFileName();
            if (sourceFolderName == null) throw new MergeTargetException("The selected external library must have a folder name.");
            Path importDirectory = library.resolve(sourceFolderName).normalize();
            if (!additions.isEmpty()) {
                Path libraryReal = library.toRealPath();
                Path expectedImportReal = libraryReal.resolve(sourceFolderName).normalize();
                Path importReal = Files.exists(importDirectory, LinkOption.NOFOLLOW_LINKS)
                    ? importDirectory.toRealPath() : expectedImportReal;
                if (!importReal.equals(expectedImportReal))
                    throw new MergeTargetException("The import destination cannot be a symbolic link or directory junction: " + importDirectory);
                Path externalReal = externalLibrary.toRealPath();
                if (importReal.startsWith(externalReal) || externalReal.startsWith(importReal))
                    throw new MergeTargetException("The import destination overlaps the selected external library: " + importDirectory);
                try {
                    Files.createDirectories(importDirectory);
                } catch (FileAlreadyExistsException blocked) {
                    throw new MergeTargetException("Cannot create the incoming-library folder because a file already exists there: "
                        + importDirectory, blocked);
                }
                if (!Files.isDirectory(importDirectory))
                    throw new MergeTargetException("The import destination is not a directory: " + importDirectory);
                if (!Files.isWritable(importDirectory))
                    throw new MergeTargetException("The import destination is read-only: " + importDirectory);
            }
            return new MergeTarget(library, importDirectory);
        } catch (MergeTargetException failure) {
            throw failure;
        } catch (IOException failure) {
            throw new MergeTargetException(safeMessage(failure), failure);
        }
    }

    /**
     * Archive several library schematics as one durable, restart-safe undo operation. An
     * operation-log failure does not stop the batch; it is returned beside the record.
     */
    public synchronized SaveOutcome archiveBatch(List<SchematicInput> inputs, Path libraryDirectory, ArchiveMode mode) throws IOException {
        Path library = requiredLibrary(libraryDirectory);
        if (mode == null) throw new IllegalArgumentException("archive mode is required");
        if (inputs == null || inputs.isEmpty()) throw new IllegalArgumentException("at least one schematic is required");
        List<SchematicInput> batch = List.copyOf(inputs);
        for (SchematicInput input : batch) {
            Path source = input.source().orElseThrow(() -> new IllegalArgumentException("Archived schematic has no original source path"));
            if (!LibraryFiles.contains(library, source))
                throw new IOException("An archived schematic is outside the selected library: " + source);
        }

        return moveBatch(batch, "ARCHIVE_BATCH", (id, input) ->
            archiveOne(id, input, library, mode, "Could not archive schematic: "));
    }

    synchronized SaveOutcome renameBatch(Map<SchematicInput, Path> names) throws IOException {
        return moveBatch(names.keySet(), "RENAME", (id, input) -> {
            Path source = input.source().orElseThrow();
            var moved = archive.rename(source, MergePlan.digest(input.sourceBytes()), id, names.get(input));
            return movedLink(input, moved, "Could not rename schematic: ");
        });
    }

    @FunctionalInterface
    private interface BatchMove {
        ArchiveLink move(String id, SchematicInput input) throws IOException;
    }

    private SaveOutcome moveBatch(Collection<SchematicInput> batch, String kind, BatchMove move) throws IOException {
        boolean rename = kind.equals("RENAME");
        String id = UUID.randomUUID().toString();
        List<ArchiveLink> archived = new ArrayList<>();
        Record record = new Record(SCHEMA, id, kind, now(), ArchiveStatus.PREPARED,
            List.of(), List.of(), 0, 0, 0, 0, null);
        write(record, false);
        IOException logFailure = null;
        try {
            for (SchematicInput input : batch) {
                archived.add(move.move(id, input));
                logFailure = tryLog(logFailure, rename ? "logRename" : "logArchive", archived.get(archived.size() - 1).schematicName(),
                    input.source().orElseThrow().getFileName().toString());
            }
            record = record.withArchives(archived).withStatus(ArchiveStatus.APPLIED, null);
            write(record, true);
        } catch (IOException | RuntimeException failure) {
            var result = recordFailure(id, rename ? "rename" : "archive batch", failure);
            if (result != null && result.status() == ArchiveStatus.APPLIED)
                throw new PartialWrite(failure, result, batch.size());
            throw failure;
        }
        logFailure = tryLog(logFailure, rename ? "logRenameBatch" : "logArchiveBatch", Integer.toString(record.archives().size()));
        return new SaveOutcome(record, logFailure);
    }

    /**
     * Each child journals its batch ID before the move. Write the parent's list once at completion.
     * After interruption recoverArchiveLinks reconstructs the completed portion from those children.
     */
    private ArchiveLink archiveOne(String id, SchematicInput input, Path library, ArchiveMode mode,
                                   String failurePrefix) throws IOException {
        Path source = input.source().orElseThrow();
        ArchiveRecord moved = archive.archive(source, MergePlan.digest(input.sourceBytes()), library, mode, id);
        return movedLink(input, moved, failurePrefix);
    }

    private static ArchiveLink movedLink(SchematicInput input, ArchiveRecord moved, String failurePrefix) throws IOException {
        Path source = input.source().orElseThrow();
        if (moved.status() != ArchiveStatus.APPLIED)
            throw new IOException(moved.error() == null ? failurePrefix + source : moved.error());
        return new ArchiveLink(moved.operationId(), displayName(input, source));
    }

    public synchronized SaveOutcome saveClipboard(SchematicInput input, Path libraryDirectory, String suggestedName) throws IOException {
        Path library = requiredLibrary(libraryDirectory);
        boolean text = input.source().map(SchematicInput::supportedExtension).filter(".txt"::equals).isPresent();
        byte[] bytes = text ? input.sourceBytes() : input.rawBytes();
        String name = input.schematic().orElseThrow().tags.getOrDefault("name", suggestedName);
        return publishOne(bytes, library, suggestedName, text ? ".txt" : ".msch", name, "SAVE");
    }

    synchronized SaveOutcome saveCopy(SchematicInput input, Path libraryDirectory, String suggestedName) throws IOException {
        String name = input.schematic().orElseThrow(() -> new IOException("Unreadable schematic"))
            .tags.getOrDefault("name", suggestedName == null ? "" : suggestedName);
        return publishOne(input.rawBytes(), requiredLibrary(libraryDirectory), suggestedName, ".msch", name, "SAVE");
    }

    private SaveOutcome publishOne(byte[] bytes, Path library, String filename, String ext, String name, String kind) throws IOException {
        String id = UUID.randomUUID().toString();
        Record record = new Record(SCHEMA, id, kind, now(), ArchiveStatus.PREPARED, List.of(), List.of(), 1, 0, 0, 0, null);
        write(record, false);
        SchematicSaver.SaveResult saved;
        try {
            saved = publish(record, bytes, library, filename, ext, name);
            record = read(id).markPublished(saved.path()).withStatus(ArchiveStatus.APPLIED, null); write(record, true);
        } catch (IOException | RuntimeException failure) {
            recordFailure(id, "save", failure);
            throw failure;
        }
        return new SaveOutcome(record, tryLog(null, "logSave", name, saved.savedFileName()));
    }

    /**
     * Save bytes under a fresh name, recording each destination as unpublished before the move so a
     * crash can be recovered, and dropping a destination that another process took meanwhile.
     */
    private SchematicSaver.SaveResult publish(Record record, byte[] bytes, Path directory, String filename,
                                              String ext, String name) throws IOException {
        String digest = MergePlan.digest(bytes);
        String id = record.operationId();
        return SchematicSaver.saveBytes(bytes, directory, filename, ext, new SchematicSaver.TargetPublisher() {
            @Override public void beforePublish(Path target) throws IOException {
                write(read(id).withFile(new AddedFile(target.toString(), name, digest, false, false)), true);
            }
            @Override public void collision(Path target) throws IOException {
                write(read(id).withoutUnpublished(target), true);
            }
        });
    }

    /**
     * Settle an operation after a failure. Secondary failures while settling or logging are attached
     * to the original failure, which the caller rethrows.
     */
    private Record recordFailure(String id, String operation, Exception failure) {
        Record result = null;
        try {
            archive.reconcile();
        } catch (IOException | RuntimeException secondary) { failure.addSuppressed(secondary); }
        try {
            result = settlePrepared(read(id), safeMessage(failure));
        } catch (IOException | RuntimeException secondary) { failure.addSuppressed(secondary); }
        try {
            log.append("logFailure", operation, safeMessage(failure));
        } catch (IOException | RuntimeException secondary) { failure.addSuppressed(secondary); }
        return result;
    }

    /** Report the settled journal, including files that reached disk before a later error. */
    public static final class PartialWrite extends IOException {
        public final List<String> added, archived;
        public final int plannedAdditions, plannedArchives;

        private PartialWrite(Exception failure, Record result, int plannedArchives) {
            super(safeMessage(failure), failure);
            added = result.files().stream().filter(AddedFile::published).map(AddedFile::path).collect(immutableList());
            archived = result.archives().stream().map(ArchiveLink::schematicName).collect(immutableList());
            plannedAdditions = result.addCount();
            this.plannedArchives = plannedArchives;
        }
    }

    /**
     * Settle a PREPARED operation from the files on disk after the archive records were reconciled:
     * completed copies and moved replacements stay one undo step (APPLIED), otherwise it FAILED.
     */
    private Record settlePrepared(Record record, String reason) throws IOException {
        Record next = record;
        for (AddedFile file : record.files()) if (!file.published() && matches(StoredPaths.resolve(file.path()), file.digest()))
            next = next.markPublished(StoredPaths.resolve(file.path()));
        next = recoverArchiveLinks(next, archive.history());
        next = next.withStatus(next.files().stream().anyMatch(AddedFile::published) || !next.archives().isEmpty()
            ? ArchiveStatus.APPLIED : ArchiveStatus.FAILED, reason);
        write(next, true);
        return next;
    }

    /** Append to the human-readable log without letting its failure stop a file operation. */
    private IOException tryLog(IOException earlier, String key, String... arguments) {
        try { log.append(key, arguments); return earlier; }
        catch (IOException failure) { return earlier == null ? failure : earlier; }
    }

    public synchronized Record undo(String operationId) throws IOException {
        return undo(operationId, Map.of());
    }

    synchronized Record undo(String operationId, Map<Path, Path> destinations) throws IOException {
        archive.reconcile();
        Record record = read(operationId);
        if (record.status() != ArchiveStatus.APPLIED && record.status() != ArchiveStatus.UNDO_PREPARED)
            throw new IOException("Import operation cannot be undone: " + record.status());
        return continueUndo(record, destinations);
    }

    private Record continueUndo(Record record, Map<Path, Path> destinations) throws IOException {
        IOException logFailure = null;
        String operationId = record.operationId();
        Map<String, ArchiveRecord> children = new LinkedHashMap<>();
        for (ArchiveRecord child : archive.history())
            if (operationId.equals(child.batchId())) children.put(child.operationId(), child);
        record = recoverArchiveLinks(record, children.values());

        // Preflight both halves, including after a restart. The imported file may be the only
        // remaining copy if the archive or its journal disappeared while the game was closed.
        Set<Path> targets = new HashSet<>();
        List<ArchiveLink> planned = new ArrayList<>();
        for (ArchiveLink link : record.archives()) {
            ArchiveRecord child = children.get(link.operationId());
            if (child == null) return review(record, "Merge archive history is missing: " + link.operationId());
            if (!ArchiveService.hasUndoContent(child))
                return review(record, child.status() == ArchiveStatus.NEEDS_REVIEW && child.error() != null
                    ? child.error() : "A replaced schematic is missing or changed: " + child.originalPath());
            if (child.status() == ArchiveStatus.APPLIED) {
                Path original = StoredPaths.resolve(child.originalPath());
                if (record.status() == ArchiveStatus.APPLIED) {
                    Path alternate = destinations.get(original);
                    link = new ArchiveLink(link.operationId(), link.schematicName(),
                        alternate == null ? null : alternate.toAbsolutePath().normalize().toString());
                }
                Path target = link.destination(child);
                if (!targets.add(target) || Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                    || ArchiveService.restoreFolderBlocked(target.getParent()))
                    return blocked(record, "Restore path is unavailable: " + target);
            }
            planned.add(link);
        }
        for (Path target : targets)
            for (Path dir = target.getParent(); dir != null; dir = dir.getParent())
                if (targets.contains(dir)) return blocked(record, "Restore folder is also a file destination: " + dir);

        for (AddedFile file : record.files()) {
            Path path = StoredPaths.resolve(file.path());
            if (!file.published() || file.undone() || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!matches(path, file.digest()))
                return review(record, "Imported file changed since it was added; preserved it: " + path);
        }
        if (record.status() == ArchiveStatus.APPLIED) {
            // Persist all chosen names together before deleting additions or moving any archive.
            record = record.withArchives(planned).withStatus(ArchiveStatus.UNDO_PREPARED, null);
            write(record, true);
        }
        for (int i = record.files().size() - 1; i >= 0; i--) {
            AddedFile file = record.files().get(i);
            if (!file.published() || file.undone()) continue;
            Path path = StoredPaths.resolve(file.path());
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                if (!matches(path, file.digest())) return review(record, "Imported file changed during undo; preserved it: " + path);
                Files.delete(path);
            }
            record = record.markUndone(path); write(record, true);
            logFailure = tryLog(logFailure, "logUndoImport", file.schematicName(), path.getFileName().toString());
        }
        for (int i = record.archives().size() - 1; i >= 0; i--) {
            ArchiveLink link = record.archives().get(i);
            ArchiveRecord old = children.get(link.operationId());
            if (old.status() == ArchiveStatus.APPLIED) {
                Path destination = link.destination(old);
                ArchiveRecord restored = archive.undo(old.operationId(), destination);
                if (restored.status() == ArchiveStatus.APPLIED)
                    return blocked(record, "Could not restore " + destination + ". "
                        + (restored.error() == null ? "" : restored.error()));
                if (restored.status() != ArchiveStatus.UNDONE)
                    return review(record, restored.error() == null ? "Could not restore replaced schematic: " + old.originalPath() : restored.error());
                logFailure = tryLog(logFailure, record.kind().equals("RENAME") ? "logUndoRename" : "logUndoArchive", link.schematicName(),
                    destination.getFileName().toString());
            }
        }
        record = record.withStatus(ArchiveStatus.UNDONE, null); write(record, true);
        if (record.kind().equals("MERGE"))
            logFailure = tryLog(logFailure, "logUndoMerge",
                Integer.toString((int)record.files().stream().filter(AddedFile::published).count()));
        else if (record.kind().equals("ARCHIVE_BATCH"))
            logFailure = tryLog(logFailure, "logUndoArchiveBatch", Integer.toString(record.archives().size()));
        return logFailure == null ? record : record.withStatus(ArchiveStatus.UNDONE, safeMessage(logFailure));
    }

    private Record blocked(Record record, String reason) throws IOException {
        Record retryable = record.withStatus(ArchiveStatus.APPLIED, reason);
        write(retryable, true);
        return retryable;
    }

    private Record review(Record record, String reason) throws IOException {
        Record needsReview = record.withStatus(ArchiveStatus.NEEDS_REVIEW, reason); write(needsReview, true); return needsReview;
    }

    public synchronized List<Record> history() throws IOException { return newestFirst(readAll()); }
    public synchronized Record latestApplied() throws IOException {
        return readAll().stream().filter(r -> r.status() == ArchiveStatus.APPLIED)
            .max(Comparator.comparing((Record r) -> Instant.parse(r.createdAt())).thenComparing(Record::operationId)).orElse(null);
    }

    /** Reconcile prepared operations and resume a durable undo after application restart. */
    public synchronized List<Record> reconcile() throws IOException {
        archive.reconcile();
        List<Record> output = new ArrayList<>();
        for (Record record : readAll()) {
            Record next = record;
            if (record.status() == ArchiveStatus.PREPARED)
                next = settlePrepared(record, "Recovered an interrupted import; only completed files are included.");
            else if (record.status() == ArchiveStatus.UNDO_PREPARED) next = continueUndo(record, Map.of());
            output.add(next);
        }
        return newestFirst(output);
    }

    /** Link this operation's applied or reviewable child archive records that the record does not name yet. */
    private Record recoverArchiveLinks(Record record, Collection<ArchiveRecord> archives) throws IOException {
        List<ArchiveLink> links = new ArrayList<>(record.archives());
        Set<String> known = links.stream().map(ArchiveLink::operationId).collect(java.util.stream.Collectors.toSet());
        for (ArchiveRecord old : archives) {
            if (!record.operationId().equals(old.batchId())
                    || old.status() != ArchiveStatus.APPLIED && old.status() != ArchiveStatus.NEEDS_REVIEW
                    || !known.add(old.operationId())) continue;
            Path moved = StoredPaths.resolve(old.archivedPath());
            links.add(new ArchiveLink(old.operationId(),
                Files.isRegularFile(moved) ? displayName(SchematicInput.read(moved), moved) : moved.getFileName().toString()));
        }
        if (links.size() == record.archives().size()) return record;
        Record recovered = record.withArchives(links); write(recovered, true); return recovered;
    }

    /**
     * Remove every import and archive undo record, preserving logs and schematics. Records are deleted
     * without being read, so one unreadable record cannot block the reset.
     */
    public synchronized int clearHistory() throws IOException {
        StoredPaths.requireUnlinked(directory);
        int removed = 0;
        if (Files.isDirectory(directory)) {
            try (DirectoryStream<Path> records = StoredPaths.historyFiles(directory, false)) {
                for (Path record : records) { Files.delete(record); removed++; }
            }
        } else if (Files.exists(directory)) throw new IOException("Import history path is not a directory: " + directory);
        removed += archive.clearHistory();
        log.append("logClearUndo");
        return removed;
    }

    private synchronized List<Record> readAll() throws IOException {
        if (!Files.exists(directory)) return new ArrayList<>();
        if (!Files.isDirectory(directory)) throw new IOException("Import history path is not a directory: " + directory);
        List<Record> result = new ArrayList<>();
        try (DirectoryStream<Path> paths = StoredPaths.historyFiles(directory, false)) {
            for (Path path : paths) result.add(parse(path));
        }
        return result;
    }

    private Record read(String id) throws IOException {
        if (id == null || !id.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("invalid operation id");
        Path path = directory.resolve(id + ".json");
        if (!Files.isRegularFile(path)) throw new IOException("Import undo record does not exist: " + id);
        return parse(path);
    }

    private Record parse(Path path) throws IOException {
        try {
            Record record = gson.fromJson(AtomicFiles.readUtf8(path), Record.class);
            if (record == null || record.version() != SCHEMA || record.operationId() == null
                    || !path.getFileName().toString().equals(record.operationId() + ".json")
                    || record.status() == null || record.files() == null || record.archives() == null
                    || record.createdAt() == null || record.kind() == null
                    || !(record.kind().equals("MERGE") || record.kind().equals("SAVE")
                        || record.kind().equals("ARCHIVE_BATCH") || record.kind().equals("RENAME")))
                throw new IOException("Invalid import undo record: " + path);
            Instant.parse(record.createdAt());
            return record;
        } catch (RuntimeException error) {
            // Gson reports malformed JSON, and a record constructor rejecting missing lists, as runtime failures.
            throw new IOException("Cannot read import undo record: " + path, error);
        }
    }

    private void write(Record record, boolean replace) throws IOException {
        AtomicFiles.write(directory, record.operationId() + ".json", "." + record.operationId() + "-",
            gson.toJson(record).getBytes(StandardCharsets.UTF_8), replace);
    }

    private static Path requiredLibrary(Path path) throws IOException {
        if (path == null) throw new IllegalArgumentException("library directory is required");
        Path library = path.toAbsolutePath().normalize();
        if (!Files.isDirectory(library)) throw new IOException("Library directory does not exist: " + library);
        return library;
    }
    private static boolean matches(Path path, String digest) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && StoredPaths.unlinked(path)
            && digest.equals(MergePlan.digest(Files.readAllBytes(path)));
    }
    private static String displayName(SchematicInput input, Path fallback) {
        String file = fallback.getFileName().toString();
        return input.schematic().map(s -> s.tags.getOrDefault("name", file)).orElse(file);
    }
    private static String now() { return Instant.now().toString(); }
    private static String safeMessage(Exception e) { return e.getMessage() == null ? e.toString() : e.getMessage(); }
    private static List<Record> newestFirst(List<Record> records) {
        records.sort(Comparator.comparing((Record r) -> Instant.parse(r.createdAt())
            ).thenComparing(Record::operationId).reversed()); return List.copyOf(records);
    }

    public record AddedFile(String path, String schematicName, String digest, boolean published, boolean undone) { }
    public record ArchiveLink(String operationId, String schematicName, String restorePath) {
        public ArchiveLink(String operationId, String schematicName) { this(operationId, schematicName, null); }
        Path destination(ArchiveRecord child) {
            return StoredPaths.resolve(restorePath == null ? child.originalPath() : restorePath);
        }
    }
    /** A committed operation record, plus the operation-log failure that did not stop it (or null). */
    public record SaveOutcome(Record record, IOException logFailure) { }
    public record Record(int version, String operationId, String kind, String createdAt, ArchiveStatus status,
                         List<AddedFile> files, List<ArchiveLink> archives, int addCount, int identicalCount,
                         int keptNewCount, int keptOldCount, String error) {
        public Record { files = List.copyOf(files); archives = List.copyOf(archives); }
        Record withFile(AddedFile file) { List<AddedFile> next = new ArrayList<>(files); next.add(file); return withFiles(next); }
        Record withFiles(List<AddedFile> next) { return new Record(version, operationId, kind, createdAt, status, next, archives, addCount, identicalCount, keptNewCount, keptOldCount, error); }
        Record withArchives(List<ArchiveLink> next) { return new Record(version, operationId, kind, createdAt, status, files, next, addCount, identicalCount, keptNewCount, keptOldCount, error); }
        Record withStatus(ArchiveStatus next, String detail) { return new Record(version, operationId, kind, createdAt, next, files, archives, addCount, identicalCount, keptNewCount, keptOldCount, detail); }
        Record markPublished(Path path) { List<AddedFile> next = new ArrayList<>(files); for (int i=0;i<next.size();i++) if (StoredPaths.resolve(next.get(i).path()).equals(path)) next.set(i,new AddedFile(next.get(i).path(),next.get(i).schematicName(),next.get(i).digest(),true,false)); return withFiles(next); }
        Record markUndone(Path path) { List<AddedFile> next = new ArrayList<>(files); for (int i=0;i<next.size();i++) if (StoredPaths.resolve(next.get(i).path()).equals(path)) next.set(i,new AddedFile(next.get(i).path(),next.get(i).schematicName(),next.get(i).digest(),true,true)); return withFiles(next); }
        Record withoutUnpublished(Path path) { List<AddedFile> next = new ArrayList<>(files); next.removeIf(file -> !file.published() && !file.undone() && StoredPaths.resolve(file.path()).equals(path)); return withFiles(next); }
    }
}
