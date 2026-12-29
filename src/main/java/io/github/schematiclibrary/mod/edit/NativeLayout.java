package io.github.schematiclibrary.mod.edit;

import arc.math.geom.Point2;
import arc.struct.StringMap;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.ContentRef;
import mindustry.Vars;
import mindustry.ctype.ContentType;
import mindustry.ctype.MappableContent;
import mindustry.game.Schematic;
import mindustry.game.Schematics;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.logic.LogicBlock;

import java.io.*;
import java.util.Objects;

/** Host decoder and content lookup are confined to the game thread. Native previews are disposable views. */
final class NativeLayout {
    static Piece.Shape shape(Block block) {
        return new Piece.Shape(block.name, block.size, !block.rotate && block.lockRotation, block.invertFlip,
            block instanceof LogicBlock, block instanceof ItemBridge);
    }

    static Block block(Piece p) {
        return Vars.content.block(p.shape().name());
    }

    static String name(ContentRef ref) {
        var content = Vars.content.getByID(ContentType.all[ref.type], ref.id);
        return content instanceof MappableContent mapped ? mapped.name : null;
    }

    static MschSchematic snapshot(Schematic schematic) throws IOException {
        var copy = new Schematic(schematic.tiles, new StringMap(), schematic.width, schematic.height);
        copy.tags.putAll(schematic.tags);
        copy.labels.addAll(schematic.labels);
        var bytes = new ByteArrayOutputStream();
        Schematics.write(copy, bytes);
        return MschSchematic.read(bytes.toByteArray());
    }

    static Schematic decode(byte[] bytes) throws IOException {
        return Schematics.read(new ByteArrayInputStream(bytes));
    }

    static void verify(byte[] bytes, SchematicDraft draft) throws IOException {
        var raw = MschSchematic.read(bytes);
        var host = decode(bytes);
        var pieces = draft.state().pieces();
        var bounds = draft.bounds();
        var bindings = new ContentBindings(draft.state(), NativeLayout::name);
        if (!raw.tags.equals(draft.state().tags()) || raw.width != bounds.width() || raw.height != bounds.height()
            || host.width != raw.width || host.height != raw.height) {
            throw new IOException("Metadata or dimensions changed / 元数据或尺寸不一致");
        }
        if (host.tiles.size != pieces.size() || raw.tiles.size() != pieces.size()) {
            throw new IOException("Missing blocks / 缺少方块");
        }
        for (int i = 0; i < pieces.size(); i++) {
            var tile = raw.tiles.get(i);
            Piece p = pieces.get(i);
            var actual = host.tiles.get(i);
            if (!tile.block.equals(p.shape().name()) || tile.x != p.x()-bounds.left() || tile.y != p.y()-bounds.bottom()
                || tile.rotation != p.rotation() || !Piece.sameValue(p.config(), tile.config)
                || !tile.block.equals(actual.block.name) || tile.x != actual.x || tile.y != actual.y ||
                tile.rotation != (actual.rotation & 3) || tile.configType != p.type() ||
                !resolved(bindings, tile.configType, tile.config, actual.config)) {
                throw new IOException("Unresolved block or config / 方块或配置缺失 · " + p.shape().name() + " @ " + p.x() + ", " + p.y());
            }
        }
    }

    private static boolean resolved(ContentBindings bindings, int type, Object value, Object actual) {
        if (actual == null || value == null) return actual == value;
        if (value instanceof ContentRef ref) {
            String expected = bindings.name(ref);
            return actual instanceof MappableContent content && content.name.equals(expected);
        }
        if (type == 7 && value instanceof MschSchematic.Point p) {
            return actual instanceof Point2 point && point.x == p.x && point.y == p.y;
        }
        if (type == 8 || type == 22) {
            Object[] array = (Object[])value;
            if (!(actual instanceof Object[] host) || array.length != host.length) return false;
            for (int i = 0; i < array.length; i++) {
                if (array[i] instanceof MschSchematic.TypedValue nested) {
                    if (!resolved(bindings, nested.type, nested.value, host[i])) return false;
                } else if (!resolved(bindings, 7, array[i], host[i])) return false;
            }
        }
        // Other nontrivial TypeIO values have host-only representations. The raw round trip
        // above checks their data without substituting the native object for the saved value.
        return switch (type) {
            case 1, 2, 3, 4, 10, 11, 14, 16, 21 -> Objects.deepEquals(value, actual);
            default -> true;
        };
    }
}
