package io.github.schematiclibrary.mod.edit;

import arc.func.Boolf;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.math.Mat;
import arc.math.Mathf;
import arc.math.geom.Point2;
import arc.util.Time;
import io.github.mindustrysim.MschSchematic.ContentRef;
import io.github.mindustrysim.MschSchematic.Point;
import mindustry.Vars;
import mindustry.ctype.ContentType;
import mindustry.entities.units.BuildPlan;
import mindustry.graphics.Pal;
import mindustry.input.InputHandler.QueryEachable;
import mindustry.world.Tile;

import java.util.*;

import static mindustry.Vars.tilesize;

/** DesktopInput's two plan passes with a local query surface instead of the player's build queue. */
final class PlacementPreview extends QueryEachable {
    private final Mat previous = new Mat(), space = new Mat();
    private final SchematicDraft draft;
    private final Map<Piece, BuildPlan> neighbours = new IdentityHashMap<>();
    private Set<Integer> moving = Set.of();
    private final BuildPlan[] plans, cells;
    private final int width, height, count, right, top;
    private int originX, originY;
    private final Mode mode;
    static final int margin = 128; // One maximum schematic width beyond the map edge.
    enum Mode { SINGLE, LINE, REVERSED_LINE, CARRY }

    @SuppressWarnings("unchecked") // QueryEachable has a generic varargs constructor.
    PlacementPreview(SchematicDraft draft, SchematicDraft.State prepared, int count, BitSet blocked, Mode mode) {
        super(null);
        this.draft = draft;
        this.count = count;
        this.mode = mode;
        var pieces = prepared.pieces();
        var bounds = SchematicDraft.Bounds.of(pieces);
        width = bounds.width();
        height = bounds.height();
        // Even a block which looks up rotatedOutput in the world cannot find a building here.
        // Keep the entire local grid in negative coordinates, independent of canvas panning.
        right = originX = bounds.right() + margin;
        top = originY = bounds.top() + margin;
        cells = new BuildPlan[width * height];
        plans = new BuildPlan[pieces.size()];
        ContentBindings bindings = null;
        for (int i = 0; i < plans.length; i++) {
            var piece = pieces.get(i);
            if (bindings == null && piece.config() instanceof ContentRef) {
                bindings = new ContentBindings(prepared, NativeLayout::name);
            }
            var plan = new Plan(piece, originX, originY, config(piece, bindings));
            plan.cachedValid = !blocked.get(i);
            plans[i] = plan;
            for (int x = piece.left(); x <= piece.right(); x++) {
                for (int y = piece.bottom(); y <= piece.top(); y++) {
                    cells[(y - bounds.bottom()) * width + x - bounds.left()] = plan;
                }
            }
        }
    }

    // Reuse plans, typed configs and the spatial index while a selection follows the pointer.
    boolean carry(int x, int y, Set<Integer> moving) {
        this.moving = moving;
        originX = right + x;
        originY = top + y;
        neighbours.clear();
        boolean valid = true;
        for (BuildPlan p : plans) {
            int offset = (p.block.size-1)/2;
            p.cachedValid = true;
            for (int dx = 0; dx < p.block.size; dx++) for (int dy = 0; dy < p.block.size; dy++) {
                Piece old = draft.at(p.x+originX+dx-offset, p.y+originY+dy-offset);
                if (old != null && !moving.contains(old.id())) valid = p.cachedValid = false;
            }
        }
        return valid;
    }

    private static Object config(Piece p, ContentBindings bindings) {
        return switch (p.config()) {
            case ContentRef ref -> Vars.content.getByName(ContentType.all[ref.type], bindings.name(ref));
            case Point link -> p.hasEndpoint() ? new Point2(link.x, link.y) : null;
            case Point[] links -> Arrays.stream(links).map(v -> new Point2(v.x, v.y)).toArray(Point2[]::new);
            case byte[] data -> data.clone();
            case null, default -> p.config();
        };
    }

    private static final class Plan extends BuildPlan {
        private final Tile tile;

        Plan(Piece p, int ox, int oy, Object config) {
            super(p.x()-ox, p.y()-oy, p.rotation(), NativeLayout.block(p), config);
            worldContext = false;
            animScale = 1;
            tile = new Tile(x, y);
        }

        @Override public Tile tile() { return tile; }
    }

    // Block.findPlan requires QueryEachable. Query only the requested footprint, even for a
    // full 128 x 128 selection. Autotiler uses a predicate that visits every match and returns false.
    @Override public BuildPlan find(int x, int y, int size, Boolf<BuildPlan> check) {
        int radius = size / 2;
        for (int gx = x-radius; gx <= x+radius; gx++) for (int gy = y-radius; gy <= y+radius; gy++) {
            int cx = gx + width + margin-1, cy = gy + height + margin-1;
            BuildPlan p = cx >= 0 && cy >= 0 && cx < width && cy < height ? cells[cy*width+cx] : null;
            if (p == null) {
                Piece old = draft.at(gx+originX, gy+originY);
                if (old == null || moving.contains(old.id())) continue;
                p = neighbours.computeIfAbsent(old, piece -> new Plan(piece, originX, originY, null));
            }
            int offset = (p.block.size-1)/2;
            if (gx == Math.max(x-radius, p.x-offset) && gy == Math.max(y-radius, p.y-offset) && check.get(p)) return p;
        }
        return null;
    }

    void draw(float ox, float oy, float scale) {
        previous.set(Draw.trans());
        float unit = scale / tilesize, oldScale = Draw.scl, oldZ = Draw.z();
        Draw.trans(space.set(previous).translate(ox + (originX+.5f)*scale, oy + (originY+.5f)*scale).scale(unit, unit));
        try {
            int cursor = mode == Mode.REVERSED_LINE ? 0 : count-1;
            for (int i = 0; i < count; i++) {
                BuildPlan p = plans[i];
                if (mode != Mode.CARRY && i == cursor && p.block.rotate && p.block.drawArrow) {
                    Vars.control.input.drawArrow(p.block, p.x, p.y, p.rotation, p.cachedValid);
                }
                p.block.drawPlan(p, this, p.cachedValid);
            }
            if (mode == Mode.SINGLE) {
                PlacementHints.draw(plans, this);
                // DesktopInput redraws the saved choice above drawPlace, including range overlays.
                BuildPlan plan = plans[0];
                if (plan.block.saveConfig) {
                    tint(plan);
                    plan.block.drawPlanConfig(plan, this);
                }
                return;
            }
            // Earlier nodes or bridges may gain links without being part of this stroke.
            for (BuildPlan p : plans) {
                tint(p);
                p.block.drawPlanConfigTop(p, this);
            }
        } finally {
            Draw.reset();
            Draw.scl = oldScale;
            Draw.z(oldZ);
            Draw.trans(previous);
        }
    }

    private static void tint(BuildPlan plan) {
        Draw.reset();
        Draw.mixcol(plan.cachedValid ? Color.white : Pal.breakInvalid,
            (plan.cachedValid ? .24f : .4f) + Mathf.absin(Time.globalTime, 6f, .28f));
    }
}
