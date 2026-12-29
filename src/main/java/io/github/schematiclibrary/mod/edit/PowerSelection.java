package io.github.schematiclibrary.mod.edit;

import mindustry.core.World;
import mindustry.world.Block;
import mindustry.world.Edges;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.PowerNode;

import java.util.*;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;

/** PowerNode.getPotentialLinks on the immutable draft. Only visited power grids are traversed. */
final class PowerSelection {
    private final SchematicDraft draft;
    private final Connections connections;
    private final Set<Piece> seen = new HashSet<>();
    private final Map<Piece, Set<Piece>> added = new LinkedHashMap<>();
    private final List<Piece> placed = new ArrayList<>();

    PowerSelection(SchematicDraft draft, Connections connections) {
        this.draft = draft;
        this.connections = connections;
    }

    static boolean powered(Block b) {
        return b.hasPower && b.connectedPower && (b instanceof PowerNode || b.consumesPower || b.outputsPower);
    }

    Set<Piece> potential(Piece from, PowerNode node) {
        if (node != null && !node.autolink) return Set.of();
        seen.clear();
        visit(from);
        for (Piece p : adjacent(from)) {
            Block a = block(from), b = block(p);
            if (node != null || !(a.consumesPower && b.consumesPower && !a.outputsPower && !b.outputsPower)) visit(p);
        }
        var candidates = new ArrayList<Piece>();
        for (var group : List.of(draft.state().pieces(), placed)) for (Piece p : group) {
            if (seen.contains(p)) continue;
            Block b = block(p);
            if (node == null) {
                if (!(b instanceof PowerNode n) || !n.autolink || !Connections.eligible(p, from)) continue;
            } else {
                if (!powered(b) || !Connections.eligible(from, p)) continue;
                if (!Connections.overlap(Math.abs(from.centerX()-p.centerX()), Math.abs(from.centerY()-p.centerY()), b.size, node.laserRange)) continue;
            }
            if (b instanceof PowerNode other &&
                connections.powerLinks(p).size() + added.getOrDefault(p, Set.of()).size() >= other.maxNodes) continue;
            if (World.raycast(from.x(), from.y(), p.x(), p.y(), (x, y) -> {
                Piece hit = draft.at(x, y);
                return hit != null && block(hit).insulated;
            })) continue;
            candidates.add(p);
        }
        candidates.sort(Comparator.comparing((Piece p) -> !(block(p) instanceof PowerNode))
            .thenComparingDouble(p -> Math.hypot(from.x()-p.centerX(), from.y()-p.centerY())));
        Set<Piece> targets = new LinkedHashSet<>();
        for (Piece p : candidates) {
            if (node != null && targets.size() >= node.maxNodes) break;
            if (seen.contains(p)) continue;
            targets.add(p);
            visit(p);
        }
        return targets;
    }

    // A stroke is committed once, but each later block can see prior pending nodes.
    List<Piece> place(List<Piece> stroke) {
        for (Piece p : stroke) {
            if (p.id() >= 0) continue;
            Block b = block(p);
            if (!powered(b)) continue;
            for (Piece target : potential(p, b instanceof PowerNode node ? node : null)) {
                added.computeIfAbsent(p, ignored -> new LinkedHashSet<>()).add(target);
                added.computeIfAbsent(target, ignored -> new LinkedHashSet<>()).add(p);
            }
            placed.add(p);
        }
        if (added.isEmpty()) return stroke;
        var result = new ArrayList<Piece>();
        for (Piece p : stroke) result.add(withLinks(p));
        for (Piece p : added.keySet()) if (p.id() >= 0 && block(p) instanceof PowerNode) result.add(withLinks(p));
        return result;
    }

    private Piece withLinks(Piece p) {
        return block(p) instanceof PowerNode && added.containsKey(p)
            ? connections.updatePower(p, Set.of(), added.get(p)) : p;
    }

    private void visit(Piece root) {
        Deque<Piece> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            Piece p = pending.pop();
            if (!seen.add(p)) continue;
            Block b = block(p);
            pending.addAll(added.getOrDefault(p, Set.of()));
            for (var link : connections.out(p)) if (link.valid() && conductor(b)) pending.add(link.to());
            for (var link : connections.in(p)) if (link.valid() && conductor(block(link.from()))) pending.add(link.from());
            if (b.insulated) continue;
            for (Piece n : adjacent(p)) {
                Block other = block(n);
                if (other.insulated || b.consumesPower && other.consumesPower && !b.outputsPower && !other.outputsPower
                    && !b.conductivePower && !other.conductivePower) continue;
                pending.add(n);
            }
        }
    }

    private static boolean conductor(Block b) {
        return b instanceof PowerNode || b instanceof BeamNode;
    }

    private Set<Piece> adjacent(Piece p) {
        Set<Piece> result = new HashSet<>();
        for (var edge : Edges.getEdges(p.shape().size())) {
            Piece neighbour = draft.at(p.x()+edge.x, p.y()+edge.y);
            if (neighbour != null && block(neighbour).hasPower) result.add(neighbour);
        }
        for (Piece n : placed) {
            int dx = Math.max(n.left()-p.right(), p.left()-n.right());
            int dy = Math.max(n.bottom()-p.top(), p.bottom()-n.top());
            if (dx == 1 && dy <= 0 || dy == 1 && dx <= 0) result.add(n);
        }
        return result;
    }
}
