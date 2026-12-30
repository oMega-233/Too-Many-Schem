package io.github.schematiclibrary.mod.edit;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.ContentMappings;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.ctype.MappableContent;

import java.io.IOException;
import java.util.*;

/** Capture the installed shapes on the game thread. All operations then work on private drafts. */
public final class BatchLayouts {
    public enum Corner {
        BOTTOM_LEFT(0), BOTTOM_RIGHT(1), TOP_LEFT(3), TOP_RIGHT(2);

        final int turnsFromBottomLeft;
        Corner(int turns) { turnsFromBottomLeft = turns; }
    }

    public enum LongSide { KEEP, HORIZONTAL, VERTICAL }

    private final BlockCatalog catalog;
    private final Map<String, Piece.Shape> shapes = new HashMap<>();
    private final Map<Integer, Set<String>> names = new HashMap<>();

    private BatchLayouts(BlockCatalog catalog) {
        this.catalog = catalog;
        for (var block : Vars.content.blocks()) {
            var known = catalog.find(block.name).orElse(null);
            if (known != null && known.size() == block.size) shapes.put(block.name, NativeLayout.shape(block));
        }
        Vars.content.each(content -> {
            if (content instanceof MappableContent named) {
                names.computeIfAbsent(content.getContentType().ordinal(), key -> new HashSet<>()).add(named.name);
            }
        });
    }

    public static BatchLayouts capture(BlockCatalog catalog) {
        return new BatchLayouts(catalog);
    }

    /** Rotate first. A diagonal reflection swaps the axes without moving the chosen corner. */
    public byte[] rotate(SchematicInput file, Corner corner, LongSide side) throws IOException {
        var layout = file.schematic().orElseThrow(() -> new IOException("Unreadable schematic"));
        // Put the requested corner at bottom left before comparing distances, including ties.
        var view = new Transform((4 - corner.turnsFromBottomLeft) % 4, false);
        int turns = StorageRotation.toBottomLeft(layout, view, catalog);
        if (turns < 0) return null;
        var orientation = new Transform(turns, false);
        boolean horizontal = turns % 2 == 0 ? layout.width > layout.height : layout.height > layout.width;
        if (side != LongSide.KEEP && layout.width != layout.height && horizontal != (side == LongSide.HORIZONTAL)) {
            orientation = orientation.then(new Transform(corner.turnsFromBottomLeft % 2 == 0 ? 3 : 1, true));
        }
        if (orientation.quarterTurns() == 0 && !orientation.mirrored()) return null;

        var draft = draft(file, layout);
        boolean swap = orientation.quarterTurns() % 2 != 0;
        int width = swap ? layout.height : layout.width;
        int height = swap ? layout.width : layout.height;
        // Use the full frame, not the occupied bounds, to retain intentional empty margins.
        var center = orientation.applyHalf(layout.width - 1, layout.height - 1);
        var next = SchematicDraft.orient(draft.state(), orientation, width - 1 - center.x(), height - 1 - center.y());
        draft.apply(next.pieces(), next.tags());
        return draft.dirty() || width != layout.width ? encode(draft, width, height) : null;
    }

    /** Match the editor's erase gesture. Surviving configs retain their original external coordinates. */
    public byte[] erase(SchematicInput file, Set<String> blockNames) throws IOException {
        var layout = file.schematic().orElseThrow(() -> new IOException("Unreadable schematic"));
        var ids = new HashSet<Integer>();
        for (int i = 0; i < layout.tiles.size(); i++) {
            if (blockNames.contains(layout.tiles.get(i).block)) ids.add(i);
        }
        if (ids.isEmpty()) return null;
        if (ids.size() == layout.tiles.size()) throw new IOException("Cannot erase every building");
        var draft = draft(file, layout);
        draft.erase(ids);
        return encode(draft, layout.width, layout.height);
    }

    private SchematicDraft draft(SchematicInput file, MschSchematic layout) throws IOException {
        if (file.formatVersion() != MschSchematic.CURRENT_VERSION || layout.width > 128 || layout.height > 128) {
            throw new IOException("Unsupported schematic version or size");
        }
        if (layout.tags.containsKey("contentMap") && !ContentMappings.allMapped(layout,
            (ref, name) -> names.getOrDefault(ref.type, Set.of()).contains(name))) {
            throw new IOException("Missing or invalid content bindings");
        }
        for (var tile : layout.tiles) {
            if (!shapes.containsKey(tile.block)) throw new IOException("Unknown block: " + tile.block);
        }
        try {
            var draft = new SchematicDraft(layout, shapes::get);
            var box = draft.bounds();
            if (box.left() < 0 || box.bottom() < 0 || box.right() >= layout.width || box.top() >= layout.height) {
                throw new IOException("Building outside schematic bounds");
            }
            return draft;
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid);
        }
    }

    private static byte[] encode(SchematicDraft draft, int width, int height) throws IOException {
        return draft.encode(false, new SchematicDraft.Bounds(0, 0, width - 1, height - 1));
    }
}
