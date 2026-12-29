package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Reusable footprint index. Build once per source schematic; picking is constant-time at any D4 orientation. */
public final class SchematicHitTest {
    public record Hit(MschSchematic schematic, int sourceIndex, Transform transform) {
        public MschSchematic.Tile tile() { return schematic.tiles.get(sourceIndex); }
    }

    /** Processor-relative distance to the actual building centre, in half tiles. */
    public record LogicTarget(int sourceIndex, Transform.Point offset) { }

    private final MschSchematic schematic;
    private final BlockCatalog catalog;
    private final Map<Long, Integer> footprints = new HashMap<>();

    public SchematicHitTest(MschSchematic schematic, BlockCatalog catalog) {
        this.schematic = schematic;
        this.catalog = catalog;
        for (int index = 0; index < schematic.tiles.size(); index++) {
            MschSchematic.Tile tile = schematic.tiles.get(index);
            int size = catalog.find(tile.block).map(BlockCatalog.Block::size).orElse(1);
            int offset = -((size - 1) / 2);
            for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
                footprints.put(position(tile.x + offset + x, tile.y + offset + y), index);
            }
        }
    }

    /** Resolve the saved cell before grouping tiled displays or normalizing links for comparison. */
    public Optional<LogicTarget> logicTarget(MschSchematic.Tile processor, MschSchematic.LogicLink link) {
        Integer index = footprints.get(position(processor.x + link.relativeX, processor.y + link.relativeY));
        if (index == null) return Optional.empty();
        var tile = schematic.tiles.get(index);
        var target = catalog.find(tile.block).orElse(null);
        if (target == null) return Optional.empty();
        var source = catalog.require(processor.block);
        int dx = 2 * (tile.x - processor.x) + target.centerOffsetX2() - source.centerOffsetX2();
        int dy = 2 * (tile.y - processor.y) + target.centerOffsetY2() - source.centerOffsetY2();
        double range = 2d * source.logicRange() + target.size();
        if (!source.privileged() && (target.privileged() || (double)dx * dx + (double)dy * dy >= range * range))
            return Optional.empty();
        return Optional.of(new LogicTarget(index, new Transform.Point(dx, dy)));
    }

    /** Display-world coordinates use tile centres, before the viewport's screen projection. */
    public Optional<Hit> pick(Transform transform, double worldX, double worldY) {
        double x = worldX - transform.dx2() * .5d;
        double y = worldY - transform.dy2() * .5d;
        double sourceX = switch (transform.quarterTurns()) {
            case 0 -> x; case 1 -> y; case 2 -> -x; default -> -y;
        };
        double sourceY = switch (transform.quarterTurns()) {
            case 0 -> y; case 1 -> -x; case 2 -> -y; default -> x;
        };
        if (transform.mirrored()) sourceX = -sourceX;
        Integer index = footprints.get(position((int)Math.floor(sourceX + .5d), (int)Math.floor(sourceY + .5d)));
        return index == null ? Optional.empty() : Optional.of(new Hit(schematic, index, transform));
    }

    private static long position(int x, int y) { return ((long)x << 32) ^ (y & 0xffffffffL); }
}
