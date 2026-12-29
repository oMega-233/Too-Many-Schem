package io.github.schematiclibrary.mod.edit;

import arc.math.Angles;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import arc.struct.Seq;
import io.github.mindustrysim.MschSchematic;
import mindustry.Vars;
import mindustry.ctype.ContentType;
import mindustry.entities.units.BuildPlan;
import mindustry.input.Placement;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.LightBlock;
import mindustry.world.blocks.power.PowerNode;

import java.util.*;
import java.util.function.BiPredicate;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;

/** Plans a detached stroke used both for the ghost and for a single atomic draft revision. */
final class DraftPlacement {
    record Options(boolean diagonal, boolean pathfinding, boolean autoReplace, boolean forceFacing, int rotation) {}
    // InputHandler keeps the final line direction before replacing any belts with bridges.
    record Stroke(List<Piece> pieces, BitSet blocked, int facing) {
        boolean valid() { return !pieces.isEmpty() && blocked.isEmpty(); }
    }

    private final SchematicDraft draft;
    private final Block selected;
    private final Options options;
    private final boolean diagonal;
    private final Block junction, bridge;

    DraftPlacement(SchematicDraft draft, Block selected, Options options) {
        this.draft = draft;
        this.selected = selected;
        this.options = options;
        diagonal = options.diagonal != selected.swapDiagonalPlacement;
        if (selected instanceof Conveyor conveyor) {
            junction = conveyor.junctionReplacement;
            bridge = conveyor.bridgeReplacement;
        } else if (selected instanceof Duct duct) {
            junction = duct.junctionReplacement;
            bridge = duct.bridgeReplacement;
        } else if (selected instanceof Conduit conduit) {
            junction = conduit.junctionReplacement;
            bridge = conduit.rotBridgeReplacement instanceof DirectionBridge
                ? conduit.rotBridgeReplacement : conduit.bridgeReplacement;
        } else {
            junction = bridge = null;
        }
    }

    Stroke plan(int x, int y, int endX, int endY) {
        if (Math.abs(x-endX) >= 128 || Math.abs(y-endY) >= 128) return new Stroke(List.of(), new BitSet(), options.rotation);
        var line = line(x, y, endX, endY);
        var path = line.plans();
        var plans = new ArrayList<Piece>(path.size);
        boolean[] walkable = new boolean[path.size], endpoints = new boolean[path.size];
        BitSet blocked = new BitSet();
        for (int i = 0; i < path.size; i++) {
            BuildPlan p = path.get(i);
            Piece old = draft.at(p.x, p.y);
            // The host's getReplacement implementations require a real Tile.build and rotation.
            boolean crossing = options.autoReplace && old != null && transportObstacle(block(old)) &&
                (old.rotation() & 1) != (p.rotation & 1) && crosses(path, i, p.rotation);
            // Duct bridges avoid all three belt types, but a duct junction only replaces another duct.
            boolean useJunction = crossing && junction != null && (!(selected instanceof Duct) || block(old) instanceof Duct);
            Block type = useJunction ? junction : selected;
            boolean allowed = fits(p.x, p.y, type) && (!crossing || junction != null);
            int rotation = useJunction ? type.planRotation(p.rotation) : p.rotation;
            Piece plan = new Piece(-1, NativeLayout.shape(type), p.x, p.y, rotation, 0, null);
            if (allowed && old != null) {
                plan = replace(old, plan, type);
                // Do not erase a saved configuration as a side effect of dragging through it.
                if (i > 0 && i+1 < path.size && old.config() != null && plan.config() == null) allowed = false;
            }
            if (p.config instanceof Point2 link) plan = plan.withConfig(7, MschSchematic.point(link.x, link.y));
            walkable[i] = allowed;
            if (!allowed) blocked.set(i);
            // A bridge may replace a belt on this line, never a configured machine or a junction.
            endpoints[i] = allowed && !crossing && (old == null || old.config() == null &&
                transportObstacle(block(old)) && bridge != null && bridge.canReplace(block(old)));
            plans.add(plan);
        }
        if (!blocked.isEmpty() && options.autoReplace && bridge != null && selected.size == 1 &&
            straight(path) && !Placement.isSidePlace(path)) {
            var connected = BridgeLine.connect(plans, walkable, endpoints, selected, bridge);
            if (!connected.isEmpty()) return new Stroke(connected, new BitSet(), line.facing());
        }
        return new Stroke(plans, blocked, line.facing());
    }

    private static boolean crosses(Seq<BuildPlan> path, int i, int facing) {
        if (i == 0 || i+1 == path.size) return false;
        var before = path.get(i-1);
        var after = path.get(i+1);
        return (facing & 1) == 0 ? Math.abs(after.x-before.x) == 2 : Math.abs(after.y-before.y) == 2;
    }

    private boolean transportObstacle(Block other) {
        return selected instanceof Conveyor && other instanceof Conveyor
            || selected instanceof Duct && (other instanceof Duct || other instanceof Conveyor || other instanceof StackConveyor)
            || selected instanceof Conduit && other instanceof Conduit;
    }

    private static boolean straight(Seq<BuildPlan> path) {
        if (path.size < 3) return false;
        var a = path.first();
        var b = path.peek();
        return Math.abs(a.x-b.x) + Math.abs(a.y-b.y) == path.size-1 && (a.x == b.x || a.y == b.y);
    }

    private record Line(Seq<BuildPlan> plans, int facing) {}

    /** InputHandler.iterateLine reads the player's mouse, chain and world. Use its coordinate-only
     * operations here and consume each pooled point before another call to Placement. */
    private Line line(int x, int y, int endX, int endY) {
        var path = path(x, y, endX, endY);
        int endRotation = -1;
        Piece end = draft.at(endX, endY);
        if (path.size() > 1 && chained(end)) {
            var before = path.get(path.size()-2);
            if (!chained(draft.at(before.x, before.y))) endRotation = end.rotation();
        }
        var spacing = spacing();
        if (spacing != null) path = PlacementPath.spaced(path, p -> fits(p.x, p.y, selected), spacing);
        var plans = new Seq<BuildPlan>(path.size());
        int base = x == endX && y == endY ? options.rotation : (int)((Angles.angle(x, y, endX, endY)+45)/90f) % 4;
        int facing = options.rotation;
        Rect previous = new Rect(), current = new Rect();
        for (int i = 0; i < path.size(); i++) {
            var point = path.get(i);
            selected.bounds(point.x, point.y, current);
            if (!plans.isEmpty() && current.overlaps(previous)) continue;
            // Rotation follows the next raw point, even when its footprint will be skipped.
            if (!selected.ignoreLineRotation && (!options.forceFacing || diagonal)) {
                int next = facing(path, i, base, endRotation);
                if (next != -1) facing = next;
            }
            plans.add(new BuildPlan(point.x, point.y, facing, selected));
            previous.set(current);
        }
        if (options.autoReplace && selected instanceof ItemBridge b) {
            if (b.isVanilla()) {
                b.handlePlacementLine(plans);
            } else {
                // Keep custom bridge geometry, but do not run arbitrary placement callbacks.
                for (int i = 0; i+1 < plans.size; i++) {
                    var a = plans.get(i);
                    var next = plans.get(i+1);
                    if (b.positionsValid(a.x, a.y, next.x, next.y)) a.config = new Point2(next.x-a.x, next.y-a.y);
                }
            }
        }
        return new Line(plans, facing);
    }

    private List<Point2> path(int x, int y, int endX, int endY) {
        boolean route = diagonal && selected.allowDiagonal;
        if (route && selected.conveyorPlacement) {
            var upgrade = chain(x, y, endX, endY);
            if (!upgrade.isEmpty()) return upgrade;
        }
        return PlacementPath.between(x, y, endX, endY, selected.size, selected.allowRectanglePlacement,
            route, selected.conveyorPlacement && selected.size == 1 && options.pathfinding,
            p -> {
                Piece existing = draft.at(p.x, p.y);
                // An automatically chosen detour must not consume another building's configuration.
                return (existing == null || existing.config() == null || block(existing) == selected) && fits(p.x, p.y, selected);
            });
    }

    private BiPredicate<Point2, Point2> spacing() {
        if (selected instanceof PowerNode node) {
            // Relative coordinates keep panning past the signed Tile boundary lossless.
            var origin = new Tile(0, 0);
            var delta = new Tile(0, 0);
            return (a, b) -> {
                delta.x = (short)(b.x-a.x);
                delta.y = (short)(b.y-a.y);
                return node.overlaps(origin, delta);
            };
        }
        if (selected instanceof LightBlock light) {
            float radius = light.radius * .7f / Vars.tilesize;
            return (a, b) -> a.dst2(b) <= radius * radius * 3;
        }
        if (selected instanceof ItemBridge || selected instanceof DirectionBridge || selected instanceof BeamNode && !diagonal) {
            float range = Connections.range(selected) + (selected instanceof BeamNode ? selected.size - 1 : 0);
            return (a, b) -> Math.max(Math.abs(a.x-b.x), Math.abs(a.y-b.y)) <= range;
        }
        return null;
    }

    /** Follow an existing simple belt or pipe run when both ends are selected for upgrade. */
    private List<Point2> chain(int x, int y, int endX, int endY) {
        if (!chainCell(draft.at(x,y)) || !chainCell(draft.at(endX,endY))) return List.of();
        var result = new ArrayList<Point2>();
        var seen = new HashSet<Integer>();
        Piece current = draft.at(x, y);
        while (chainCell(current) && seen.add(current.id())) {
            result.add(new Point2(current.x(), current.y()));
            if (current.x() == endX && current.y() == endY) return result;
            current = draft.at(current.x() + Geometry.d4x(current.rotation()), current.y() + Geometry.d4y(current.rotation()));
        }
        return List.of();
    }

    private boolean chainCell(Piece piece) {
        return chained(piece) && selected.canReplace(block(piece));
    }

    private static boolean chained(Piece piece) {
        if (piece == null) return false;
        var other = block(piece);
        return other instanceof Conveyor || other instanceof Conduit;
    }

    private int facing(List<Point2> path, int i, int base, int endRotation) {
        Point2 p = path.get(i);
        if (i+1 < path.size()) {
            var next = path.get(i+1);
            return Tile.relativeTo(p.x, p.y, next.x, next.y);
        }
        if (endRotation != -1) return endRotation;
        if (i == 0) return base;
        Point2 previous = path.get(i-1);
        return selected.conveyorPlacement ? Tile.relativeTo(previous.x, previous.y, p.x, p.y) : base;
    }

    private boolean fits(int x, int y, Block type) {
        Piece old = draft.at(x, y);
        if (old != null) {
            return old.x() == x && old.y() == y && old.shape().size() == type.size &&
                (block(old) == type || type.canReplace(block(old)));
        }
        if (type.size == 1) return true;
        int offset = (type.size-1)/2;
        for (int dx = 0; dx < type.size; dx++) for (int dy = 0; dy < type.size; dy++) {
            if (draft.at(x-offset+dx, y-offset+dy) != null) return false;
        }
        return true;
    }

    private static Piece replace(Piece old, Piece candidate, Block target) {
        if (block(old) == target) {
            return old.at(old.id(), old.x(), old.y(), target.rotate ? candidate.rotation() : old.rotation());
        }
        boolean carry = old.config() instanceof MschSchematic.ContentRef ref &&
                (ref.type == ContentType.item.ordinal() && target.configurations.containsKey(Item.class) ||
                 ref.type == ContentType.liquid.ordinal() && target.configurations.containsKey(Liquid.class))
            || old.type() == 7 && target.configurations.containsKey(Point2.class)
            || old.type() == 8 && target.configurations.containsKey(Point2[].class)
            || old.config() != null && target.configurations.containsKey(old.config().getClass());
        return new Piece(old.id(), candidate.shape(), old.x(), old.y(), target.planRotation(old.rotation()),
            carry ? old.type() : 0, carry ? old.config() : null);
    }
}
