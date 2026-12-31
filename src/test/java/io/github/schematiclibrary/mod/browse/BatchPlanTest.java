package io.github.schematiclibrary.mod.browse;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class BatchPlanTest {
    @TempDir Path root;
    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    private BrowseEntry entry(String name, String labels) throws IOException {
        var data = MschSchematic.create(5, 5, Map.of("name", name, "labels", labels),
            List.of(MschSchematic.tile("conveyor", 1, 1, null, 0, 2)));
        var path = Files.write(root.resolve(name + ".msch"), MschSchematic.write(data));
        return new BrowseEntry(null, SchematicInput.read(path), catalog, ignored -> null, true);
    }

    @Test void onlyCurrentResultsParticipateAndAStrokeIsIdempotent() throws IOException {
        var a = entry("one", "[]");
        var b = entry("two", "[]");
        var c = entry("three", "[]");
        var selection = new BatchSelection();
        selection.results(List.of(a, b));
        assertEquals(2, selection.count());
        selection.set(a, false);
        selection.set(a, false);
        assertEquals(1, selection.count());
        var captured = selection.selected();
        selection.results(List.of(c, a));
        assertEquals(List.of(c), selection.selected());
        selection.all(false);
        assertEquals(0, selection.count());
        selection.all(true);
        assertEquals(List.of(c, a), selection.selected());
        assertEquals(List.of(b), captured);
    }

    @Test void globalTagEditsKeepOrderAndExcludeReadOnlyAndUnrelatedFiles() throws IOException {
        var local = entry("local", "[a,b,c]");
        var other = entry("other", "[b]");
        var unrelated = entry("unrelated", "[c]");
        var rows = List.of(local, other, unrelated);
        var edits = BatchTags.rename(rows, file -> file != other.input, "b", "new");
        assertEquals(List.of(local.input), List.copyOf(edits.keySet()));
        assertEquals(List.of("a", "new", "c"), TagControls.read(edits.get(local.input)));
        var removed = BatchTags.rename(rows, file -> file == local.input, "b", null);
        assertEquals(List.of("a", "c"), TagControls.read(removed.get(local.input)));
        assertEquals(List.of("a", "b", "c"), local.tags);
    }

    @Test void multipleTagChoicesPreserveOtherLabelsAndPublishOnlyPreviewedFiles() throws IOException {
        var a = entry("one", "[a,b]");
        var b = entry("two", "[a]");
        var c = entry("three", "[b]");
        var tags = new BatchTags(List.of(a, b), List.of(a, b, c));
        tags.set("b", false);
        tags.set("a", true);
        var edit = tags.snapshot();
        tags.set("other", true);
        assertEquals(List.of("a", "other"), tags.labels(b.input));
        var plan = BatchPlan.edit(BatchAction.TAGS, List.of(a.input, b.input), 0, edit, OrderedWork.SERIAL, () -> false, n -> {});
        assertEquals(BatchAction.TAGS, plan.action());
        assertTrue(plan.changesContent());
        assertEquals(List.of(a.input), plan.before());
        assertEquals(1, plan.after().size());
        assertArrayEquals(a.input.rawBytes(), Files.readAllBytes(root.resolve("one.msch")));
        var data = root.resolve("history");
        var steps = new ArrayList<String>();
        plan.commit(new LibraryFilesStore(data, root), n -> steps.add("verify " + n), n -> steps.add("write " + n));
        assertEquals(List.of("verify 1", "write 1"), steps);
        assertArrayEquals(plan.after().getFirst().rawBytes(), Files.readAllBytes(root.resolve("one.msch")));
        assertArrayEquals(c.input.rawBytes(), Files.readAllBytes(root.resolve("three.msch")));
        new LibraryFilesStore(data, root).undo();
        assertArrayEquals(a.input.rawBytes(), Files.readAllBytes(root.resolve("one.msch")));
    }

    @Test void renamePreviewUsesItsActionEvenWithNoTargets() {
        var plan = BatchPlan.rename(Map.of(), 0);
        assertEquals(BatchAction.RENAME, plan.action());
        assertFalse(plan.changesContent());
    }

    @Test void unsafeUnchangedAndUnselectedRevisionsNeverEnterTheWriteSet() throws IOException {
        var a = entry("one", "[]").input;
        var b = entry("two", "[]").input;
        var c = entry("three", "[]").input;
        var d = entry("four", "[]").input;
        var plan = BatchPlan.edit(BatchAction.TAGS, List.of(a, b, c, d), 1, file -> {
            if (file == a) throw new IOException();
            if (file == b) return b.rawBytes();
            if (file == c) return new byte[]{1};
            return SchematicPayload.withLabels(d, "[a]");
        }, OrderedWork.SERIAL, () -> false, n -> {});
        assertEquals(3, plan.skipped());
        assertEquals(List.of(d), plan.before());
        assertEquals(d.source(), plan.after().getFirst().source());
    }

    @Test void parallelPreviewCountsEveryInputAndNeverOffersAPartialPlan() throws Exception {
        var files = new ArrayList<SchematicInput>();
        for (int i = 0; i < 64; i++) files.add(entry("test-" + i, "[]").input);
        BatchPlan.Edit edit = file -> SchematicPayload.withLabels(file, "[changed]");
        var steps = new ArrayList<Integer>();
        try (var workers = new OrderedWork(3)) {
            var plan = BatchPlan.edit(BatchAction.TAGS, files, 0, edit, workers, () -> false, steps::add);
            assertEquals(files, plan.before());
            assertEquals(java.util.stream.IntStream.rangeClosed(1, 64).boxed().toList(), steps);
            for (int i = 0; i < files.size(); i++) assertArrayEquals(edit.apply(files.get(i)), plan.after().get(i).rawBytes());
        }
        steps.clear();
        assertThrows(CancellationException.class, () -> BatchPlan.edit(BatchAction.TAGS, files, 0, edit, OrderedWork.SERIAL,
            () -> steps.size() == 2, steps::add));
        assertEquals(List.of(1, 2), steps);
    }
}
