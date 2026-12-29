package io.github.schematiclibrary.mod.edit;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.schematic.BlockCatalog;

/** The original library's storage alignment, shared by paired previews and saved rotations. */
public final class StorageRotation {
    private StorageRotation() {}

    /** The browser already knows the distinct block types, so it need not revisit every tile. */
    public static boolean hasStorage(Iterable<String> names, BlockCatalog catalog) {
        for (String name : names) if (isStorage(catalog.find(name).orElse(null))) return true;
        return false;
    }

    private static boolean isStorage(BlockCatalog.Block block) {
        return block != null && block.category() == BlockCatalog.Category.STORAGE;
    }

    /** Turns that bring the first storage closest to the bottom left, or -1 without storage. */
    public static int toBottomLeft(MschSchematic schematic, Transform view, BlockCatalog catalog) {
        Transform.Point storage = null;
        int left = Integer.MAX_VALUE, bottom = left, right = Integer.MIN_VALUE, top = right;
        for (var tile : schematic.tiles) {
            var block = catalog.find(tile.block).orElse(null);
            int size = block == null ? 1 : block.size();
            var center = view.applyHalf(2 * tile.x + (block == null ? 0 : block.centerOffsetX2()),
                2 * tile.y + (block == null ? 0 : block.centerOffsetY2()));
            left = Math.min(left, center.x() - size);
            bottom = Math.min(bottom, center.y() - size);
            right = Math.max(right, center.x() + size);
            top = Math.max(top, center.y() + size);
            if (storage == null && isStorage(block)) storage = center;
        }
        if (storage == null) return -1;
        // Break equal distances by the fewest counterclockwise turns: BL, TL, TR, BR.
        boolean onRight = right - storage.x() < storage.x() - left;
        if (!onRight) return top - storage.y() < storage.y() - bottom ? 1 : 0;
        return top - storage.y() <= storage.y() - bottom ? 2 : 3;
    }
}
