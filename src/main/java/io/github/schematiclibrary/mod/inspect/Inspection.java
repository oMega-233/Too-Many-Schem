package io.github.schematiclibrary.mod.inspect;

import arc.graphics.Texture;
import arc.graphics.g2d.Font;
import arc.scene.ui.Dialog;
import arc.util.Align;
import io.github.mindustrysim.MschSchematic;
import mindustry.Vars;
import mindustry.core.Renderer;
import mindustry.game.Schematic;
import mindustry.game.Schematic.Stile;
import mindustry.graphics.Drawf;
import mindustry.graphics.Lod;
import mindustry.graphics.Pal;
import mindustry.ui.Fonts;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.MessageBlock;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Shared large-preview overlays. Coordinates are local to the transformed schematic.
 * Only a read-only inspector needs to map the hit back to its original source tile. */
public final class Inspection {
    private final Schematic schematic;
    private final Function<Stile, Dialog> openDialog;
    private final Consumer<Stile> reviewMessage;
    private final Stile[] cells;
    private final BridgeArcs arcs;
    private Stile focused, pinned;
    private Dialog popup;
    private List<MschSchematic.LogicLink> links = List.of();

    public Inspection(Schematic schematic) {
        this(schematic, tile -> null, null);
    }

    public Inspection(Schematic schematic, Function<Stile, Dialog> openDialog, Consumer<Stile> reviewMessage) {
        this.schematic = schematic;
        this.openDialog = openDialog;
        this.reviewMessage = reviewMessage;
        cells = new Stile[schematic.width * schematic.height];
        for (var tile : schematic.tiles) {
            int size = tile.block.size, offset = (size - 1)/2;
            for (int x = tile.x-offset; x < tile.x-offset+size; x++) {
                for (int y = tile.y-offset; y < tile.y-offset+size; y++) {
                    if (inside(x,y)) cells[x + y*schematic.width] = tile;
                }
            }
        }
        arcs = new BridgeArcs(schematic);
    }

    public static boolean hasBridges(Schematic schematic) {
        return schematic.tiles.contains(t -> t.block instanceof ItemBridge || t.block instanceof DirectionBridge);
    }

    /** Only called on the render thread with a private preview cache key. DirectionBridge
     * uses a separate arrow alpha. Restore both before any other preview or world draw. */
    public static Texture texture(Schematic schematic) {
        if (!hasBridges(schematic)) return Vars.schematics.getPreview(schematic);
        float opacity = Renderer.bridgeOpacity, arrows = Lod.alpha1;
        try {
            Renderer.bridgeOpacity = Lod.alpha1 = 0;
            return Vars.schematics.getPreview(schematic);
        } finally {
            Renderer.bridgeOpacity = opacity;
            Lod.alpha1 = arrows;
        }
    }

    private boolean inside(int x, int y) {
        return x >= 0 && y >= 0 && x < schematic.width && y < schematic.height;
    }

    public Stile at(int x, int y) {
        return inside(x,y) ? cells[x + y*schematic.width] : null;
    }

    public boolean inspectable(int x, int y) {
        var tile = at(x,y);
        return tile != null && (tile.block instanceof LogicBlock || tile.block instanceof MessageBlock);
    }

    public boolean open(int x, int y) {
        if (!inspectable(x, y)) return false;
        close();
        pinned = at(x,y);
        popup = openDialog.apply(pinned);
        return true;
    }

    public void close() {
        if (popup != null) popup.remove();
        popup = null;
        pinned = null;
    }

    public void draw(float ox, float oy, float scale, int hoverX, int hoverY, boolean showAll) {
        arcs.draw(ox, oy, scale, hoverX, hoverY, showAll);
        var hovered = at(hoverX, hoverY);
        if (hovered != null && hovered.block instanceof MessageBlock) {
            var tile = hovered;
            if (reviewMessage == null) MessageHover.draw(tile.config, ox+(tile.x+.5f)*scale, oy+(tile.y+.5f)*scale, scale);
            else reviewMessage.accept(tile);
        }
        var tile = hovered != null && hovered.block instanceof LogicBlock ? hovered
            : popup != null && popup.isShown() ? pinned : null;
        if (tile != null && tile.block instanceof LogicBlock) {
            if (tile != focused) {
                focused = tile;
                links = List.of();
                if (tile.config instanceof byte[] bytes) {
                    try {
                        links = MschSchematic.readLogicConfig(bytes).links;
                    } catch (IOException ignored) {
                        // The text inspector reports the decode failure on click.
                    }
                }
            }
            for (var link : links) {
                var target = at(tile.x+link.relativeX, tile.y+link.relativeY);
                if (target == null) continue;
                float offset = .5f + target.block.offset / Vars.tilesize;
                float x = ox+(target.x+offset)*scale, y = oy+(target.y+offset)*scale;
                float radius = (target.block.size*.5f+.25f)*scale;
                float unit = scale / Vars.tilesize;
                Drawf.square(x, y, radius-unit, 45, Pal.place, Pal.gray, unit);
                drawLinkName(Fonts.outline, link.name, x, y, radius);
            }
        }
    }

    static void drawLinkName(Font font, String name, float x, float y, float radius) {
        // Font.draw only interprets horizontal alignment. Align.bottom would right-align the run.
        font.draw(name, x, y + radius + 6, Pal.accent, 1f, false, Align.center);
    }
}
