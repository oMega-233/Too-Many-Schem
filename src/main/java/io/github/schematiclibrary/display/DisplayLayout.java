package io.github.schematiclibrary.display;

import io.github.mindustrysim.MschSchematic;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves logic-display tiles into their native raster screens. */
public final class DisplayLayout {
    private static final int TILE_LOGIC_DISPLAY_LIMIT = 16;
    /** Source pixels per tile of a tile-logic-display group canvas. */
    public static final int TILE_DISPLAY_PIXELS = 32;
    /** Source-pixel frame kept around a tile-logic-display group's outer edge. */
    public static final int TILE_DISPLAY_FRAME = 6;
    private static final int[][] NEIGHBORS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private DisplayLayout() { }

    public static final Set<String> BLOCKS = Set.of(
        "logic-display", "large-logic-display", "tile-logic-display");

    public static List<Screen> build(MschSchematic schematic) {
        if (schematic == null) throw new IllegalArgumentException("schematic is required");

        List<MschSchematic.Tile> tiles = schematic.tiles;
        Map<Position, Integer> tileDisplays = new HashMap<>();
        for (int index = 0; index < tiles.size(); index++) {
            MschSchematic.Tile tile = tiles.get(index);
            if ("tile-logic-display".equals(tile.block)) {
                tileDisplays.putIfAbsent(new Position(tile.x, tile.y), index);
            }
        }

        boolean[] visited = new boolean[tiles.size()];
        List<Screen> screens = new ArrayList<>();
        for (int index = 0; index < tiles.size(); index++) {
            MschSchematic.Tile tile = tiles.get(index);
            switch (tile.block) {
                case "logic-display" -> screens.add(normalScreen(index, tile, 3, 80));
                case "large-logic-display" -> screens.add(normalScreen(index, tile, 6, 176));
                case "tile-logic-display" -> {
                    if (!visited[index]) {
                        screens.add(tileDisplayScreen(index, tiles, tileDisplays, visited));
                    }
                }
                default -> { }
            }
        }
        return List.copyOf(screens);
    }

    private static Screen normalScreen(int index, MschSchematic.Tile tile, int size, int pixels) {
        int minX = tile.x - (size - 1) / 2;
        int minY = tile.y - (size - 1) / 2;
        return new Screen(index, pixels, pixels, minX, minY, size, size, List.of(index), false);
    }

    private static Screen tileDisplayScreen(int start, List<MschSchematic.Tile> tiles,
                                            Map<Position, Integer> tileDisplays, boolean[] visited) {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        List<Integer> members = new ArrayList<>();
        queue.add(start);
        visited[start] = true;

        while (!queue.isEmpty()) {
            int index = queue.removeFirst();
            members.add(index);
            MschSchematic.Tile tile = tiles.get(index);
            for (int[] direction : NEIGHBORS) {
                Integer neighbor = tileDisplays.get(new Position(tile.x + direction[0], tile.y + direction[1]));
                if (neighbor != null && !visited[neighbor]) {
                    visited[neighbor] = true;
                    queue.addLast(neighbor);
                }
            }
        }
        members.sort(Integer::compareTo);

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (int index : members) {
            MschSchematic.Tile tile = tiles.get(index);
            minX = Math.min(minX, tile.x);
            minY = Math.min(minY, tile.y);
            maxX = Math.max(maxX, tile.x);
            maxY = Math.max(maxY, tile.y);
        }
        int tilesWide = maxX - minX + 1;
        int tilesHigh = maxY - minY + 1;
        if (tilesWide > TILE_LOGIC_DISPLAY_LIMIT || tilesHigh > TILE_LOGIC_DISPLAY_LIMIT) {
            throw new IllegalArgumentException("Tile logic display exceeds the native "
                + TILE_LOGIC_DISPLAY_LIMIT + " by " + TILE_LOGIC_DISPLAY_LIMIT + " tile limit");
        }
        int width = tilesWide * TILE_DISPLAY_PIXELS - 2 * TILE_DISPLAY_FRAME;
        int height = tilesHigh * TILE_DISPLAY_PIXELS - 2 * TILE_DISPLAY_FRAME;
        return new Screen(members.get(0), width, height, minX, minY, tilesWide, tilesHigh, members, true);
    }

    private record Position(int x, int y) { }

    public record Screen(int tileIndex, int width, int height, int minX, int minY,
                         int tilesWide, int tilesHigh, List<Integer> members, boolean tiled) {
        public Screen {
            members = List.copyOf(members);
        }

        public int centerX2() {
            return 2 * minX + tilesWide - 1;
        }

        public int centerY2() {
            return 2 * minY + tilesHigh - 1;
        }
    }
}
