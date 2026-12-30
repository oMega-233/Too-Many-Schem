package io.github.schematiclibrary.mod.browse;

import io.github.schematiclibrary.compare.OrderedWork;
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
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** The preview and the write share a frozen, ordered set of file revisions. */
record BatchPlan(BatchAction action, List<SchematicInput> before, List<SchematicInput> after,
                 Map<SchematicInput, Path> renames, int skipped) {
    /** Return null for an unchanged file. Refuse an unsafe edit with IOException. */
    @FunctionalInterface
    interface Edit {
        byte[] apply(SchematicInput input) throws IOException;
    }

    static BatchPlan rename(Map<SchematicInput, Path> paths, int skipped) {
        return new BatchPlan(BatchAction.RENAME, List.copyOf(paths.keySet()), List.of(),
            Collections.unmodifiableMap(new LinkedHashMap<>(paths)), skipped);
    }

    static BatchPlan edit(BatchAction action, List<SchematicInput> files, int skipped, Edit edit, OrderedWork work,
                          BooleanSupplier cancelled, IntConsumer progress) {
        var results = work.map(files.size(), cancelled, progress, i -> revise(files.get(i), edit));
        if (results.size() != files.size()) throw new CancellationException();
        var before = new ArrayList<SchematicInput>();
        var after = new ArrayList<SchematicInput>();
        for (int i = 0; i < results.size(); i++) {
            var output = results.get(i);
            if (output == null) skipped++;
            else if (output != files.get(i)) {
                before.add(files.get(i));
                after.add(output);
            }
        }
        return new BatchPlan(action, List.copyOf(before), List.copyOf(after), Map.of(), skipped);
    }

    /** Return the original revision for a no-op and null for an unsupported edit. */
    private static SchematicInput revise(SchematicInput file, Edit edit) {
        try {
            byte[] bytes = edit.apply(file);
            if (bytes == null || Arrays.equals(file.rawBytes(), bytes)) return file;
            var output = SchematicInput.read(bytes, file.source().orElseThrow());
            return output.structurallyReadable() ? output : null;
        } catch (IOException unsupported) {
            return null;
        }
    }

    boolean changesContent() { return action != BatchAction.RENAME; }

    LibraryFilesStore.Change commit(LibraryFilesStore store, IntConsumer checked, IntConsumer written) throws IOException {
        if (!changesContent()) return store.renameAll(renames);
        var edits = new LinkedHashMap<SchematicInput, byte[]>();
        for (int i = 0; i < before.size(); i++) edits.put(before.get(i), after.get(i).rawBytes());
        return store.editAll(edits, checked, written);
    }
}
