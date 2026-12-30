package io.github.schematiclibrary.mod.browse;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BrowseIndexTest {
    private static final BlockCatalog catalog = BlockCatalog.loadDefault();

    @Test
    void filterOnlyChangesVisibleRowsAndExplicitExclusionPreservesConditionsAcrossUndo() throws IOException {
        var first = file("first", "[green]Press-1[]", "graphite-press", "unloader");
        var second = file("second", "Press1", "graphite-press", "graphite-press");
        var third = file("third", "Other", "graphite-press", "graphite-press");
        var plan = new MergePlan(Path.of("incoming"), List.of(), List.of(first, second, third));
        var filter = new BrowseIndex(catalog, name -> null, true, true);
        filter.replace(plan.additions());
        filter.query.search("pRESS1");
        assertEquals(List.of(first, second), visible(filter));
        filter.query.block("graphite-press", new BrowseQuery.Range(2, 2));
        filter.query.block("unloader", BrowseQuery.Range.absent);
        assertEquals(List.of(second), visible(filter));
        assertEquals(List.of(first, second, third), plan.additions());
        var indexed = filter.entry(second);
        var changed = plan.choose(second.id(), false);
        filter.replace(changed.additions());
        assertTrue(visible(filter).isEmpty());
        assertEquals(List.of(first, third), changed.additions());
        filter.replace(plan.additions());
        assertEquals(List.of(second), visible(filter));
        assertSame(indexed, filter.entry(second), "undo reuses the indexed addition");
        filter.query.clear();
        assertEquals(plan.additions(), visible(filter));
    }

    @Test
    void openingDuringPreparationReusesOnlyCurrentFilesAndCompletesTheIndex() throws IOException {
        var first = file("first", "Factory", "graphite-press");
        var old = file("other", "Old", "graphite-press");
        var revised = file("other", "Revised", "unloader");
        var pending = file("last", "Factory", "unloader");
        var filter = new BrowseIndex(catalog, name -> null, false, true);
        filter.prepare(first, null);
        filter.prepare(old, null);
        assertTrue(filter.rows.isEmpty());
        var prepared = filter.entry(first);
        filter.replace(List.of(first, revised, pending));
        assertSame(prepared, filter.entry(first));
        assertNull(filter.entry(old));
        filter.query.block("unloader", BrowseQuery.Range.present);
        assertEquals(List.of(revised, pending), visible(filter));
    }

    @Test
    void differentViewsAndRevisionsWithTheSamePathDoNotShareConditionsOrCounts() throws IOException {
        var original = file("same", "Factory", "unloader");
        var replacement = file("same", "Factory", "missing-mod-block");
        var filter = new BrowseIndex(catalog, name -> null, false, true);
        filter.replace(List.of(original));
        filter.query.block("missing-mod-block", BrowseQuery.Range.present);
        assertTrue(visible(filter).isEmpty());
        filter.replace(List.of(replacement));
        assertNull(filter.entry(original), "target refresh releases previous revisions");
        assertEquals(List.of(replacement), visible(filter));
        var other = new BrowseIndex(catalog, name -> null, false, true);
        other.replace(List.of(original, replacement));
        assertEquals(List.of(original, replacement), visible(other));
        other.query.search("same");
        assertTrue(visible(other).isEmpty(), "file paths are not searchable metadata");
    }

    @Test
    void disablingBlockFiltersStillSupportsDisplaysAndBatchSelection() throws IOException {
        var display = file("screen", "Screen", "logic-display", "vault", "vault");
        var index = new BrowseIndex(catalog, name -> null, false, false);
        index.prepare(display, null);
        index.replace(List.of(display));
        var row = index.entry(display);
        assertFalse(row.boundsKnown);
        assertTrue(row.hasDisplay());
        assertEquals(Map.of("logic-display", 1, "vault", 2), row.counts());
        assertTrue(row.hasDisplay());
        assertEquals(row.counts(), new BrowseQuery.Palette(index.rows, index.matches()).maxima);
    }

    private static List<SchematicInput> visible(BrowseIndex index) {
        return index.matches().stream().map(row -> row.input).toList();
    }

    private static SchematicInput file(String path, String name, String... types) throws IOException {
        var tiles = new ArrayList<MschSchematic.Tile>();
        for (int i = 0; i < types.length; i++) tiles.add(MschSchematic.tile(types[i], i * 3, 0, null, 0, 0));
        var bytes = MschSchematic.write(MschSchematic.create(9, 9, Map.of("name", name), tiles));
        return SchematicInput.read(bytes, Path.of("incoming", path + ".msch"));
    }
}
