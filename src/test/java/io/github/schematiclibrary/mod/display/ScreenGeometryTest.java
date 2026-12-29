package io.github.schematiclibrary.mod.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.display.DisplayLayout;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ScreenGeometryTest {
    @Test void irregularTiledScreenKeepsItsInnerFrameAndRotatesAroundMemberCoordinates() throws Exception {
        var layout = MschSchematic.create(3, 3, Map.of(), List.of(tile(0, 0), tile(1, 0), tile(0, 1)));
        var group = ScreenGeometry.build(layout, DisplayLayout.build(layout).getFirst());
        var pixels = ByteBuffer.allocate(52 * 52 * 4);
        Arrays.fill(pixels.array(), (byte)255);
        group.mask(pixels);
        assertEquals(-1, pixels.getInt(0));
        assertEquals(-1, pixels.getInt(4 * 52 * 51));
        assertEquals(-1, pixels.getInt(4 * (52 * 51 + 51)));
        assertEquals(0, pixels.getInt(4 * 51), "missing top-right tile");
        assertEquals(0, pixels.getInt(4 * (52 * 28 + 23)), "inner frame at diagonal corner");
        assertEquals(-1, pixels.getInt(4 * (52 * 33 + 23)));
        var moved = List.of(tile(4, 0), tile(4, 1), tile(3, 0));
        assertEquals(new ScreenGeometry.Placement(4f, 1f, 90, false),
            group.locate(layout, moved::get, ignored -> new Transform(1, false), null));
        assertNull(group.locate(layout, moved::get, ignored -> new Transform(0, false), null));
        var added = Set.of(ScreenGeometry.point(4, 0), ScreenGeometry.point(4, 1),
            ScreenGeometry.point(3, 0), ScreenGeometry.point(3, 1));
        assertNull(group.locate(layout, moved::get, ignored -> new Transform(1, false), added));
        assertNull(group.locate(layout, i -> i == 1 ? null : moved.get(i), ignored -> new Transform(1, false), null));
    }

    @Test void centerHoleAndItsSixPixelFrameSurviveAllEightOrientations() throws Exception {
        var tiles = new ArrayList<MschSchematic.Tile>();
        for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++)
            if (x != 1 || y != 1) tiles.add(tile(x, y));
        var source = MschSchematic.create(3, 3, Map.of(), tiles);
        var group = ScreenGeometry.build(source, DisplayLayout.build(source).getFirst());
        var pixels = ByteBuffer.allocate(84 * 84 * 4);
        Arrays.fill(pixels.array(), (byte)255);
        group.mask(pixels);
        for (int y = 0; y < 84; y++) for (int x = 0; x < 84; x++) {
            boolean hole = x >= 20 && x < 64 && y >= 20 && y < 64;
            assertEquals(hole ? 0 : -1, pixels.getInt(4 * (84 * y + x)));
        }
        for (int rotation = 0; rotation < 4; rotation++) for (boolean mirror : List.of(false, true)) {
            var transform = new Transform(rotation, mirror);
            var turned = tiles.stream().map(t -> {
                var point = transform.applyVector(t.x - 1, t.y - 1);
                return tile(10 + point.x(), 4 + point.y());
            }).toList();
            assertEquals(new ScreenGeometry.Placement(10.5f, 4.5f, rotation * 90, mirror),
                group.locate(source, turned::get, ignored -> transform, null));
        }
    }

    @Test void largeDisplayRemainsUprightAndUsesTheEvenAnchorOffset() throws Exception {
        var display = MschSchematic.tile("large-logic-display", 2, 2, null, 0, 0);
        var layout = MschSchematic.create(6, 6, Map.of(), List.of(display));
        var group = ScreenGeometry.build(layout, DisplayLayout.build(layout).getFirst());
        assertEquals(new ScreenGeometry.Placement(3f, 3f, 0, false), group.locate(layout, null, null, null));
        assertEquals(group.locate(layout, null, null, null),
            group.locate(layout, i -> display, ignored -> new Transform(1, true), null));
        assertNull(group.locate(layout, i -> null, null, null));
    }

    private static MschSchematic.Tile tile(int x, int y) {
        return MschSchematic.tile("tile-logic-display", x, y, null, 0, 0);
    }
}
