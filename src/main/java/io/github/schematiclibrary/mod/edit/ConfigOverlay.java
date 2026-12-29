package io.github.schematiclibrary.mod.edit;

import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.util.Time;
import mindustry.graphics.Drawf;
import mindustry.graphics.Pal;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.payloads.PayloadMassDriver;
import mindustry.world.blocks.power.PowerNode;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;
import static mindustry.Vars.tilesize;

/** Run stock configuration drawing primitives in tile space without consulting Vars.world. */
final class ConfigOverlay {
    static void draw(Details view, Piece p) {
        var b = block(p);
        var connections = view.connections;
        float x = x(p), y = y(p), radius = half(p);
        float pulse = Mathf.absin(Time.time, 4, 1);
        Piece hover = view.canvas.hoveredPiece();
        if (view.editable && (b instanceof PowerNode || b instanceof MassDriver ||
                b instanceof PayloadMassDriver || b instanceof LogicBlock) && connections.candidate(p, hover)) {
            Drawf.select(x(hover), y(hover), half(hover)+2+pulse, Pal.accent);
        }
        if (b instanceof ItemBridge bridge) {
            Drawf.select(x, y, radius+2, Pal.accent);
            for (int i = 1; i <= bridge.range; i++) for (var dir : Geometry.d4) {
                Piece target = view.draft.at(p.x()+dir.x*i, p.y()+dir.y*i);
                if (target == null || !Connections.eligible(p, target)) continue;
                boolean linked = connections.linked(p, target);
                Drawf.select(x(target), y(target), half(target)+2+(linked ? 0 : pulse), linked ? Pal.place : Pal.breakInvalid);
            }
        } else if (b instanceof PowerNode node) {
            Drawf.circles(x, y, radius+1+pulse);
            if (node.drawRange) Drawf.circles(x, y, node.laserRange*tilesize);
            for (Piece target : connections.powerLinks(p)) highlight(target);
        } else if (b instanceof MassDriver || b instanceof PayloadMassDriver) {
            float wave = Mathf.absin(Time.time, 6, 1);
            Drawf.circles(x, y, radius + tilesize + wave - 2, Pal.accent);
            for (var l : connections.out(p)) if (l.valid()) {
                Piece t = l.to();
                Drawf.circles(x(t), y(t), half(t)+tilesize+wave-2, Pal.place);
                Drawf.arrow(x, y, x(t), y(t), b.size*tilesize+wave, 4+wave);
            }
            Drawf.dashCircle(x, y, Connections.range(b)*tilesize, Pal.accent);
        } else {
            Lines.stroke(1, Pal.accent);
            Lines.square(x, y, radius+1);
            Draw.reset();
            if (b instanceof LogicBlock logic) {
                if (!logic.privileged) Drawf.circles(x, y, logic.range);
                for (var link : connections.out(p)) if (link.valid()) highlight(link.to());
                for (var link : connections.out(p)) if (link.valid()) {
                    Piece t = link.to();
                    block(t).drawPlaceText(link.name(), t.x(), t.y(), true);
                }
            }
        }
    }

    private static void highlight(Piece p) { Drawf.square(x(p), y(p), half(p)+1, Pal.place); }
    private static float half(Piece p) { return p.shape().size()*tilesize/2f; }
    private static float x(Piece p) { return p.centerX()*tilesize; }
    private static float y(Piece p) { return p.centerY()*tilesize; }
}
