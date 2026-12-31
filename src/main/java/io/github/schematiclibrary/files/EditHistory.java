package io.github.schematiclibrary.files;

import com.google.gson.Gson;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntConsumer;

/** One journal entry and one byte-exact backup per in-place edit. Owned by LibraryFilesStore. */
final class EditHistory {
    private final Path directory;
    private final Path gameRoot;
    private final AtomicReplace replace;
    private final Gson gson = new Gson();

    @FunctionalInterface
    interface AtomicReplace {
        void move(Path temporary, Path target) throws IOException;
    }

    EditHistory(Path directory, Path gameRoot) {
        this(directory, gameRoot, (temporary, target) -> Files.move(temporary, target,
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    EditHistory(Path directory, Path gameRoot, AtomicReplace replace) {
        this.directory = directory;
        this.gameRoot = gameRoot;
        this.replace = replace;
    }

    record Entry(int version, String id, String createdAt, String path, String name, String before, String after,
                 ArchiveStatus status, String error, String batchId) {
        Path file() { return StoredPaths.resolve(path).toAbsolutePath().normalize(); }
        Entry with(ArchiveStatus state, String message) {
            return new Entry(version, id, createdAt, path, name, before, after, state, message, batchId);
        }
    }

    Entry edit(SchematicInput original, byte[] replacement) throws IOException {
        return editAll(Map.of(original, replacement), n -> {}, n -> {}).stream().findFirst().orElse(null);
    }

    /** Validate the whole selection before writing. Each published file keeps its own recovery journal. */
    List<Entry> editAll(Map<SchematicInput, byte[]> replacements, IntConsumer checked, IntConsumer written) throws IOException {
        String batch = replacements.size() > 1 ? UUID.randomUUID().toString() : null;
        var pending = new LinkedHashMap<SchematicInput, Entry>();
        int count = 0;
        for (var change : replacements.entrySet()) {
            var entry = prepare(change.getKey(), change.getValue(), batch);
            if (entry != null) pending.put(change.getKey(), entry);
            checked.accept(++count);
        }
        var applied = new ArrayList<Entry>();
        for (var change : pending.entrySet()) {
            Entry entry = change.getValue();
            AtomicFiles.write(directory, entry.id() + ".bak", ".edit-", change.getKey().sourceBytes(), false);
            applied.add(publish(entry, replacements.get(change.getKey())));
            written.accept(applied.size());
        }
        return applied;
    }

    private Entry prepare(SchematicInput original, byte[] replacement, String batch) throws IOException {
        Path path = original.source().orElseThrow(() -> new IOException("This schematic has no local file. Save a copy."));
        if (!localMsch(path) || !original.structurallyReadable())
            throw new IOException("Only a local MSCH can be replaced. Save a copy: " + path);
        byte[] bytes = original.sourceBytes();
        if (Arrays.equals(bytes, replacement)) return null;
        if (!SchematicInput.read(replacement, path).structurallyReadable())
            throw new IOException("The replacement schematic cannot be read: " + path);
        String before = MergePlan.digest(bytes);
        verify(path, before);
        String id = UUID.randomUUID().toString();
        String name = original.schematic().orElseThrow().tags.getOrDefault("name", path.getFileName().toString());
        return new Entry(1, id, Instant.now().toString(), path.toString(), name,
            before, MergePlan.digest(replacement), ArchiveStatus.PREPARED, null, batch);
    }

    Entry undo(String id) throws IOException {
        return undoAll(List.of(id));
    }

    Entry undoAll(List<String> ids) throws IOException {
        var pending = new LinkedHashMap<Entry, byte[]>();
        for (String id : ids) {
            Entry entry = read(directory.resolve(id + ".json"));
            String error = prepareUndo(entry, pending);
            if (error != null) return review(entry, error);
        }
        Entry result = null;
        for (var change : pending.entrySet()) result = publish(change.getKey(), change.getValue());
        return result;
    }

    private String prepareUndo(Entry entry, Map<Entry, byte[]> pending) throws IOException {
        if (entry.status() != ArchiveStatus.APPLIED) throw new IOException("Edit cannot be undone: " + entry.status());
        Path backup = directory.resolve(entry.id() + ".bak");
        if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS))
            return "Edit backup is missing: " + backup;
        byte[] bytes = Files.readAllBytes(backup);
        if (!entry.before().equals(MergePlan.digest(bytes))) return "Edit backup has changed: " + backup;
        if (!entry.after().equals(digest(entry.file())))
            return "The edited file has changed or is missing. Preserved it: " + entry.file();
        pending.put(entry.with(ArchiveStatus.UNDO_PREPARED, null), bytes);
        return null;
    }

    /** Single-schematic tag changes have the stock save semantics and no undo journal. */
    Path updateLabels(SchematicInput original, byte[] bytes) throws IOException {
        Entry change = prepare(original, bytes, null);
        if (change == null) return null;
        replaceVerified(change.file(), change.before(), bytes);
        return change.file();
    }

    private void replaceVerified(Path file, String expected, byte[] bytes) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), ".schematic-edit-", ".tmp");
        try {
            AtomicFiles.writeFully(temp, bytes);
            verify(file, expected);
            replace.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** No non-atomic fallback. A second check narrows the window for conflicting external edits. */
    private Entry publish(Entry pending, byte[] bytes) throws IOException {
        boolean undo = pending.status() == ArchiveStatus.UNDO_PREPARED;
        Path file = pending.file();
        write(pending, undo);
        try {
            replaceVerified(file, undo ? pending.after() : pending.before(), bytes);
            return write(pending.with(undo ? ArchiveStatus.UNDONE : ArchiveStatus.APPLIED, null), true);
        } catch (IOException failure) {
            // A provider may report an error after the move. Classify from disk before retrying.
            try {
                Entry recovered = settle(pending, failure.getMessage());
                if (recovered.status() == (undo ? ArchiveStatus.UNDONE : ArchiveStatus.APPLIED)) return recovered;
            } catch (IOException secondary) {
                failure.addSuppressed(secondary);
            }
            throw failure;
        }
    }

    private boolean localMsch(Path path) {
        return LibraryFiles.contains(gameRoot, path) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".msch");
    }

    private static String digest(Path path) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && StoredPaths.unlinked(path)
            ? MergePlan.digest(Files.readAllBytes(path)) : null;
    }

    private static void verify(Path path, String expected) throws IOException {
        String actual = digest(path);
        if (!expected.equals(actual)) throw new ArchiveService.ContentChangedException(path, expected, actual);
        if (!Files.isWritable(path)) throw new AccessDeniedException(path.toString());
    }

    List<Entry> history() throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (Files.exists(directory)) try (DirectoryStream<Path> records = StoredPaths.historyFiles(directory, false)) {
            for (Path record : records) entries.add(read(record));
        }
        return entries;
    }

    /** After an interrupted operation, keep the applied subset available as one undo step. */
    List<List<Entry>> groups() throws IOException {
        record Group(String operation, ArchiveStatus state) {}
        var groups = new LinkedHashMap<Group, List<Entry>>();
        var entries = history();
        entries.sort(Comparator.comparing(Entry::createdAt).thenComparing(Entry::id));
        for (var entry : entries) {
            String operation = entry.batchId() == null ? entry.id() : entry.batchId();
            groups.computeIfAbsent(new Group(operation, entry.status()), ignored -> new ArrayList<>()).add(entry);
        }
        return List.copyOf(groups.values());
    }

    List<Entry> reconcile() throws IOException {
        List<Entry> recovered = new ArrayList<>();
        for (Entry entry : history())
            if (entry.status() == ArchiveStatus.PREPARED || entry.status() == ArchiveStatus.UNDO_PREPARED)
                recovered.add(settle(entry, "Recovered an interrupted schematic edit: " + entry.file()));
        return recovered;
    }

    private Entry settle(Entry entry, String reason) throws IOException {
        String actual = digest(entry.file());
        if (entry.after().equals(actual)) return write(entry.with(ArchiveStatus.APPLIED, reason), true);
        if (entry.before().equals(actual)) return write(entry.with(entry.status() == ArchiveStatus.UNDO_PREPARED
            ? ArchiveStatus.UNDONE : ArchiveStatus.FAILED, reason), true);
        return review(entry, "The file matches neither known revision. Preserved it: " + entry.file());
    }

    private Entry review(Entry entry, String message) throws IOException {
        return write(entry.with(ArchiveStatus.NEEDS_REVIEW, message), true);
    }

    private Entry write(Entry entry, boolean replace) throws IOException {
        AtomicFiles.write(directory, entry.id() + ".json", ".edit-", gson.toJson(entry).getBytes(StandardCharsets.UTF_8), replace);
        return entry;
    }

    private Entry read(Path path) throws IOException {
        try {
            Entry entry = gson.fromJson(AtomicFiles.readUtf8(path), Entry.class);
            if (entry == null || entry.version() != 1 || !path.getFileName().toString().equals(entry.id() + ".json")
                || !entry.id().matches("[a-f0-9-]{36}") || entry.status() == null || entry.before() == null
                || entry.after() == null || entry.name() == null || !localMsch(entry.file()))
                throw new IOException("Invalid edit record: " + path);
            Instant.parse(entry.createdAt());
            return entry;
        } catch (RuntimeException error) {
            throw new IOException("Cannot read edit record: " + path, error);
        }
    }

    void clearHistory() throws IOException {
        StoredPaths.requireUnlinked(directory);
        if (Files.exists(directory)) try (DirectoryStream<Path> files = StoredPaths.historyFiles(directory, true)) {
            for (Path file : files) Files.delete(file);
        }
    }
}
