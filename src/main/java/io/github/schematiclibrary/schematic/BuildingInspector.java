package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Read-only configuration inspection, independent of Swing and comparison rules. */
public final class BuildingInspector {
    public enum Kind { MESSAGE, PROCESSOR }
    public record Link(String name, int relativeX, int relativeY, int targetX, int targetY,
                       int targetIndex, String targetBlock) { }
    public record Inspection(int sourceIndex, Kind kind, String content, List<Link> links, String error) {
        public Inspection { links = List.copyOf(links); }
    }

    private BuildingInspector() { }

    /** Empty means this building has no supported content view; decode failures remain inspectable. */
    public static Optional<Inspection> inspect(MschSchematic schematic, BlockCatalog catalog, int index) {
        if (index < 0 || index >= schematic.tiles.size()) return Optional.empty();
        MschSchematic.Tile tile = schematic.tiles.get(index);
        BlockCatalog.ConfigKind config = catalog.find(tile.block).map(BlockCatalog.Block::configKind)
            .orElse(BlockCatalog.ConfigKind.UNKNOWN);
        Kind kind;
        if (config == BlockCatalog.ConfigKind.TEXT) kind = Kind.MESSAGE;
        else if (config == BlockCatalog.ConfigKind.LOGIC_PROGRAM) kind = Kind.PROCESSOR;
        else return Optional.empty();
        if (tile.config == null || tile.config instanceof Integer number && number == 0) {
            return Optional.of(new Inspection(index, kind, "", List.of(), ""));
        }
        if (kind == Kind.MESSAGE && tile.config instanceof String text) {
            return Optional.of(new Inspection(index, kind, text, List.of(), ""));
        }
        if (kind == Kind.PROCESSOR && tile.config instanceof byte[] bytes) {
            try {
                MschSchematic.LogicConfig logic = MschSchematic.readLogicConfig(bytes);
                return Optional.of(new Inspection(index, kind, logic.code, links(schematic, catalog, tile, logic), ""));
            } catch (IOException error) {
                return Optional.of(new Inspection(index, kind, "", List.of(), error.getMessage()));
            }
        }
        return Optional.of(new Inspection(index, kind, "", List.of(), "Unsupported configuration type"));
    }

    /** Resolve against all saved footprints, even when the review hides the other end. */
    public static List<Link> links(MschSchematic schematic, BlockCatalog catalog, MschSchematic.Tile tile,
                                   MschSchematic.LogicConfig logic) {
        SchematicHitTest targets = new SchematicHitTest(schematic, catalog);
        Transform identity = new Transform(0, false);
        List<Link> links = new ArrayList<>();
        for (MschSchematic.LogicLink link : logic.links) {
            int x = tile.x + link.relativeX, y = tile.y + link.relativeY;
            int target = targets.pick(identity, x, y).map(SchematicHitTest.Hit::sourceIndex).orElse(-1);
            links.add(new Link(link.name, link.relativeX, link.relativeY, x, y, target,
                target < 0 ? "" : schematic.tiles.get(target).block));
        }
        return links;
    }
}
