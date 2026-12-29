package io.github.schematiclibrary.mod.edit;

import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import mindustry.core.Renderer;
import mindustry.entities.units.BuildPlan;
import mindustry.graphics.Drawf;
import mindustry.graphics.Pal;
import mindustry.input.InputHandler.QueryEachable;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.units.RepairTower;
import mindustry.world.blocks.units.RepairTurret;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.payloads.PayloadMassDriver;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.LightBlock;
import mindustry.world.blocks.power.PowerNode;

import static mindustry.Vars.tilesize;

/** The extra drawPlace pass belongs only to a single block under the cursor. */
final class PlacementHints {
    static void draw(BuildPlan[] plans, QueryEachable grid) {
        BuildPlan p = plans[0];
        Block b = p.block;
        float x = p.drawx(), y = p.drawy();
        // These stock overlays take their geometry from the block. Their optional tile lookup
        // is out of map bounds in preview space. Never run a third-party drawPlace hook.
        if (b.isModded()) return;
        if (b instanceof LogicBlock || b instanceof BaseTurret || b instanceof ItemBridge ||
            b instanceof LightBlock || b instanceof Radar || b instanceof ShockwaveTower ||
            b instanceof ForceProjector || b instanceof BaseShield || b instanceof RepairTower || b instanceof RepairTurret) {
            b.drawPlace(p.x, p.y, p.rotation, p.cachedValid);
        } else {
            b.drawOverlay(x, y, p.rotation);
        }
        if (b instanceof PowerNode node && node.autolink) Drawf.circles(x, y, node.laserRange * tilesize);
        else if (b instanceof DirectionBridge bridge) direction(p, bridge, grid);
        else if (b instanceof BeamNode node) beam(p, node, grid);
        else if (b instanceof MassDriver driver) Drawf.dashCircle(x, y, driver.range, Pal.accent);
        else if (b instanceof PayloadMassDriver driver) Drawf.dashCircle(x, y, driver.range, Pal.accent);
        else if (b instanceof MendProjector mend) Drawf.dashCircle(x, y, mend.range, mend.baseColor);
        else if (b instanceof OverdriveProjector overdrive) Drawf.dashCircle(x, y, overdrive.range, overdrive.baseColor);

        // The tail holds existing endpoints whose config would change on release.
        for (BuildPlan source : plans) {
            if (source.block instanceof PowerNode node && source.config instanceof Point2[] points) {
                for (Point2 point : points) {
                    var target = grid.find(source.x+point.x, source.y+point.y, other -> other != source);
                    if (target == null || source != p && target != p) continue;
                    if (source != p && b instanceof PowerNode) continue;
                    var existing = source == p ? target : source;
                    Draw.color(node.laserColor1, Renderer.laserOpacity * .5f);
                    node.drawLaser(x, y, existing.drawx(), existing.drawy(), b.size, existing.block.size, false);
                    Drawf.square(existing.drawx(), existing.drawy(), existing.block.size*tilesize/2f + 2, Pal.place);
                }
            } else if (source != p && source.block instanceof ItemBridge) {
                int dx = p.x-source.x, dy = p.y-source.y;
                float w = Math.max(1, Math.abs(dx)-1)*tilesize, h = Math.max(1, Math.abs(dy)-1)*tilesize;
                Draw.color(Pal.placing);
                Lines.stroke(1);
                Lines.rect((x+source.drawx()-w)/2, (y+source.drawy()-h)/2, w, h);
                Draw.rect("bridge-arrow", source.drawx()+Integer.signum(dx)*tilesize,
                    source.drawy()+Integer.signum(dy)*tilesize, source.tile().absoluteRelativeTo(p.x, p.y)*90);
            }
        }
    }

    private static int distance(BuildPlan p, Point2 dir, QueryEachable grid) {
        return Connections.linkDistance(p.block, p.x, p.y, dir, true, (x, y) -> {
            BuildPlan target = grid.find(x, y, candidate -> true);
            return target == null ? null : target.block;
        });
    }

    private static void direction(BuildPlan p, DirectionBridge bridge, QueryEachable grid) {
        for (int i = 0; i < 4; i++) {
            var dir = Geometry.d4[i];
            boolean output = i == p.rotation;
            int length = distance(p, dir, grid);
            BuildPlan other = length == 0 ? null : grid.find(p.x+length*dir.x, p.y+length*dir.y, candidate -> true);
            if (other == null) length = bridge.range;
            if (!output && (other == null || other.rotation != (i+2)%4)) continue;
            var color = output ? Pal.placing : Pal.place;
            float x = output ? p.drawx() : other.drawx(), y = output ? p.drawy() : other.drawy();
            int sign = output ? 1 : -1;
            Drawf.dashLine(color, x + sign*dir.x*(tilesize/2f+2), y + sign*dir.y*(tilesize/2f+2),
                x + sign*dir.x*length*tilesize, y + sign*dir.y*length*tilesize);
            if (other != null) Drawf.square(other.drawx(), other.drawy(), bridge.size*tilesize/2f+2.5f, 0f, color);
        }
    }

    private static void beam(BuildPlan p, BeamNode node, QueryEachable grid) {
        float x = p.drawx(), y = p.drawy();
        for (var dir : Geometry.d4) {
            int length = distance(p, dir, grid);
            if (length == 0) length = node.range + node.size/2;
            else {
                BuildPlan other = grid.find(p.x+length*dir.x, p.y+length*dir.y, candidate -> true);
                Drawf.square(other.drawx(), other.drawy(), other.block.size*tilesize/2f+2.5f, 0f);
            }
            float edge = tilesize * node.size/2f + 2;
            Drawf.dashLine(Pal.placing, x + dir.x*edge, y + dir.y*edge,
                x + dir.x*length*tilesize, y + dir.y*length*tilesize);
        }
    }
}
