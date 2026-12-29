package io.github.schematiclibrary.mod.browse;

import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The preview and the write share a frozen, ordered set of file revisions. */
record BatchPlan(List<SchematicInput> before, List<SchematicInput> after,
                 Map<SchematicInput, Path> renames, int skipped) {
    @FunctionalInterface
    interface Edit {
        byte[] apply(SchematicInput input) throws IOException;
    }

    static BatchPlan rename(Map<SchematicInput, Path> paths, int skipped) {
        return new BatchPlan(List.copyOf(paths.keySet()), List.of(),
            Collections.unmodifiableMap(new LinkedHashMap<>(paths)), skipped);
    }

    static BatchPlan edit(List<SchematicInput> files, int skipped, Edit edit) {
        var before = new ArrayList<SchematicInput>();
        var after = new ArrayList<SchematicInput>();
        for (var file : files) {
            try {
                byte[] bytes = edit.apply(file);
                if (bytes == null || Arrays.equals(file.rawBytes(), bytes)) continue;
                var output = SchematicInput.read(bytes, file.source().orElseThrow());
                if (!output.structurallyReadable()) {
                    skipped++;
                    continue;
                }
                before.add(file);
                after.add(output);
            } catch (IOException unsupported) {
                skipped++;
            }
        }
        return new BatchPlan(List.copyOf(before), List.copyOf(after), Map.of(), skipped);
    }

    LibraryFilesStore.Change commit(LibraryFilesStore store) throws IOException {
        if (!renames.isEmpty()) return store.renameAll(renames);
        var edits = new LinkedHashMap<SchematicInput, byte[]>();
        for (int i = 0; i < before.size(); i++) edits.put(before.get(i), after.get(i).rawBytes());
        return store.editAll(edits);
    }
}
