package io.github.schematiclibrary.mod.edit;

import arc.math.Mathf;
import arc.scene.ui.TextField.TextFieldFilter;
import arc.scene.ui.layout.Table;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.ctype.UnlockableContent;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.blocks.defense.Door;
import mindustry.world.blocks.payloads.Constructor;
import mindustry.world.blocks.payloads.PayloadSource;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.meta.StatUnit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Configuration operations that normally consult a world, a running building or a unit. */
final class DraftBlockControls {
    // PayloadSource.canProduce, PayloadRouter.canSort and Constructor.canProduce
    // include map bans and the active environment. A library draft has neither.
    static Iterable<? extends UnlockableContent> payloads(Details view, Block block) {
        if (block instanceof Constructor c && !c.filter.isEmpty()) return c.filter;
        var choices = new ArrayList<UnlockableContent>();
        for (Block candidate : view.lib.blocks(null, 2)) {
            if (block instanceof PayloadSource) {
                if (!candidate.removed && candidate.allowedInPayloads && candidate.size < block.size) choices.add(candidate);
            } else if (!(candidate instanceof CoreBlock)) {
                if (block instanceof Constructor c) {
                    if (candidate.size >= c.minBlockSize && candidate.size <= c.maxBlockSize) choices.add(candidate);
                } else if (candidate.size <= block.size) choices.add(candidate);
            }
        }
        if (!(block instanceof Constructor)) {
            for (var unit : Vars.content.units()) if (!unit.removed && !unit.isHidden()) choices.add(unit);
        }
        return choices;
    }

    // Door.tapped applies one boolean to the full edge-connected component,
    // including doors of other sizes. A diagonal contact does not join it.
    static void toggleDoors(SchematicDraft draft, Piece door) {
        boolean open = !Boolean.TRUE.equals(door.config());
        var pending = new ArrayDeque<Piece>();
        Set<Integer> seen = new HashSet<>();
        Consumer<Piece> enqueue = p -> {
            if (p != null && NativeLayout.block(p) instanceof Door && seen.add(p.id())) pending.add(p);
        };
        enqueue.accept(door);
        while (!pending.isEmpty()) {
            var piece = pending.removeFirst();
            for (var edge : NativeLayout.block(piece).getEdges()) {
                enqueue.accept(draft.at(piece.x()+edge.x, piece.y()+edge.y));
            }
        }
        var state = draft.state();
        draft.apply(state.pieces().stream().map(p -> seen.contains(p.id()) ? p.withConfig(10, open) : p).collect(immutableList()), state.tags());
    }

    // Mirror TargetDummyBuild's five persisted values. Do not instantiate a dummy unit.
    static void dummy(Table controls, Piece piece, Consumer<int[]> change) {
        int[] values = piece.config() instanceof int[] saved && saved.length == 5 ? saved.clone()
            : new int[]{0, 0, 0, 120, Float.floatToIntBits(12f)};
        controls.table(Styles.black6, t -> {
            t.margin(8);
            t.defaults().left();
            t.check("@rules.enemyteam", values[0] != 0, b -> {
                values[0] = Mathf.num(b);
                change.accept(values.clone());
            }).colspan(3).name("dummy-enemy").row();
            t.check("@stat.flying", values[1] != 0, b -> {
                values[1] = Mathf.num(b);
                change.accept(values.clone());
            }).colspan(3).row();
            t.add("@stat.armor");
            t.field(String.valueOf(values[2]), TextFieldFilter.digitsOnly, text -> {
                if (Strings.parseInt(text, Integer.MAX_VALUE) >= 100_000) return;
                values[2] = Strings.parseInt(text);
                change.accept(values.clone());
            }).valid(text -> Strings.parseInt(text, Integer.MAX_VALUE) < 100_000)
                .name("dummy-armor").width(200).padLeft(8).colspan(2).row();
            t.add("@stat.resettime");
            t.field(Strings.autoFixed(values[3]/60f, 2), TextFieldFilter.floatsOnly, text -> {
                if (!Strings.canParsePositiveFloat(text)) return;
                values[3] = (int)(Strings.parseFloat(text)*60f);
                change.accept(values.clone());
            }).valid(Strings::canParsePositiveFloat).growX().padLeft(8);
            t.add(StatUnit.seconds.localized()).padLeft(8).row();
            t.add("@stat.hitsize");
            t.field(String.valueOf(Float.intBitsToFloat(values[4])/Vars.tilesize), TextFieldFilter.floatsOnly, text -> {
                if (!validSize(text)) return;
                values[4] = Float.floatToIntBits(Strings.parseFloat(text)*Vars.tilesize);
                change.accept(values.clone());
            }).valid(DraftBlockControls::validSize).growX().padLeft(8);
            t.add(StatUnit.blocks.localized()).padLeft(8);
        });
    }

    private static boolean validSize(String text) {
        float size = Strings.parseFloat(text, Float.MAX_VALUE);
        return size >= .1f && size <= 30f;
    }
}
