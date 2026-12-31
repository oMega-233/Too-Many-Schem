package io.github.schematiclibrary.mod.browse;

import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.Tile;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static io.github.mindustrysim.MschSchematic.tile;
import static org.junit.jupiter.api.Assertions.*;

class BrowseQueryTest {
    @Test void touchFilterCycleAndSharedSlider() {
        assertEquals(Range.present, Range.any.cycle());
        assertEquals(Range.absent, Range.present.cycle());
        assertEquals(Range.any, Range.absent.cycle());
        assertEquals(Range.any, new Range(3, 8).cycle());
        Range finite = new Range(2, 7);
        assertEquals(new Range(7, 7), RangeSlider.move(finite, true, 9, 11));
        assertEquals(new Range(2, 2), RangeSlider.move(finite, false, 0, 11));
        assertEquals(new Range(2, 10), RangeSlider.move(finite, false, 10, 11));
        assertEquals(new Range(2, Range.unlimited), RangeSlider.move(finite, false, 11, 11));
        assertEquals(new Range(10, Range.unlimited), RangeSlider.move(Range.any, true, 11, 11));
        assertEquals(Range.absent, RangeSlider.move(Range.any, false, 0, 11));
    }

    private static final BlockCatalog catalog = BlockCatalog.loadDefault();
    private final BrowseQuery query = new BrowseQuery();

    @Test void countBadgesSplitInclusiveBoundsAndLeaveSimpleFramesClear() {
        assertEquals("", Range.any.badge());
        assertEquals("", Range.present.badge());
        assertEquals("", Range.absent.badge());
        assertEquals("≥20", new Range(20, Range.unlimited).badge());
        assertEquals("≤30", new Range(0, 30).badge());
        assertEquals("=20", new Range(20, 20).badge());
        assertEquals("≥20\n≤30", new Range(20, 30).badge());
        assertEquals("20–30", new Range(20, 30).label());
    }

    @Test void brokenCardsDistinguishSiblingFoldersAndEscapeMarkup() throws IOException {
        var root = Path.of("schematics").toAbsolutePath();
        for (String folder : List.of("a", "[blue]")) {
            var path = root.resolve(folder).resolve("x.msch");
            var file = SchematicInput.read(new byte[]{0}, path);
            var row = new BrowseEntry(null, file, catalog, name -> null, true);
            assertEquals(Path.of(folder.replace("[", "[["), "x.msch").toString(), row.libraryTitle(root));
        }
    }

    @Test void reopeningRestoresDefaultsWithoutResettingUnrelatedFilters() throws IOException {
        var hidden = Set.of("production", "test");
        var item = production(2, false, "production");
        query.search("production");
        query.tag("manual", true);
        query.restoreHidden(hidden);
        assertFalse(query.matches(item));
        query.tag("production", false);
        assertTrue(query.matches(item));
        query.tag("test", false);
        query.tag("other", true);
        assertEquals(Map.of("manual", false, "other", false), query.tags);
        query.restoreHidden(Set.of("production", "other"));
        assertFalse(query.matches(item));
        assertEquals("production", query.rawText());
        assertEquals(Boolean.FALSE, query.tags.get("manual"));
        query.clear();
        query.restoreHidden(hidden);
        assertEquals(Map.of("production", false, "test", false), query.tags);
    }

    @Test void renameAndDeletionAreReportedEvenAfterManuallyRevealingATag() {
        assertNull(query.editTags(List.of("a", "b"), List.of("b", "a")));
        assertEquals(new BrowseQuery.TagEdit("a", "c"), query.editTags(List.of("a", "b"), List.of("c", "b")));
        assertEquals(new BrowseQuery.TagEdit("c", null), query.editTags(List.of("c", "b"), List.of("b")));
        assertTrue(query.tags.isEmpty());
    }

    @Test
    void changingOneRangePreservesOtherConditionsAndNeverTreatsUnreadableAsEmpty() throws IOException {
        var a = production(2, false, "production");
        var b = production(4, true, "production");
        var c = production(4, false, "production");
        var d = production(3, false, "test");
        var e = new BrowseEntry(null, SchematicInput.read(new byte[]{0}, Path.of("broken.msch")), catalog, name -> null, true);
        var rows = List.of(a, b, c, d, e);
        assertEquals(rows, rows.stream().filter(query::matches).toList());
        query.block("unloader", Range.absent);
        assertFalse(query.matches(e));
        query.tag("production", false);
        query.block("graphite-press", new Range(2, 4));
        assertEquals(List.of(a, c), rows.stream().filter(query::matches).toList());
        query.block("graphite-press", new Range(4, 4));
        assertEquals(List.of(c), rows.stream().filter(query::matches).toList());
        query.block("unloader", Range.present);
        assertEquals(List.of(b), rows.stream().filter(query::matches).toList());
        query.block("unloader", Range.any);
        assertEquals(List.of(b, c), rows.stream().filter(query::matches).toList());
        query.block("graphite-press", new Range(5, 7));
        assertEquals(0, rows.stream().filter(query::matches).count());
        query.block("graphite-press", Range.present);
        assertEquals(List.of(a, b, c), rows.stream().filter(query::matches).toList());
    }

    @Test
    void searchUpdatesPaletteAvailabilityWithoutChangingTheSliderScale() throws IOException {
        var unreadable = new BrowseEntry(null, SchematicInput.read(new byte[]{0}, Path.of("bad.msch")), catalog, name -> null, true);
        var rows = List.of(production(2, false, "factory"), production(4, true, "factory"),
            production(5, true, "other"), unreadable);
        var palette = new BrowseQuery.Palette(rows, rows);
        assertTrue(palette.available.contains("unloader"));
        query.tag("factory", false);
        query.block("graphite-press", new Range(2, 2));
        palette.update(rows.stream().filter(query::matches).toList());
        assertTrue(palette.available.contains("graphite-press"));
        assertFalse(palette.available.contains("unloader"));
        query.search("missing");
        palette.update(rows.stream().filter(query::matches).toList());
        assertTrue(palette.available.isEmpty());
        assertEquals(5, palette.maxima.get("graphite-press"));
        query.clear();
        palette.update(rows.stream().filter(query::matches).toList());
        assertTrue(palette.available.contains("unloader"));
    }

    @Test
    void ignoresCanvasPaddingAndCountsEvenAndOddFootprintsOnce() throws IOException {
        var entry = entry(Map.of(), List.of(tile("graphite-press", 2, 2, null, 0, 0),
            tile("multi-press", 12, 8, null, 0, 0)));
        assertEquals(12, entry.width);
        assertEquals(8, entry.height);
        assertEquals(1, entry.counts().get("graphite-press"));
        assertEquals(1, entry.counts().get("multi-press"));
        query.width = 8;
        query.height = 12;
        assertTrue(query.matches(entry));
        query.rotate = false;
        assertFalse(query.matches(entry));
        query.height = 0;
        query.width = 12;
        assertTrue(query.matches(entry));
    }

    @Test
    void nativeTagEditsPreservePolarityAndDropOnlyTheDeletedFilter() {
        query.tag("first", false);
        query.tag("second", true);
        query.tag("file-only", false);
        query.editTags(List.of("first", "second"), List.of("second", "first"));
        assertEquals(Map.of("first", true, "second", false, "file-only", true), query.tags);
        query.editTags(List.of("second", "first"), List.of("renamed", "first"));
        assertEquals(Map.of("first", true, "renamed", false, "file-only", true), query.tags);
        query.editTags(List.of("renamed", "first"), List.of("renamed"));
        assertEquals(Map.of("renamed", false, "file-only", true), query.tags);
    }

    @Test
    void labelsWrittenByTheGameKeepHashesAndNumericNames() throws IOException {
        var row = entry(Map.of("labels", "[test#1,012,#abc]"), List.of(tile("router", 0, 0, null, 0, 0)));
        assertEquals(List.of("test#1", "012", "#abc"), List.copyOf(row.tags));
    }

    @Test
    void metadataKeepsRawTagIdentitiesWithoutSearchingFallbackFilenames() throws IOException {
        var entry = entry(Map.of("name", "[red]Alpha-1[]", "description", "Q[blue]WE[]R",
            "labels", "[\"[green]A[]\",\"A\",\"燃料\"]"), List.of(tile("router", 4, 4, null, 0, 0)));
        for (String term : List.of("aLpHa1", "alpha-1", "qwer", "燃料")) {
            query.search(term);
            assertTrue(query.matches(entry), term);
        }
        for (String term : List.of("not-a-title", "green", "red", "blue")) {
            query.search(term);
            assertFalse(query.matches(entry), term);
        }
        query.clear();
        query.tag("A", false);
        query.tag("燃料", false);
        assertTrue(query.matches(entry));
        query.tag("[green]A[]", true);
        assertFalse(query.matches(entry));
        query.tag("[green]A[]", false);
        assertTrue(query.matches(entry));
    }

    @Test
    void messageAndCodeSearchAreIndependentAndDoNotDiscardValidCodeAfterOneFailure() throws IOException {
        var entry = entry(Map.of(), List.of(tile("message", 0, 0, "memo", 4, 0),
            tile("micro-processor", 1, 0, new byte[]{1, 2}, 14, 0),
            tile("micro-processor", 2, 0, MschSchematic.writeLogicConfig("print \"[blue]value42\"", List.of()), 14, 0)));
        assertTrue(entry.messages.pending("memo"));
        assertTrue(entry.code.pending("value42"));
        query.search("MEMO");
        assertFalse(query.matches(entry));
        entry.messages.extract("memo", () -> false).publish();
        assertFalse(query.matches(entry));
        query.toggle(BrowseQuery.Scope.MESSAGES);
        assertTrue(query.matches(entry));
        assertTrue(entry.code.pending("value42"));
        query.search("VALUE42");
        assertFalse(query.matches(entry));
        query.toggle(BrowseQuery.Scope.CODE);
        assertTrue(query.pending(entry));
        entry.code.extract("value42", () -> false).publish();
        assertTrue(entry.code.failed());
        assertFalse(query.pending(entry));
        assertTrue(query.matches(entry));
        query.search("[blue]");
        assertTrue(query.matches(entry));
        query.search("[red]");
        assertFalse(query.matches(entry));
        query.clear();
        query.search("value42");
        assertFalse(query.matches(entry));
    }

    @Test
    void largeProcessorSearchKeepsOnlyTheCurrentAnswerAndMatchesAcrossChunks() throws IOException {
        var code = new BrowseEntry.SavedText();
        var longProgram = MschSchematic.writeLogicConfig("x".repeat(70_000) + "END", List.of());
        code.values.add(longProgram);
        code.values.add(MschSchematic.writeLogicConfig("Start", List.of()));
        code.values.add(new byte[]{1, 2});
        String query = "end\nstart";
        var scan = code.extract(query, () -> false);
        assertNull(scan.text());
        scan.publish();
        assertTrue(code.matches(query));
        assertTrue(code.failed());
        assertFalse(code.pending(query));
        assertTrue(code.pending("absent"));
        assertFalse(code.matches("absent"));
        assertNull(code.extract("absent", () -> true));
        code.extract("absent", () -> false).publish();
        assertFalse(code.matches("absent"));
        assertFalse(code.pending("absent"));
        assertTrue(code.pending(query));
        code.extract("end", () -> false).publish();
        assertTrue(code.matches("end"));
        assertTrue(code.failed());
    }

    @Test
    void changedLibraryDoesNotRewriteBoundsOrLoseTagsAndResetClearsEveryFilter() throws IOException {
        var original = production(4, true, "production");
        var changed = production(2, true, "other");
        query.search("production");
        query.scopes.addAll(java.util.EnumSet.allOf(BrowseQuery.Scope.class));
        query.width = query.height = 20;
        query.rotate = false;
        query.tag("production", false);
        query.block("graphite-press", new Range(4, 4));
        assertTrue(query.matches(original));
        assertFalse(query.matches(changed));
        assertEquals(new Range(4, 4), query.blocks.get("graphite-press"));
        assertTrue(query.tags.get("production"));
        assertTrue(query.matches(original));
        query.clear();
        assertTrue(query.matches(changed));
        assertTrue(query.rotate && query.width == 0 && query.height == 0);
        assertTrue(query.tags.isEmpty() && query.blocks.isEmpty());
        assertTrue(query.scopes.isEmpty());
        assertTrue(query.rawText().isEmpty());
        assertFalse(query.searching());
    }

    @Test
    void countsNamedUnknownBlocksWithoutInventingAnOccupiedFootprint() throws IOException {
        var entry = entry(Map.of(), List.of(tile("missing-mod-block", 1, 1, null, 0, 0)));
        query.block("missing-mod-block", Range.present);
        assertTrue(query.matches(entry));
        query.width = 10;
        assertFalse(query.matches(entry));
    }

    private BrowseEntry production(int presses, boolean unloader, String label) throws IOException {
        var tiles = new ArrayList<Tile>();
        for (int i = 0; i < presses; i++) tiles.add(tile("graphite-press", 2 * i, 0, null, 0, 0));
        if (unloader) tiles.add(tile("unloader", 15, 0, null, 0, 0));
        return entry(Map.of("labels", "[\"" + label + "\"]"), tiles);
    }

    private BrowseEntry entry(Map<String, String> metadata, List<Tile> tiles) throws IOException {
        var raw = MschSchematic.write(MschSchematic.create(20, 20, metadata, tiles));
        var input = SchematicInput.read(raw, Path.of("not-a-title.msch"));
        return new BrowseEntry(null, input, catalog, name -> null, true);
    }
}
