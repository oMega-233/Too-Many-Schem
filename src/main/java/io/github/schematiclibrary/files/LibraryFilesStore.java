package io.github.schematiclibrary.files;

import arc.util.Strings;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/**
 * Serialized disk commands for one game profile. The caller runs these off the UI thread and
 * refreshes affected paths from disk (including after a failed, partially committed batch).
 */
public final class LibraryFilesStore {
    private final Path gameRoot;
    private final OperationLog log;
    private final ArchiveService archives;
    private final ImportHistory imports;
    private final EditHistory edits;

    public LibraryFilesStore(Path data, Path gameRoot) {
        this.gameRoot = gameRoot.toAbsolutePath().normalize();
        log = new OperationLog(data.resolve("operations.jsonl"));
        archives = new ArchiveService(data.resolve("archive-history"));
        imports = new ImportHistory(data.resolve("import-history"), archives, log);
        edits = new EditHistory(data.toAbsolutePath().normalize().resolve("edit-history"), this.gameRoot);
    }

    public record Change(List<Path> changed, String warning) {
        public Change { changed = List.copyOf(changed); }
    }

    public record Item(String id, String kind, String timestamp, ArchiveStatus status, List<Path> paths,
                       String error, Path archived, List<Path> pendingRestores, String schematicName,
                       List<String> editIds, List<ArchiveRecord> batchArchives) {
        public Item {
            paths = List.copyOf(paths);
            pendingRestores = List.copyOf(pendingRestores);
            editIds = List.copyOf(editIds);
            batchArchives = List.copyOf(batchArchives);
        }

        /** The batch archive rows supply their own original and restore paths in the details view. */
        public List<Path> standalonePaths() {
            return paths.subList(0, paths.size() - batchArchives.size());
        }

        /** Run on the disk worker. Reserve every original name, including files restored later in the batch. */
        public Map<Path, Path> restoreConflicts() throws IOException {
            Map<Path, Path> suggestions = new LinkedHashMap<>();
            Set<Path> reserved = new HashSet<>(pendingRestores);
            for (Path original : pendingRestores) {
                // Keep the name when the folder itself must change.
                if (ArchiveService.restoreFolderBlocked(original.getParent())) {
                    suggestions.put(original, original);
                    continue;
                }
                if (!Files.exists(original, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = original.getFileName().toString();
                int suffix = 2;
                Path next;
                do {
                    next = original.resolveSibling(ArchiveService.addNumberBeforeExtension(name, suffix++));
                } while (Files.exists(next, LinkOption.NOFOLLOW_LINKS) || !reserved.add(next));
                suggestions.put(original, next);
            }
            return suggestions;
        }
    }

    public synchronized Change save(SchematicInput input, Path root, String name) throws IOException {
        StoredPaths.requireUnlinked(root);
        return published(imports.saveCopy(input, root, name), List.of());
    }

    /** One directory check per selection. Each edit still verifies its source at commit. */
    public Set<Path> writableEditTargets(List<Path> candidates, OrderedWork work,
                                         BooleanSupplier cancelled, IntConsumer progress) {
        var folders = new ConcurrentHashMap<Path, Boolean>();
        var allowed = work.map(candidates.size(), cancelled, progress, i -> {
            Path file = candidates.get(i);
            return folders.computeIfAbsent(file.getParent(), Files::isWritable) && Files.isWritable(file);
        });
        var result = new HashSet<Path>();
        for (int i = 0; i < allowed.size(); i++) if (allowed.get(i)) result.add(candidates.get(i));
        return result;
    }

    private static boolean writable(Path file) {
        return Files.isWritable(file) && Files.isWritable(file.getParent());
    }

    public synchronized Change updateLabels(SchematicInput original, String labels) throws IOException {
        Path path = edits.updateLabels(original, SchematicPayload.withLabels(original, labels));
        return new Change(path == null ? List.of() : List.of(path), null);
    }

    public synchronized Change edit(SchematicInput original, byte[] replacement) throws IOException {
        return editAll(Map.of(original, replacement));
    }

    public Change editAll(Map<SchematicInput, byte[]> replacements) throws IOException {
        return editAll(replacements, n -> {}, n -> {});
    }

    public synchronized Change editAll(Map<SchematicInput, byte[]> replacements, IntConsumer checked,
                                       IntConsumer written) throws IOException {
        try {
            var applied = edits.editAll(replacements, checked, written);
            if (applied.isEmpty()) return new Change(List.of(), null);
            return logged(applied.stream().map(EditHistory.Entry::file).collect(immutableList()), "logEdit", applied.get(0).name());
        } catch (IOException failure) {
            throw failed("edit", failure);
        }
    }

    /** Reserve preview names in selection order. A repeated run leaves already numbered copies alone. */
    public Map<SchematicInput, Path> planRenames(List<SchematicInput> inputs) throws IOException {
        var names = new LinkedHashMap<SchematicInput, Path>();
        Set<Path> reserved = new HashSet<>();
        for (var input : inputs) {
            Path source = input.source().orElse(null);
            if (source == null || !LibraryFiles.contains(gameRoot, source) || !writable(source) || !StoredPaths.unlinked(source)) continue;
            String title = input.schematic().map(s -> s.tags.get("name")).map(Strings::stripColors).orElse("");
            if (title.isBlank()) continue;
            String extension = SchematicInput.supportedExtension(source);
            String cleaned = SchematicSaver.cleanFileName(title, extension);
            String leaf = source.getFileName().toString();
            String filename = cleaned.substring(0, cleaned.length() - extension.length())
                + leaf.substring(leaf.length() - extension.length());
            for (int suffix = 1; ; suffix++) {
                Path target = source.resolveSibling(ArchiveService.addNumberBeforeExtension(filename, suffix));
                if (target.equals(source)) break;
                if (!reserved.add(target) || Files.exists(target, LinkOption.NOFOLLOW_LINKS)) continue;
                names.put(input, target);
                break;
            }
        }
        return Collections.unmodifiableMap(names);
    }

    public synchronized Change renameAll(Map<SchematicInput, Path> names) throws IOException {
        if (names.isEmpty()) return new Change(List.of(), null);
        var inputs = List.copyOf(names.keySet());
        preflight(inputs, gameRoot);
        Set<Path> destinations = new HashSet<>();
        for (var input : inputs) {
            Path source = input.source().orElseThrow();
            Path target = names.get(input);
            if (!source.getParent().equals(target.getParent())
                || !SchematicInput.supportedExtension(source).equals(SchematicInput.supportedExtension(target)))
                throw new IOException("A rename must keep the original directory and file type: " + target);
            if (!destinations.add(target) || Files.exists(target, LinkOption.NOFOLLOW_LINKS))
                throw new FileAlreadyExistsException(target.toString());
        }
        var result = imports.renameBatch(names);
        var changed = new ArrayList<>(names.values());
        inputs.forEach(input -> changed.add(input.source().orElseThrow()));
        return changed(result, changed);
    }

    public synchronized Change archive(List<SchematicInput> inputs, Path root, ArchiveMode mode) throws IOException {
        if (inputs.size() != 1) {
            preflight(inputs, root);
            return published(imports.archiveBatch(inputs, root, mode), inputs);
        }
        SchematicInput input = inputs.get(0);
        Path source = input.source().orElseThrow(() -> new IOException("No local file to archive"));
        try {
            String name = input.schematic().map(s -> s.tags.get("name")).orElse(source.getFileName().toString());
            ArchiveRecord result = archives.archive(source, MergePlan.digest(input.sourceBytes()), root, mode, null, name);
            if (result.status() != ArchiveStatus.APPLIED) throw new IOException(result.error());
            return logged(source, "logArchive", name);
        } catch (IOException failure) {
            throw failed("archive", failure);
        }
    }

    public synchronized Change merge(MergePlan plan, Path root, ArchiveMode mode) throws IOException {
        try {
            StoredPaths.requireUnlinked(root);
            StoredPaths.requireUnlinked(plan.directory());
            if (LibraryFiles.rootsOverlap(plan.directory(), root))
                throw new IOException("The two schematic library roots overlap.");
        } catch (IOException failure) {
            throw new MergeTargetException(failure.getMessage(), failure);
        }
        List<SchematicInput> replacements = plan.replacements();
        preflight(replacements, root);
        boolean gameTarget = root.toAbsolutePath().normalize().equals(gameRoot);
        return published(imports.commitMerge(plan, root, mode, gameTarget), replacements);
    }

    /** Fail before the first write if a later target is already stale. Each move rechecks its own source. */
    private static void preflight(List<SchematicInput> targets, Path root) throws IOException {
        for (SchematicInput target : targets) {
            Path file = target.source().orElseThrow(() -> new IOException("No local file to archive"));
            if (!LibraryFiles.contains(root, file)) throw new IOException("Outside the selected library: " + file);
            ArchiveService.verifySource(file, MergePlan.digest(target.sourceBytes()));
        }
    }

    private static Change published(ImportHistory.SaveOutcome outcome, List<SchematicInput> archived) {
        List<Path> paths = additions(outcome.record());
        for (SchematicInput input : archived) paths.add(input.source().orElseThrow());
        return changed(outcome, paths);
    }

    private static Change changed(ImportHistory.SaveOutcome outcome, List<Path> paths) {
        return new Change(paths, outcome.logFailure() == null ? null : outcome.logFailure().toString());
    }

    private static List<Path> additions(ImportHistory.Record record) {
        List<Path> paths = new ArrayList<>();
        for (ImportHistory.AddedFile file : record.files())
            if (file.published()) paths.add(StoredPaths.resolve(file.path()));
        return paths;
    }

    public synchronized List<Item> history() throws IOException {
        List<Item> items = new ArrayList<>();
        Map<String, ArchiveRecord> grouped = new HashMap<>();
        for (ArchiveRecord record : archives.history()) {
            Path original = StoredPaths.resolve(record.originalPath());
            if (record.batchId() != null) {
                grouped.put(record.operationId(), record);
                continue;
            }
            List<Path> paths = record.restorePath() == null ? List.of(original)
                : List.of(original, StoredPaths.resolve(record.restorePath()));
            items.add(new Item(record.operationId(), "ARCHIVE", record.createdAt(), record.status(), paths, record.error(),
                StoredPaths.resolve(record.archivedPath()), record.status() == ArchiveStatus.APPLIED ? List.of(original) : List.of(), record.schematicName(), List.of(), List.of()));
        }
        for (ImportHistory.Record record : imports.history()) {
            List<Path> paths = additions(record);
            List<Path> pending = new ArrayList<>();
            List<ArchiveRecord> children = new ArrayList<>();
            for (ImportHistory.ArchiveLink link : record.archives()) {
                ArchiveRecord child = grouped.get(link.operationId());
                if (child == null) continue;
                children.add(child);
                Path original = StoredPaths.resolve(child.originalPath());
                if (child.status() == ArchiveStatus.APPLIED) pending.add(original);
                paths.add(child.status() == ArchiveStatus.UNDONE ? ArchiveService.effectiveRestorePath(child) : original);
            }
            String name = record.files().stream().filter(ImportHistory.AddedFile::published)
                .map(ImportHistory.AddedFile::schematicName).filter(Objects::nonNull).findFirst()
                .orElseGet(() -> record.archives().isEmpty() ? null : record.archives().get(0).schematicName());
            items.add(new Item(record.operationId(), record.kind(), record.createdAt(), record.status(), paths,
                record.error(), null, pending, name, List.of(), children));
        }
        for (var group : edits.groups()) {
            var first = group.get(0);
            var paths = group.stream().map(EditHistory.Entry::file).collect(immutableList());
            var ids = group.stream().map(EditHistory.Entry::id).collect(immutableList());
            String error = group.stream().map(EditHistory.Entry::error).filter(Objects::nonNull).findFirst().orElse(null);
            items.add(new Item(first.id(), "EDIT", first.createdAt(), first.status(), paths, error, null, List.of(), first.name(), ids, List.of()));
        }
        items.sort(Comparator.comparing((Item item) -> Instant.parse(item.timestamp())).thenComparing(Item::id).reversed());
        return List.copyOf(items);
    }

    public synchronized Item latest() throws IOException {
        return history().stream().filter(item -> item.status() == ArchiveStatus.APPLIED).findFirst().orElse(null);
    }

    /** History may restore a standalone archive without consuming newer edits or parts of a batch. */
    public synchronized Change restoreArchive(String id, Path alternate) throws IOException {
        Item selected = history().stream().filter(i -> i.id().equals(id) && i.kind().equals("ARCHIVE")
            && i.status() == ArchiveStatus.APPLIED).findFirst()
            .orElseThrow(() -> new IOException("The selected archive is no longer available."));
        return undo(selected, alternate);
    }

    public synchronized Change undo() throws IOException { return undo(null); }

    /** An alternate location is meaningful only for an individual archive restore. */
    public synchronized Change undo(Path alternate) throws IOException {
        Item item = latest();
        if (item == null) throw new IOException("There is no operation to undo.");
        return undo(item, alternate);
    }

    private Change undo(Item item, Path alternate) throws IOException {
        if (alternate != null && item.archived() == null)
            throw new IOException("Only an individual archive can restore to a new location.");
        return undo(item, alternate == null ? Map.of() : Map.of(item.paths().get(0), alternate));
    }

    /** Confirm the same undo head after the user chooses paths. Never reinterpret an obsolete prompt. */
    public synchronized Change undoTo(String id, Map<Path, Path> destinations) throws IOException {
        Item item = latest();
        if (item == null || !item.id().equals(id) || !new HashSet<>(item.pendingRestores()).containsAll(destinations.keySet()))
            throw new IOException("Undo history changed. Review the next operation.");
        return undo(item, destinations);
    }

    private Change undo(Item item, Map<Path, Path> destinations) throws IOException {
        try {
            return switch (item.kind()) {
                case "ARCHIVE" -> {
                    Path original = item.paths().get(0);
                    ArchiveRecord record = archives.undo(item.id(), destinations.getOrDefault(original, original));
                    requireUndone(record.status(), record.error());
                    Path restored = ArchiveService.effectiveRestorePath(record);
                    String name = SchematicInput.read(restored).schematic().map(s -> s.tags.get("name"))
                        .orElse(restored.getFileName().toString());
                    yield logged(restored, "logUndoArchive", name);
                }
                case "EDIT" -> {
                    EditHistory.Entry entry = edits.undoAll(item.editIds());
                    requireUndone(entry.status(), entry.error());
                    yield logged(item.paths(), "logUndoEdit", item.schematicName());
                }
                default -> {
                    ImportHistory.Record record = imports.undo(item.id(), destinations);
                    requireUndone(record.status(), record.error());
                    List<Path> changed = new ArrayList<>(item.paths());
                    if (item.kind().equals("RENAME")) {
                        for (var move : item.batchArchives()) changed.add(StoredPaths.resolve(move.archivedPath()));
                    }
                    changed.addAll(destinations.values());
                    yield new Change(changed, record.error());
                }
            };
        } catch (IOException failure) {
            throw failed("undo " + item.kind(), failure);
        }
    }

    private static void requireUndone(ArchiveStatus status, String error) throws IOException {
        if (status != ArchiveStatus.UNDONE) throw new IOException(error == null ? "Undo failed: " + status : error);
    }

    /** Only pending journal entries need their schematic files inspected. */
    public synchronized Change reconcile() throws IOException {
        Set<Path> paths = new LinkedHashSet<>();
        Set<String> warnings = new LinkedHashSet<>();
        Set<String> moves = new HashSet<>();
        for (ArchiveRecord record : archives.history()) if (pending(record.status())) moves.add(record.operationId());
        Set<String> interrupted = new HashSet<>();
        for (ImportHistory.Record record : imports.history()) if (pending(record.status())) interrupted.add(record.operationId());
        List<ArchiveRecord> settled;
        if (!interrupted.isEmpty()) {
            // Import recovery first settles its child archive records and may resume an undo.
            for (ImportHistory.Record record : imports.reconcile()) if (interrupted.contains(record.operationId())) {
                paths.addAll(additions(record));
                if (record.error() != null) warnings.add(record.error());
            }
            settled = archives.history();
        } else settled = moves.isEmpty() ? List.of() : archives.reconcile();
        for (ArchiveRecord record : settled) {
            if (!moves.contains(record.operationId()) && !interrupted.contains(record.batchId())) continue;
            paths.add(StoredPaths.resolve(record.originalPath()));
            if (record.mode() == ArchiveRecord.Move.RENAME) paths.add(StoredPaths.resolve(record.archivedPath()));
            if (record.restorePath() != null) paths.add(StoredPaths.resolve(record.restorePath()));
            if (record.error() != null) warnings.add(record.error());
        }
        for (EditHistory.Entry entry : edits.reconcile()) {
            paths.add(entry.file());
            if (entry.error() != null) warnings.add(entry.error());
        }
        return new Change(List.copyOf(paths), warnings.isEmpty() ? null : String.join("\n", warnings));
    }

    private static boolean pending(ArchiveStatus status) {
        return status == ArchiveStatus.PREPARED || status == ArchiveStatus.UNDO_PREPARED;
    }

    public synchronized List<OperationLog.Entry> log() throws IOException { return log.read(); }

    public synchronized void clearHistory() throws IOException {
        edits.clearHistory();
        imports.clearHistory();
    }

    private Change logged(Path path, String key, String name) {
        return logged(List.of(path), key, name);
    }

    private Change logged(List<Path> paths, String key, String name) {
        try {
            log.append(key, name, paths.size() == 1 ? paths.get(0).getFileName().toString() : "× " + paths.size());
            return new Change(paths, null);
        } catch (IOException warning) {
            return new Change(paths, warning.toString());
        }
    }

    private IOException failed(String action, IOException failure) {
        try { log.append("logFailure", action, failure.toString()); }
        catch (IOException secondary) { failure.addSuppressed(secondary); }
        return failure;
    }
}
