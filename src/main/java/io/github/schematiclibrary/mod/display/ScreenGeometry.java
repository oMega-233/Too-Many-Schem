package io.github.schematiclibrary.mod.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.display.DisplayLayout;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Set;
import java.util.function.IntFunction;

import static io.github.schematiclibrary.display.DisplayLayout.TILE_DISPLAY_FRAME;
import static io.github.schematiclibrary.display.DisplayLayout.TILE_DISPLAY_PIXELS;

/** Prepared on the worker. A group uses one texture and transparent holes, including frame corners. */
record ScreenGeometry(DisplayLayout.Screen screen, int[] clearSpans, int neighbors) {
    private static final Transform identity = new Transform(0, false);

    static ScreenGeometry build(MschSchematic source, DisplayLayout.Screen screen) {
        if (!screen.tiled()) return new ScreenGeometry(screen, new int[0], 0);
        int w = screen.tilesWide(), h = screen.tilesHigh();
        boolean[][] occupied = new boolean[w + 2][h + 2];
        for (int id : screen.members()) {
            var tile = source.tiles.get(id);
            occupied[tile.x - screen.minX() + 1][tile.y - screen.minY() + 1] = true;
        }
        var visible = new BitSet(screen.width() * screen.height());
        int frame = TILE_DISPLAY_FRAME, size = TILE_DISPLAY_PIXELS;
        int[] edge = {0, frame, size - frame, size};
        int neighbors = 0;
        for (int x = 1; x <= w; x++) for (int y = 1; y <= h; y++) {
            if (!occupied[x][y]) continue;
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
                int nx = x + i - 1, ny = y + j - 1;
                if (!occupied[nx][y] || !occupied[x][ny] || !occupied[nx][ny]) continue;
                if ((i == 1) != (j == 1)) neighbors++;
                int left = (x - 1) * size - frame;
                int top = (h - y) * size - frame;
                for (int row = top + edge[2 - j]; row < top + edge[3 - j]; row++) {
                    int start = row * screen.width() + left;
                    visible.set(start + edge[i], start + edge[i + 1]);
                }
            }
        }
        var spans = new ArrayList<Integer>();
        for (int p = visible.nextClearBit(0); p < screen.width() * screen.height();) {
            int end = visible.nextSetBit(p);
            spans.add(p);
            spans.add(end < 0 ? screen.width() * screen.height() : end);
            if (end < 0) break;
            p = visible.nextClearBit(end);
        }
        return new ScreenGeometry(screen, spans.stream().mapToInt(Integer::intValue).toArray(), neighbors);
    }

    void mask(ByteBuffer rgba) {
        var words = rgba.asIntBuffer();
        for (int i = 0; i < clearSpans.length; i += 2)
            for (int p = clearSpans[i]; p < clearSpans[i + 1]; p++) words.put(p, 0);
    }

    record Placement(float x, float y, int degrees, boolean mirrored) { }

    static long point(int x, int y) { return (long)x << 32 | (y & 0xffffffffL); }

    Placement locate(MschSchematic source, IntFunction<MschSchematic.Tile> current,
                     IntFunction<Transform> turns, Set<Long> draftScreens) {
        if (current == null) return new Placement((screen.centerX2() + 1) / 2f, (screen.centerY2() + 1) / 2f, 0, false);
        int id = screen.tileIndex();
        var origin = source.tiles.get(id);
        var anchor = current.apply(id);
        if (anchor == null || !anchor.block.equals(origin.block)) return null;
        if (!screen.tiled()) {
            float offset = screen.tilesWide() % 2 == 0 ? 1f : .5f;
            return new Placement(anchor.x + offset, anchor.y + offset, 0, false);
        }
        Transform turn = turns == null ? identity : turns.apply(id);
        int adjacent = 0;
        for (int member : screen.members()) {
            var old = source.tiles.get(member);
            var tile = current.apply(member);
            var delta = turn.applyVector(old.x - origin.x, old.y - origin.y);
            if (tile == null || !tile.block.equals(old.block) || tile.x - anchor.x != delta.x()
                || tile.y - anchor.y != delta.y()) return null;
            if (draftScreens != null) {
                if (draftScreens.contains(point(tile.x - 1, tile.y))) adjacent++;
                if (draftScreens.contains(point(tile.x + 1, tile.y))) adjacent++;
                if (draftScreens.contains(point(tile.x, tile.y - 1))) adjacent++;
                if (draftScreens.contains(point(tile.x, tile.y + 1))) adjacent++;
            }
        }
        // Every original adjacency was verified above. Extra neighbors imply a newly joined tile.
        if (draftScreens != null && adjacent != neighbors) return null;
        var center = turn.applyVector(screen.centerX2() - 2 * origin.x, screen.centerY2() - 2 * origin.y);
        return new Placement(anchor.x + (center.x() + 1) / 2f, anchor.y + (center.y() + 1) / 2f,
            turn.quarterTurns() * 90, turn.mirrored());
    }
}
