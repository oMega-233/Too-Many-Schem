package io.github.schematiclibrary.mod;

import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Confined to the disk queue. Unchanged revisions keep their IDs and cached derived data. */
final class FileIndex {
    record Snapshot(Map<Path, SchematicInput> files, List<SchematicInput> ordered) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), List.of());
    }

    private record Stamp(long size, FileTime modified) {}
    private Map<Path, Stamp> stamps = new HashMap<>();
    private final OrderedWork work;
    private final Path root;
    private final BlockCatalog catalog;
    private final Map<Path, SchematicInput> files = new HashMap<>();

    FileIndex(Path root, BlockCatalog catalog) {
        this(root, catalog, OrderedWork.SERIAL);
    }

    FileIndex(Path root, BlockCatalog catalog, OrderedWork work) {
        this.work = work;
        this.root = root;
        this.catalog = catalog;
    }

    Snapshot scan() throws IOException { return scan(false); }

    /** Only ordinary reopen may reuse metadata. Refresh and writes always check actual bytes. */
    Snapshot scan(boolean reopen) throws IOException {
        Map<Path, Stamp> found = new HashMap<>();
        List<Path> paths = LibraryFiles.discover(root, () -> true, (path, attrs) ->
            found.put(path, new Stamp(attrs.size(), attrs.lastModifiedTime())));
        files.keySet().retainAll(found.keySet());
        var changed = reopen ? paths.stream().filter(path -> !found.get(path).equals(stamps.get(path))).toList() : paths;
        var loaded = work.map(changed.size(), () -> false, n -> {}, i -> read(changed.get(i)));
        for (int i = 0; i < changed.size(); i++) files.put(changed.get(i), loaded.get(i));
        stamps = found;
        return snapshot(paths);
    }

    Snapshot changed(List<Path> changes) {
        for (Path file : changes) {
            Path path = file.toAbsolutePath().normalize();
            if (!LibraryFiles.contains(root, path)) continue;
            stamps.remove(path);
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) files.put(path, read(path));
            else files.remove(path);
        }
        return snapshot(files.keySet().stream().sorted(LibraryFiles.order(root)).toList());
    }

    private SchematicInput read(Path path) {
        SchematicInput old = files.get(path);
        SchematicInput input = SchematicInput.read(path, old);
        return input == old ? old : input.assessLegacyConfigs(catalog);
    }

    private Snapshot snapshot(List<Path> paths) {
        return new Snapshot(Map.copyOf(files), paths.stream().map(files::get).toList());
    }
}
