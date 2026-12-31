package io.github.schematiclibrary.mod.edit;

import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Intersector;
import arc.math.geom.Point2;
import arc.util.Tmp;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.LogicLink;
import io.github.mindustrysim.MschSchematic.Point;
import io.github.schematiclibrary.mod.inspect.BridgeLinks;
import mindustry.Vars;
import mindustry.world.Block;
import mindustry.world.blocks.defense.TargetDummy;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.payloads.PayloadMassDriver;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.units.Reconstructor;
import mindustry.world.blocks.units.UnitFactory;

import java.io.IOException;
import java.util.*;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** A snapshot of explicit endpoints and directional connections. Never resolves against the live world. */
final class Connections {
    record Link(Piece from, int x, int y, Piece to, boolean valid, String name) {}

    private final SchematicDraft draft;
    final List<Link> links = new ArrayList<>();
    private final Map<Integer, Link[]> rays = new HashMap<>();
    private final Map<Integer, List<Link>> outgoing = new HashMap<>(), incoming = new HashMap<>();

    Connections(SchematicDraft draft) {
        this.draft = draft;
        for (var p : draft.state().pieces()) {
            if (p.hasEndpoint() && p.config() instanceof Point point) add(p, point.x, point.y, "");
            if (p.config() instanceof Point[] points) for (var pt : points) add(p, pt.x, pt.y, "");
            if (p.shape().processor() && p.config() instanceof byte[]) {
                try {
                    for (var link : p.logic().links) add(p, link.relativeX, link.relativeY, link.name);
                } catch (IOException ignored) {
                    // The raw payload remains intact. Opening the processor reports the exact decode error.
                }
            }
            if (block(p) instanceof DirectionBridge b) {
                rays.put(p.id(), new Link[]{automatic(p, b, Geometry.d4[p.rotation()])});
            } else if (block(p) instanceof BeamNode b) {
                // Keep empty rays and match directions across turns and mirrors.
                var slots = new Link[4];
                for (int i = 0; i < 4; i++) slots[i] = automatic(p, b, Geometry.d4[p.orientation().applyRotation(i)]);
                rays.put(p.id(), slots);
            }
        }
    }

    private Link automatic(Piece p, Block source, Point2 dir) {
        int distance = linkDistance(source, p.x(), p.y(), dir, false, this::blockAt);
        return distance == 0 ? null : add(p, dir.x*distance, dir.y*distance, "auto");
    }

    private Block blockAt(int x, int y) {
        Piece target = draft.at(x, y);
        return target == null ? null : block(target);
    }

    interface BlockAt { Block get(int x, int y); }

    // DirectionBridgeBuild.findLink and BeamNodeBuild.updateDirections both use the active
    // world. Walk the same ray over either preview plans or the immutable draft instead.
    static int linkDistance(Block source, int x, int y, Point2 dir, boolean preview, BlockAt blocks) {
        boolean beam = source instanceof BeamNode;
        int offset = beam ? source.size/2 : 0;
        int end = offset + (int)range(source);
        for (int distance = offset+1; distance <= end; distance++) {
            Block target = blocks.get(x + dir.x*distance, y + dir.y*distance);
            if (target == null) continue;
            if (beam) {
                if (target.insulated) break;
                // BeamNode.drawPlace additionally highlights powered blocks with disconnected ports.
                if (target.hasPower && (preview || target.connectedPower) && !(target instanceof PowerNode)) return distance;
            } else if (target == source) return distance;
        }
        return 0;
    }

    private Link add(Piece p, int dx, int dy, String name) {
        Piece to = draft.at(p.x()+dx, p.y()+dy);
        Link link = new Link(p, p.x()+dx, p.y()+dy, to, to != null && eligible(p, to), name);
        links.add(link);
        outgoing.computeIfAbsent(p.id(), k -> new ArrayList<>()).add(link);
        if (to != null) incoming.computeIfAbsent(to.id(), k -> new ArrayList<>()).add(link);
        return link;
    }

    List<Link> out(Piece p) { return outgoing.getOrDefault(p.id(), List.of()); }
    List<Link> in(Piece p) { return incoming.getOrDefault(p.id(), List.of()); }

    List<Link> changedTargets(Connections previous) {
        var changed = new ArrayList<Link>();
        for (var entry : rays.entrySet()) {
            var before = previous.rays.get(entry.getKey());
            var after = entry.getValue();
            if (before == null || before.length != after.length) continue;
            for (int i = 0; i < after.length; i++) {
                Link old = before[i], now = after[i];
                if (old == null && now != null) changed.add(now);
                else if (old != null && now == null) changed.add(old);
                else if (old != null && !sameTarget(old, now)) changed.add(now);
            }
        }
        for (var entry : outgoing.entrySet()) {
            if (rays.containsKey(entry.getKey())) continue;
            var before = previous.outgoing.get(entry.getKey());
            var after = entry.getValue();
            // Explicit additions and removals are intentional configuration edits.
            if (before == null || before.size() != after.size()) continue;
            for (int i = 0; i < before.size(); i++) {
                var old = before.get(i);
                var now = after.get(i);
                if (!sameTarget(old, now)) changed.add(now);
            }
        }
        return changed;
    }

    private static boolean sameTarget(Link old, Link now) {
        if (old.to == null || now.to == null) return old.to == now.to;
        return old.to.id() == now.to.id() && old.to.shape().equals(now.to.shape()) && old.valid == now.valid;
    }

    Set<Link> trace(Piece root, boolean upstream) {
        Set<Link> result = new LinkedHashSet<>();
        Set<Integer> visited = new HashSet<>();
        Deque<Piece> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            Piece p = pending.pop();
            if (!visited.add(p.id())) continue;
            for (Link link : upstream ? in(p) : out(p)) {
                result.add(link);
                if (link.valid) pending.push(upstream ? link.from : link.to);
            }
        }
        return result;
    }

    static boolean automatic(Block b) { return b instanceof DirectionBridge || b instanceof BeamNode; }

    static float range(Block b) {
        if (b instanceof ItemBridge v) return v.range;
        if (b instanceof DirectionBridge v) return v.range;
        if (b instanceof BeamNode v) return v.range;
        if (b instanceof LogicBlock v) return v.range / Vars.tilesize;
        if (b instanceof PowerNode v) return v.laserRange;
        if (b instanceof MassDriver v) return v.range / Vars.tilesize;
        if (b instanceof PayloadMassDriver v) return v.range / Vars.tilesize;
        return 0;
    }

    static boolean eligible(Piece from, Piece to) {
        if (from == to) return false;
        Block b = block(from), target = block(to);
        if (b == null || target == null) return false;
        if (b instanceof ItemBridge v) {
            boolean reciprocal = to.config() instanceof Point back && to.x()+back.x == from.x() && to.y()+back.y == from.y();
            return BridgeLinks.valid(v, from.x(), from.y(), target, to.x(), to.y(), reciprocal);
        }
        if (automatic(b)) return true;
        float dx = from.centerX() - to.centerX(), dy = from.centerY() - to.centerY();
        if (b instanceof PowerNode n) {
            if (!target.hasPower || !target.connectedPower ||
                    n.sameBlockConnection && target != b) return false;
            return overlap(dx, dy, target.size, n.laserRange) ||
                target instanceof PowerNode other && overlap(dx, dy, b.size, other.laserRange);
        }
        // LogicBuild.validLink uses Position.within (strict). The driver tap handlers use dst <= range.
        if (b instanceof LogicBlock) return b.privileged || !target.privileged && Mathf.within(dx, dy, range(b) + target.size/2f);
        return (b instanceof PayloadMassDriver ? target instanceof PayloadMassDriver : b == target) &&
            Mathf.dst(dx, dy) <= range(b);
    }

    static boolean overlap(double dx, double dy, int size, float range) {
        // Arc Intersector.overlaps(Circle, Rect) excludes mere tangency.
        return Intersector.overlaps(Tmp.cr1.set(0, 0, range), Tmp.r1.setCentered((float)dx, (float)dy, size));
    }

    boolean candidate(Piece from, Piece to) {
        if (to == null || !eligible(from, to)) return false;
        if (block(from) instanceof PowerNode node) {
            var targets = powerLinks(from);
            return !targets.contains(to) && targets.size() < node.maxNodes && !full(to);
        }
        return !linked(from, to);
    }

    private boolean full(Piece p) {
        return block(p) instanceof PowerNode node && powerLinks(p).size() >= node.maxNodes;
    }

    enum Tap { KEEP, CLOSE, SWITCH }

    // InputHandler.tileTapped delegates to the selected building first. Only SWITCH
    // passes the tap through to the target. No draft operation sends a configure RPC.
    Tap tap(Piece from, Piece to) throws IOException {
        Block source = block(from);
        if (from == to) {
            if (source instanceof PowerNode node) {
                if (powerLinks(from).isEmpty()) setPower(from, new PowerSelection(draft, this).potential(from, node));
                else clear(from);
            } else if (source instanceof MassDriver || source instanceof PayloadMassDriver) {
                if (!out(from).isEmpty()) {
                    clear(from);
                    return Tap.KEEP;
                }
            } else if (source.clearOnDoubleTap) {
                // UnitFactory.configClear resets the live command, not the serialized production plan.
                if (!(source instanceof UnitFactory)) clear(from);
            } else if (source instanceof ItemBridge || source instanceof TargetDummy || source instanceof Reconstructor) {
                return Tap.KEEP;
            }
            return Tap.CLOSE;
        }

        if (source instanceof ItemBridge && block(to) instanceof ItemBridge && linked(to, from)) {
            replace(Map.of(from, pointTo(from, to), to, to.withConfig(0, null)));
            return Tap.SWITCH;
        }

        // A driver disconnects its current target before testing type and range. The
        // saved endpoint may have been replaced since the connection was made.
        if ((source instanceof MassDriver || source instanceof PayloadMassDriver) && linked(from, to)) {
            clear(from);
            return Tap.KEEP;
        }

        if (source instanceof PowerNode node && eligible(from, to)) {
            var targets = powerLinks(from);
            if (!targets.remove(to)) {
                if (full(to)) return Tap.SWITCH;
                if (targets.size() >= node.maxNodes) return Tap.KEEP;
                targets.add(to);
            }
            setPower(from, targets);
        } else if (source instanceof LogicBlock && eligible(from, to)) {
            var logic = from.config() == null ? null : from.logic();
            List<LogicLink> result = new ArrayList<>();
            if (logic != null) for (var l : logic.links) {
                if (draft.at(from.x()+l.relativeX, from.y()+l.relativeY) != to) result.add(l);
            }
            if (!linked(from, to)) {
                String base = LogicBlock.getLinkName(block(to));
                BitSet taken = new BitSet();
                for (var l : result) if (l.name.startsWith(base)) {
                    try {
                        int id = Integer.parseInt(l.name.substring(base.length()));
                        if (id > 0 && id <= result.size()+1) taken.set(id);
                    } catch (NumberFormatException ignored) {
                        // A custom name without a numeric suffix does not reserve an index.
                    }
                }
                result.add(MschSchematic.logicLink(base + taken.nextClearBit(1), to.x()-from.x(), to.y()-from.y()));
            }
            draft.edit(from.program(logic == null ? "" : logic.code, result), draft.state().tags());
        } else if ((source instanceof ItemBridge || source instanceof MassDriver || source instanceof PayloadMassDriver)
                   && eligible(from, to)) {
            draft.edit(linked(from, to) ? from.withConfig(0, null) : pointTo(from, to), draft.state().tags());
        } else return Tap.SWITCH;
        return Tap.KEEP;
    }

    static Piece pointTo(Piece from, Piece to) {
        return from.withConfig(7, MschSchematic.point(to.x()-from.x(), to.y()-from.y()));
    }

    boolean linked(Piece from, Piece to) {
        return out(from).stream().anyMatch(link -> link.to == to);
    }

    Set<Piece> powerLinks(Piece source) {
        Set<Piece> result = new LinkedHashSet<>();
        for (Link l : out(source)) if (l.valid) result.add(l.to);
        for (Link l : in(source)) if (l.valid && block(l.from) instanceof PowerNode) result.add(l.from);
        return result;
    }

    void clear(Piece source) throws IOException {
        if (block(source) instanceof PowerNode) {
            setPower(source, Set.of());
        } else {
            Piece cleared = source.shape().processor() && source.config() != null
                ? source.program(source.logic().code, List.of()) : source.withConfig(0, null);
            draft.edit(cleared, draft.state().tags());
        }
    }

    // A power edge is undirected. Both ends of a node pair store it. Do not
    // discard unrelated unresolved coordinates when toggling a single target.
    private void setPower(Piece source, Set<Piece> targets) {
        Map<Piece, Piece> changes = new HashMap<>();
        Set<Piece> previous = powerLinks(source);
        for (Piece other : previous) if (!targets.contains(other) && block(other) instanceof PowerNode) {
            changes.put(other, updatePower(other, Set.of(source), Set.of()));
        }
        for (Piece other : targets) if (!previous.contains(other) && block(other) instanceof PowerNode) {
            changes.put(other, updatePower(other, Set.of(), Set.of(source)));
        }
        previous.removeAll(targets);
        changes.put(source, updatePower(source, previous, targets));
        replace(changes);
    }

    Piece updatePower(Piece source, Set<Piece> remove, Set<Piece> add) {
        List<Point> result = new ArrayList<>();
        if (source.config() instanceof Point[] points) for (Point p : points) {
            Piece target = draft.at(source.x()+p.x, source.y()+p.y);
            if (target == null || !remove.contains(target)) result.add(p);
        }
        for (Piece to : add) if (!linked(source, to)) {
            int dx = to.x()-source.x(), dy = to.y()-source.y();
            if (result.stream().noneMatch(p -> p.x == dx && p.y == dy)) result.add(MschSchematic.point(dx, dy));
        }
        return source.withConfig(8, result.toArray(new Point[0]));
    }

    private void replace(Map<Piece, Piece> changes) {
        var state = draft.state();
        draft.apply(state.pieces().stream().map(p -> changes.getOrDefault(p, p)).collect(immutableList()), state.tags());
    }
}
