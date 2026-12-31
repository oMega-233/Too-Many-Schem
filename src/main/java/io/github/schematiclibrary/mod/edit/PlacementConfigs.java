package io.github.schematiclibrary.mod.edit;

import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;

import java.util.*;
import java.util.function.Predicate;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** The editor's counterpart of Block.lastConfig, scoped to one window and its MSCH bindings. */
final class PlacementConfigs {
    private final Map<Block, SchematicDraft.State> samples = new HashMap<>();
    private final Map<Block, Piece> lastBridge = new HashMap<>();

    void pick(Piece piece, SchematicDraft.State state) {
        var block = NativeLayout.block(piece);
        if (block.copyConfig) remember(piece, state);
        else samples.remove(block);
    }

    void remember(Piece piece, SchematicDraft.State state) {
        var block = NativeLayout.block(piece);
        if (!block.saveConfig) return;
        if (piece.config() == null) samples.remove(block);
        else samples.put(block, new SchematicDraft.State(List.of(piece), state.tags()));
    }

    // Preview and release must resolve the same sampled content, bridge chain and power links.
    SchematicDraft.State prepare(SchematicDraft draft, Block block, List<Piece> stroke, Connections connections) {
        return prepare(draft, Set.of(block), stroke, connections);
    }

    SchematicDraft.State prepareBatch(SchematicDraft draft, List<Piece> builds) {
        return prepare(draft, samples.keySet(), builds, null);
    }

    private SchematicDraft.State prepare(SchematicDraft draft, Set<Block> types, List<Piece> stroke, Connections connections) {
        var tags = draft.state().tags();
        for (Block block : types) {
            var sample = samples.get(block);
            if (sample == null) continue;
            // Replacements, junctions and explicit links retain their own configs.
            Predicate<Piece> fresh = p -> p.id() < 0 && p.config() == null && p.shape().name().equals(block.name);
            if (stroke.stream().noneMatch(fresh)) continue;
            Piece value;
            if (Objects.equals(tags.get("contentMap"), sample.tags().get("contentMap"))) {
                value = sample.pieces().get(0);
            } else {
                // Undo can remove a name binding or make its old numeric ID denote another item.
                var bindings = new ContentBindings(new SchematicDraft.State(draft.state().pieces(), tags), NativeLayout::name);
                value = bindings.importPieces(sample).get(0);
                tags = bindings.tags();
            }
            stroke = stroke.stream().map(p -> fresh.test(p) ? p.withConfig(value.type(), value.config()) : p).collect(immutableList());
        }

        // playerPlaced/placed run after line replacement, even when blockreplace is off.
        List<Piece> updates = stroke;
        if (stroke.stream().anyMatch(p -> block(p) instanceof ItemBridge)) updates = bridges(draft, stroke);
        if (stroke.stream().anyMatch(p -> PowerSelection.powered(block(p)))) {
            updates = new PowerSelection(draft, connections == null ? new Connections(draft) : connections).place(updates);
        }
        return new SchematicDraft.State(updates, tags);
    }

    void place(SchematicDraft draft, Block block, List<Piece> stroke) {
        commit(draft, prepare(draft, block, stroke, null));
    }

    void commit(SchematicDraft draft, SchematicDraft.State plan) {
        commit(draft, plan, Set.of());
    }

    void commit(SchematicDraft draft, SchematicDraft.State plan, Set<Integer> removals) {
        draft.place(plan.pieces(), plan.tags(), removals);
        for (Piece p : plan.pieces()) if (p.id() < 0 && block(p) instanceof ItemBridge) {
            lastBridge.put(block(p), draft.at(p.x(), p.y()));
        }
    }

    private List<Piece> bridges(SchematicDraft draft, List<Piece> stroke) {
        var result = new ArrayList<>(stroke);
        Map<Block, Integer> previous = new HashMap<>();
        for (int i = 0; i < stroke.size(); i++) {
            Piece target = stroke.get(i);
            Block b = block(target);
            if (!(b instanceof ItemBridge) || target.id() >= 0) continue;
            Integer index = previous.put(b, i);
            Piece source;
            if (index != null) {
                source = result.get(index);
            } else {
                Piece last = lastBridge.get(b);
                if (last == null) continue;
                source = draft.at(last.x(), last.y());
                if (source == null || source.id() != last.id() || block(source) != b) continue;
            }
            if (source.hasEndpoint() || !Connections.eligible(source, target) ||
                Math.abs(source.x()-target.x())+Math.abs(source.y()-target.y()) <= 1) continue;
            Piece linked = Connections.pointTo(source, target);
            if (index == null) result.add(linked);
            else result.set(index, linked);
        }
        return result;
    }
}
