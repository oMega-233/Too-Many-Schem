package io.github.schematiclibrary.mod.edit;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Mat;
import arc.math.Mathf;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.ctype.UnlockableContent;
import mindustry.game.Schematic.Stile;
import mindustry.graphics.Drawf;
import mindustry.graphics.Pal;
import mindustry.input.Placement;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.units.RepairTower;
import mindustry.world.blocks.units.RepairTurret;
import mindustry.world.blocks.units.UnitFactory;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;
import static mindustry.Vars.tilesize;

/** Draw stock selection feedback in tile space without running the world's overlay renderer. */
final class DraftOverlay {
    private final Mat previous = new Mat(), local = new Mat();

    void begin(float ox, float oy, float scale) {
        previous.set(Draw.trans());
        float unit = scale / tilesize;
        Draw.trans(local.set(previous).translate(ox + scale/2, oy + scale/2).scale(unit, unit));
    }

    void end() {
        Draw.reset();
        Draw.trans(previous);
    }

    static void rotate(Piece p) {
        var b = block(p);
        Vars.control.input.drawArrow(b, p.x(), p.y(), p.rotation(), true);
        Draw.color(Pal.accent, .3f + Mathf.absin(4f, .2f));
        Fill.square(p.centerX()*tilesize, p.centerY()*tilesize, b.size*tilesize/2f);
        Draw.reset();
    }

    static void selected(Piece p, Color color) {
        var b = block(p);
        if (b != null) Vars.control.input.drawSelected(p.x(), p.y(), b, color);
        else Drawf.square(p.centerX()*tilesize, p.centerY()*tilesize, p.shape().size()*tilesize/2f, 0, color);
    }

    static void area(int x, int y, int x2, int y2, int limit, boolean selecting) {
        var r = Placement.normalizeDrawArea(Blocks.air, x, y, x2, y2, false, limit, 1);
        Lines.stroke(2f, selecting ? Pal.accentBack : Pal.removeBack);
        Lines.rect(r.x, r.y-1, r.x2-r.x, r.y2-r.y);
        Draw.color(selecting ? Pal.accent : Pal.remove);
        Lines.rect(r.x, r.y, r.x2-r.x, r.y2-r.y);
    }

    // Building.drawSelect also consults runtime inventories, teams and groups. Only the saved
    // selection and the base ranges exist here. Use the host-decoded config, including contentMap.
    static void hover(Piece p, Stile tile) {
        if (tile == null) return;
        var b = tile.block;
        float x = p.centerX()*tilesize, y = p.centerY()*tilesize;
        var team = Vars.player.team().color;
        if (b instanceof PowerNode node && node.drawRange) Drawf.circles(x, y, node.laserRange*tilesize);
        else if (b instanceof BaseTurret turret) {
            Drawf.dashCircle(x, y, turret.range, team);
            if (b instanceof Turret t && t.drawMinRange) Drawf.dashCircle(x, y, t.minRange, team);
        } else if (b instanceof RepairTower tower) Drawf.dashCircle(x, y, tower.range, Pal.placing);
        else if (b instanceof RepairTurret tower) Drawf.dashCircle(x, y, tower.repairRadius, Pal.accent);
        else if (b instanceof BaseShield shield) Drawf.dashCircle(x, y, shield.radius, team);
        else if (b instanceof Radar radar) Drawf.dashCircle(x, y, radar.fogRadius*tilesize, Pal.accent);
        else if (b instanceof ShockwaveTower tower) Drawf.dashCircle(x, y, tower.range, tower.waveColor);
        else if (b instanceof MendProjector mend) Drawf.dashCircle(x, y, mend.range, mend.baseColor);
        else if (b instanceof OverdriveProjector overdrive) Drawf.dashCircle(x, y, overdrive.range, overdrive.baseColor);
        else if (b instanceof RegenProjector regen) Drawf.dashSquare(regen.baseColor, x, y, regen.range*tilesize);

        UnlockableContent choice = tile.config instanceof UnlockableContent content ? content : null;
        if (b instanceof UnitFactory factory && factory.plans.size > 1 && tile.config instanceof Integer i &&
            i >= 0 && i < factory.plans.size) choice = factory.plans.get(i).unit;
        if (choice != null) {
            float dx = x - b.size*tilesize/2f, dy = y + b.size*tilesize/2f;
            float h = Vars.iconSmall/4f, w = h*choice.fullIcon.ratio();
            Draw.mixcol(Color.darkGray, 1f);
            Draw.rect(choice.fullIcon, dx, dy-1, w, h);
            Draw.reset();
            Draw.rect(choice.fullIcon, dx, dy, w, h);
        }
    }
}
