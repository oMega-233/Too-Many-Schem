package io.github.schematiclibrary.mod.edit;

import arc.struct.Seq;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.ContentRef;
import io.github.mindustrysim.MschSchematic.LogicConfig;
import io.github.mindustrysim.MschSchematic.LogicLink;
import io.github.mindustrysim.MschSchematic.Point;
import io.github.mindustrysim.MschSchematic.Tile;
import io.github.schematiclibrary.compare.Transform;
import mindustry.world.blocks.logic.LogicBlock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;

/** Session-local building identity and immutable saved values. Config arrays are read-only. */
record Piece(int id, Shape shape, int x, int y, int rotation, int type, Object config, Transform orientation) {
    Piece(int id, Shape shape, int x, int y, int rotation, int type, Object config) {
        this(id, shape, x, y, rotation, type, config, new Transform(0, false));
    }

    record Shape(String name, int size, boolean lockRotation, boolean invertFlip, boolean processor, boolean bridge) {
        Shape(String name, int size, boolean lockRotation, boolean invertFlip, boolean processor) {
            this(name, size, lockRotation, invertFlip, processor, false);
        }
    }

    int offset() { return shape.size % 2 == 0 ? 1 : 0; }
    int left() { return x - (shape.size - 1) / 2; }
    int bottom() { return y - (shape.size - 1) / 2; }
    int right() { return left() + shape.size - 1; }
    int top() { return bottom() + shape.size - 1; }
    float centerX() { return x + offset() * 0.5f; }
    float centerY() { return y + offset() * 0.5f; }

    Tile toTile(int originX, int originY) {
        return MschSchematic.tile(shape.name, x - originX, y - originY, config, type, rotation);
    }

    Piece withConfig(int newType, Object value) {
        return newType == type && sameValue(config, value)
            ? this : new Piece(id, shape, x, y, rotation, newType, value, orientation);
    }

    static boolean sameValue(Object a, Object b) {
        return sameValue(a, b, (u, v) -> u.id == v.id);
    }

    static boolean sameValue(Object a, Object b, BiPredicate<ContentRef, ContentRef> sameContent) {
        if (a instanceof Point u && b instanceof Point v) return u.x == v.x && u.y == v.y;
        if (a instanceof ContentRef u && b instanceof ContentRef v) {
            return u.type == v.type && sameContent.test(u, v);
        }
        if (a instanceof MschSchematic.TypedValue u && b instanceof MschSchematic.TypedValue v) {
            return u.type == v.type && sameValue(u.value, v.value, sameContent);
        }
        if (a instanceof Object[] left && b instanceof Object[] right) {
            if (left.length != right.length) return false;
            for (int i = 0; i < left.length; i++) if (!sameValue(left[i], right[i], sameContent)) return false;
            return true;
        }
        return Objects.deepEquals(a, b);
    }

    Piece at(int newId, int nx, int ny, int facing) {
        return new Piece(newId, shape, nx, ny, facing, type, config, orientation);
    }

    Piece oriented(Transform transform) {
        return new Piece(id, shape, x, y, rotation, type, config, orientation.then(transform));
    }

    LogicConfig logic() throws IOException {
        return MschSchematic.readLogicConfig((byte[]) config);
    }

    Piece program(String code, List<LogicLink> links) throws IOException {
        byte[] source = code.getBytes(StandardCharsets.UTF_8);
        if (source.length > 1024 * 100) throw new IOException("Logic source is too large: " + source.length + " bytes");
        var nativeLinks = new Seq<LogicBlock.LogicLink>(links.size());
        for (var link : links) {
            // LogicBlock writes modified UTF-8 but reads at most 64 bytes as standard UTF-8.
            // NUL and surrogate code units would change even if DataInput.readUTF round-trips.
            String name = link.name;
            if (name == null || name.getBytes(StandardCharsets.UTF_8).length > 64 ||
                name.chars().anyMatch(c -> c == 0 || Character.isSurrogate((char)c))) {
                throw new IOException("Invalid processor link name / 处理器连接名称无效");
            }
            nativeLinks.add(new LogicBlock.LogicLink(link.relativeX, link.relativeY, name, false));
        }
        byte[] bytes = LogicBlock.compress(source, nativeLinks);
        LogicConfig roundTrip = MschSchematic.readLogicConfig(bytes);
        if (!roundTrip.code.equals(code) || roundTrip.links.size() != links.size()) {
            throw new IOException("Invalid processor configuration");
        }
        for (int i = 0; i < links.size(); i++) {
            LogicLink expected = links.get(i), actual = roundTrip.links.get(i);
            if (!actual.name.equals(expected.name) || actual.relativeX != expected.relativeX || actual.relativeY != expected.relativeY) {
                throw new IOException("Invalid processor link " + expected.name);
            }
        }
        return withConfig(14, bytes);
    }

    interface MapPoint { Point apply(int x, int y); }

    // ItemBridgeBuild.config() converts link = -1 to (-1 - tile.x, -1 - tile.y).
    // Such a point stays off-axis even in a rotated schematic. Preserve it verbatim.
    boolean hasEndpoint() {
        return type == 7 && config instanceof Point p && (!shape.bridge || p.x == 0 || p.y == 0);
    }

    Piece mapLinks(MapPoint transform) throws IOException {
        if (hasEndpoint()) {
            var p = (Point)config;
            return withConfig(type, transform.apply(p.x, p.y));
        }
        if (config instanceof Point[] points) {
            Point[] mapped = new Point[points.length];
            for (int i = 0; i < mapped.length; i++) {
                mapped[i] = transform.apply(points[i].x, points[i].y);
                checkShort(mapped[i]);
            }
            return withConfig(type, mapped);
        }
        if (shape.processor && config instanceof byte[]) {
            LogicConfig logic = logic();
            List<LogicLink> mapped = new ArrayList<>();
            boolean changed = false;
            for (LogicLink link : logic.links) {
                Point p = transform.apply(link.relativeX, link.relativeY);
                checkShort(p);
                changed |= p.x != link.relativeX || p.y != link.relativeY;
                mapped.add(MschSchematic.logicLink(link.name, p.x, p.y));
            }
            if (changed) return program(logic.code, mapped);
        }
        return this;
    }

    private static void checkShort(Point p) throws IOException {
        if ((short)p.x != p.x || (short)p.y != p.y) throw new IOException("Link exceeds MSCH range");
    }
}
