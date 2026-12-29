package io.github.schematiclibrary.display;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mindustrysim.MschSchematic;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class DisplayLayoutTest {
    @Test
    void normalDisplaysUseNativePixelSizesAndTileAnchors() throws IOException {
        MschSchematic schematic = schematic(20, 20,
            tile("logic-display", 3, 4),
            tile("large-logic-display", 10, 9),
            tile("canvas", 1, 1));

        List<DisplayLayout.Screen> screens = DisplayLayout.build(schematic);
        assertEquals(2, screens.size());

        DisplayLayout.Screen small = screens.get(0);
        assertEquals(0, small.tileIndex());
        assertEquals(80, small.width());
        assertEquals(80, small.height());
        assertEquals(2, small.minX());
        assertEquals(3, small.minY());
        assertEquals(3, small.tilesWide());
        assertEquals(3, small.tilesHigh());
        assertEquals(List.of(0), small.members());
        assertEquals(6, small.centerX2());
        assertEquals(8, small.centerY2());
        assertFalse(small.tiled());

        DisplayLayout.Screen large = screens.get(1);
        assertEquals(1, large.tileIndex());
        assertEquals(176, large.width());
        assertEquals(176, large.height());
        assertEquals(8, large.minX());
        assertEquals(7, large.minY());
        assertEquals(21, large.centerX2());
        assertEquals(19, large.centerY2());
        assertFalse(large.tiled());
    }

    @Test
    void tileDisplaysUseFourNeighborGroupsAndKeepIrregularMemberSets() throws IOException {
        MschSchematic schematic = schematic(12, 12,
            tile("tile-logic-display", 1, 1),
            tile("tile-logic-display", 2, 1),
            tile("tile-logic-display", 2, 2),
            tile("tile-logic-display", 3, 3),
            tile("tile-logic-display", 6, 1),
            tile("tile-logic-display", 7, 1),
            tile("tile-logic-display", 6, 2),
            tile("tile-logic-display", 7, 2),
            tile("tile-logic-display", 6, 3));

        List<DisplayLayout.Screen> screens = DisplayLayout.build(schematic);
        assertEquals(3, screens.size());

        DisplayLayout.Screen irregular = screens.get(0);
        assertEquals(0, irregular.tileIndex());
        assertEquals(List.of(0, 1, 2), irregular.members());
        assertEquals(1, irregular.minX());
        assertEquals(1, irregular.minY());
        assertEquals(2, irregular.tilesWide());
        assertEquals(2, irregular.tilesHigh());
        assertEquals(52, irregular.width());
        assertEquals(52, irregular.height());
        assertEquals(3, irregular.centerX2());
        assertEquals(3, irregular.centerY2());

        DisplayLayout.Screen diagonal = screens.get(1);
        assertEquals(List.of(3), diagonal.members());
        assertEquals(20, diagonal.width());
        assertEquals(20, diagonal.height());

        DisplayLayout.Screen twoByThree = screens.get(2);
        assertEquals(List.of(4, 5, 6, 7, 8), twoByThree.members());
        assertEquals(6, twoByThree.minX());
        assertEquals(1, twoByThree.minY());
        assertEquals(2, twoByThree.tilesWide());
        assertEquals(3, twoByThree.tilesHigh());
        assertEquals(52, twoByThree.width());
        assertEquals(84, twoByThree.height());
        assertEquals(13, twoByThree.centerX2());
        assertEquals(4, twoByThree.centerY2());
    }

    @Test
    void normalAndTiledScreensKeepStableSourceIndicesAndDistinctCenters() throws IOException {
        MschSchematic schematic = schematic(8, 8,
            tile("tile-logic-display", 0, 0),
            tile("logic-display", 5, 5),
            tile("tile-logic-display", 1, 0));

        List<DisplayLayout.Screen> screens = DisplayLayout.build(schematic);
        assertEquals(List.of(0, 1), screens.stream().map(DisplayLayout.Screen::tileIndex).toList());
        assertEquals(List.of(0, 2), screens.get(0).members());
        assertEquals(1, screens.get(0).centerX2());
        assertEquals(0, screens.get(0).centerY2());
        assertEquals(10, screens.get(1).centerX2());
        assertEquals(10, screens.get(1).centerY2());
    }

    @Test
    void nativeTileLimitAcceptsSixteenAndRejectsSeventeen() throws IOException {
        MschSchematic sixteen = schematic(16, 1, row(16));
        DisplayLayout.Screen screen = DisplayLayout.build(sixteen).get(0);
        assertEquals(16, screen.tilesWide());
        assertEquals(500, screen.width());

        MschSchematic seventeen = schematic(17, 1, row(17));
        assertThrows(IllegalArgumentException.class, () -> DisplayLayout.build(seventeen));
    }

    private static MschSchematic schematic(int width, int height, MschSchematic.Tile... tiles) throws IOException {
        return MschSchematic.create(width, height, Map.of(), List.of(tiles));
    }

    private static MschSchematic.Tile[] row(int count) {
        MschSchematic.Tile[] tiles = new MschSchematic.Tile[count];
        for (int x = 0; x < count; x++) tiles[x] = tile("tile-logic-display", x, 0);
        return tiles;
    }

    private static MschSchematic.Tile tile(String block, int x, int y) {
        return MschSchematic.tile(block, x, y, null, 0, 0);
    }
}
