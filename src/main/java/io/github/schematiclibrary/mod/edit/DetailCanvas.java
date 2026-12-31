package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.graphics.g2d.*;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.ElementGestureListener;
import arc.scene.event.SceneEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.WidgetGroup;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.compare.Transform;
import mindustry.Vars;
import mindustry.graphics.Pal;
import mindustry.core.World;
import mindustry.input.Placement;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.ui.Fonts;
import mindustry.ui.dialogs.SchematicsDialog.SchematicImage;
import mindustry.world.Block;
import mindustry.game.Schematic;
import io.github.schematiclibrary.mod.inspect.Inspection;

import java.util.*;
import java.util.stream.Collectors;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;

/** Tile coordinates denote centres. Screen origin is the lower-left edge of (0, 0). */
final class DetailCanvas extends WidgetGroup {
    private enum Gesture { NONE, PAN, PLACE, SELECT, ERASE, MOVE, CUT }
    private enum LinesMode { OFF, UPSTREAM, DOWNSTREAM }
    private static SchematicDraft.State clipboard;
    private static final Transform identity = new Transform(0, false);

    private static final int breakLimit = 100; // InputHandler.maxLength
    private final DraftOverlay overlay = new DraftOverlay();
    private final Details view;
    private PlacementPreview placement;
    private final Gestures gestures = new Gestures();
    private final MobilePlans plans;
    private boolean breaking, selecting, diagonal;
    private final SchematicDraft draft;
    private SchematicImage image;
    private Schematic bridgePreview;
    private Inspection inspection;

    // Prepare the game's framebuffer outside the Scene batch. The native image owns the
    // striped background, border and texture scaling, including any replacement by the host.
    void requestTexture() {
        if (image != null) image.remove();
        image = null;
        inspection = null;
        if (bridgePreview != null) view.lib.disposePreview(bridgePreview);
        bridgePreview = null;
        var requested = view.preview;
        if (requested != null) {
            inspection = new Inspection(requested);
            if (Inspection.hasBridges(requested)) {
                // Isolate the cache key from browser thumbnails and the native library.
                bridgePreview = new Schematic(requested.tiles, requested.tags, requested.width, requested.height);
                requested = bridgePreview;
            }
            Inspection.texture(requested);
            image = new SchematicImage(requested);
            image.touchable = Touchable.disabled;
            addChildAt(0, image);
        }
    }
    private float scale = 32, ox, oy;
    private int mx, my, startX, startY, rotation = Vars.control.input.rotation;
    private float pointerX, pointerY;
    private float downX, downY, originalX, originalY;
    private boolean hovered, dragged, moving, fit = true;
    private SchematicDraft.State held, heldSource;
    private Transform orientation = identity;
    final PlacementConfigs configs = new PlacementConfigs();
    private Gesture gesture = Gesture.NONE;
    private boolean diagonalHeld, forceFacing, reverse;
    private SchematicDraft.State prepared;
    private KeyCode pressed;
    private LinesMode mode = LinesMode.OFF;
    boolean showBridges = true;
    private List<Piece> stroke = List.of();
    private Set<Connections.Link> trace = Set.of();
    private Piece hover;
    private String hint = "";
    private boolean valid;
    Block building;
    Piece linking;
    final Set<Integer> selection = new HashSet<>();

    DetailCanvas(Details view) {
        this.view = view;
        draft = view.draft;
        setTransform(true);
        touchable = Touchable.enabled;
        plans = Vars.mobile ? new MobilePlans(draft, configs) : null;
        addListener(plans == null ? gestures : new Touch());
    }

    private String t(String en, String zh) { return view.t(en, zh); }
    Piece hoveredPiece() { return hover; }
    String hint() { return hint; }
    void fit() { fit = true; }

    @Override protected void sizeChanged() {
        super.sizeChanged();
        fit();
    }

    private SchematicDraft.Bounds imageBounds() {
        if (view.preview == null) return draft.bounds();
        return new SchematicDraft.Bounds(view.previewX, view.previewY,
            view.previewX + view.preview.width - 1, view.previewY + view.preview.height - 1);
    }

    private void fitNow() {
        if (getWidth() < 1 || getHeight() < 1) return;
        var b = imageBounds();
        int w = b.width(), h = b.height();
        var summary = view.summary;
        float available = Math.max(getWidth() / 3, getWidth() - view.hud.reservation() - Scl.scl(12));
        summary.measure(available, getHeight());
        float height = Math.max(getHeight()/3, getHeight() - summary.above() - summary.below() - Scl.scl(12));
        scale = Math.min(Scl.scl(32), Math.min(available / (w+2), height / (h+2)));
        // Prefer the stock dialog's center. Shift only when the image would reach the palette.
        float center = Math.min(getWidth()/2, available - Math.max((w+2)*scale, summary.minWidth())/2);
        ox = Math.round(center - scale * b.centerX());
        oy = Math.round((getHeight() + summary.below() - summary.above())/2 - scale * b.centerY());
        pointer(pointerX, pointerY);
        fit = false;
    }

    private float sx(float tile) { return ox + (tile + 0.5f)*scale; }
    private float sy(float tile) { return oy + (tile + 0.5f)*scale; }

    private void pointer(float px, float py) {
        pointerX = px;
        pointerY = py;
        if (locate()) refreshTools();
    }

    // Placement anchors compensate for even footprints. Picking and F always use the raw tile.
    private boolean locate() {
        // A carried selection follows a touch drag, never the last tap or pinch position.
        if (plans != null && held != null) return false;
        float offset = building == null || breaking || gesture == Gesture.ERASE || gesture == Gesture.CUT ? 0 : building.offset;
        float x = (pointerX-sx(0))*Vars.tilesize/scale, y = (pointerY-sy(0))*Vars.tilesize/scale;
        int nx = World.toTile(x-offset), ny = World.toTile(y-offset);
        Piece under = hovered ? draft.at(World.toTile(x), World.toTile(y)) : null;
        if (mx == nx && my == ny && hover == under) return false;
        mx = nx;
        my = ny;
        hover = under;
        return true;
    }

    private void refresh() {
        locate();
        refreshTools();
    }

    private void refreshTools() {
        trace = Set.of();
        hint = "";
        if (linking == null && hover != null && building == null && held == null && mode != LinesMode.OFF) {
            boolean upstream = mode == LinesMode.UPSTREAM;
            trace = view.connections.trace(hover, upstream);
            for (var l : upstream ? view.connections.in(hover) : view.connections.out(hover)) {
                int x = upstream ? l.from().x() : l.x(), y = upstream ? l.from().y() : l.y();
                hint += (l.valid() ? "[accent]" : "[scarlet]") + l.name() + " → " + x + ", " + y + "[]\n";
                if (hint.length() > 190) { hint += " …"; break; }
            }
        }
        rebuildStroke();
    }

    void changed() {
        var ids = draft.state().pieces().stream().map(Piece::id).collect(Collectors.toSet());
        selection.retainAll(ids);
        if (moving && selection.isEmpty()) {
            moving = false;
            held = heldSource = null;
        }
        if (linking != null) linking = draft.state().pieces().stream().filter(p -> p.id() == linking.id()).findFirst().orElse(null);
        view.config.selected(linking);
        refresh();
        view.hud.rebuildTools();
    }

    boolean pending() { return plans != null && (held != null || plans.pending()); }
    boolean toolActive() {
        return pending() || breaking || selecting || building != null || linking != null || !selection.isEmpty();
    }
    boolean breaking() { return breaking; }
    boolean selecting() { return selecting; }
    boolean diagonal() { return diagonal; }
    int rotation() { return rotation; }

    void toggleBreak() {
        boolean enable = !breaking;
        if (held != null || linking != null) cancel();
        selecting = false;
        breaking = enable;
        refresh();
    }

    void toggleDiagonal() { diagonal = !diagonal; }

    void rotateOrSelect() {
        if (building != null && building.rotate && !breaking) turn(1);
        else if (!pending()) {
            boolean enable = !selecting;
            cancel();
            selecting = enable;
        }
    }

    void confirmPlans() {
        if (!pending() || view.busy()) return;
        if (held == null) {
            view.change(plans::commit);
        } else if (!valid) {
            view.info(t("Cannot replace here", "无法在这里替换"));
        } else if (moving ? moveHeld() : placeCopy()) cancel();
    }

    boolean cancel() {
        boolean active = toolActive() || moving || held != null || gesture != Gesture.NONE;
        if (!active) return false;
        breaking = selecting = false;
        if (plans != null) plans.clear();
        gesture = Gesture.NONE;
        selection.clear();
        moving = false;
        heldSource = held = null;
        building = null;
        linking = null;
        changed();
        return true;
    }

    void build(Block block) {
        boolean deselect = block == building && !breaking;
        if (plans == null || held != null || linking != null) cancel();
        else {
            breaking = selecting = false;
            building = null;
        }
        if (!deselect) building = block;
        refresh();
    }

    void link(Piece source) {
        cancel();
        linking = source;
        changed();
    }

    void clearLinks() { view.change(() -> view.connections.clear(linking)); }

    void warnLinks(List<Connections.Link> affected) {
        var first = affected.get(0);
        view.hud.notice(t("Changed link targets", "连接目标发生变化") + " × " + affected.size() + " · "
            + first.from().x() + ", " + first.from().y() + " → " + first.x() + ", " + first.y());
    }

    void cycleLinks() {
        mode = LinesMode.values()[(mode.ordinal()+1) % LinesMode.values().length];
        view.hud.notice(switch (mode) {
            case OFF -> t("Trace off", "关闭追踪");
            case UPSTREAM -> t("Trace upstream", "追踪上游");
            case DOWNSTREAM -> t("Trace downstream", "追踪下游");
        });
        refresh();
    }

    void key(KeyCode key) {
        if (key == Binding.schematicSelect.value.key) startSelecting();
        else if (hovered && (key == Binding.select.value.key || key == Binding.breakBlock.value.key || key == Binding.pan.value.key)) {
            gestures.begin(pointerX, pointerY, key);
        } else if (key == Binding.deselect.value.key) cancel();
        else if (key == Binding.pick.value.key) pick();
        else if (key == Binding.clearBuilding.value.key && held != null) cancel();
        else if (key == KeyCode.del || key == KeyCode.backspace) eraseSelection();
        else if (held != null && key == Binding.schematicFlipX.value.key) flip(false);
        else if (held != null && key == Binding.schematicFlipY.value.key) flip(true);
        else if (key == Binding.rotate.value.max || key == Binding.rotate.value.key) rotateInput(1);
        else if (key == Binding.rotate.value.min) rotateInput(3);
        else navigate(key);
    }

    void navigate(KeyCode key) {
        if (key == Binding.zoom.value.max) zoom(1);
        else if (key == Binding.zoom.value.min) zoom(-1);
        else if (key == KeyCode.home) fit();
    }

    private void pick() {
        var type = hover == null ? null : block(hover);
        if (type == null || !Library.playerBlock(type)) return;
        var sample = hover;
        cancel();
        configs.pick(sample, draft.state());
        building = type;
        view.hud.palette.picked(building);
        refresh();
    }

    private void startSelecting() {
        if (!hovered) return;
        if (gesture == Gesture.ERASE) {
            gesture = Gesture.CUT;
            return;
        }
        if (gesture != Gesture.NONE) return;
        cancel();
        startX = mx;
        startY = my;
        gesture = Gesture.SELECT;
        refresh();
    }

    boolean release(KeyCode key) {
        if (key != Binding.schematicSelect.value.key) {
            if (pressed != key || gesture == Gesture.NONE) return false;
            gestures.end(pointerX, pointerY, key, Dialogs.top() != view || Core.scene.hasField());
            return true;
        }
        if (gesture == Gesture.CUT) {
            gesture = Gesture.ERASE;
            return true;
        }
        if (gesture != Gesture.SELECT) return false;
        finishSelection(false);
        return true;
    }

    private void finishSelection(boolean cut) {
        gesture = Gesture.NONE;
        if (!hovered || view.busy()) { refresh(); return; }
        selection.addAll(box(Vars.maxSchematicSize));
        if (!selection.isEmpty()) {
            clipboard = new SchematicDraft.State(draft.selection(selection), draft.state().tags());
            if (cut) view.change(() -> draft.erase(selection));
            hold(identity);
        }
        changed();
    }

    private Set<Integer> all() {
        return draft.state().pieces().stream().map(Piece::id).collect(Collectors.toSet());
    }

    void selectAll() {
        cancel();
        selection.addAll(all());
        changed();
    }

    void move() {
        if (held == null) {
            heldSource = new SchematicDraft.State(draft.selection(selection), draft.state().tags());
            hold(identity);
        }
        moving = held != null;
        refresh();
    }

    void copy() {
        if (held != null) {
            clipboard = heldSource;
        } else {
            var selected = draft.selection(selection.isEmpty() ? all() : selection);
            if (selected.isEmpty()) return;
            clipboard = new SchematicDraft.State(selected, draft.state().tags());
        }
        view.info(t("Copied", "已复制") + " · " + clipboard.pieces().size());
        view.hud.rebuildTools();
    }

    boolean hasCopy() { return clipboard != null; }

    void paste() {
        if (clipboard == null) return;
        cancel();
        hold(identity);
        changed();
    }

    private void hold(Transform next) {
        try {
            var source = heldSource == null ? clipboard : heldSource;
            var plan = SchematicDraft.plan(source, next);
            placement = new PlacementPreview(draft, plan, plan.pieces().size(), new BitSet(), PlacementPreview.Mode.CARRY);
            held = plan;
            heldSource = source;
            orientation = next;
            refresh();
        } catch (java.io.IOException e) {
            view.lib.error(e);
        }
    }

    private boolean placeCopy() {
        if (!valid) return false;
        if (!view.change(() -> {
            var bindings = new ContentBindings(draft.state(), NativeLayout::name);
            var pieces = bindings.importPieces(held);
            var bounds = SchematicDraft.Bounds.of(pieces);
            draft.paste(pieces, bindings.tags(), mx + bounds.left(), my + bounds.bottom());
        })) return false;
        selection.clear();
        changed();
        return true;
    }

    private boolean moveHeld() {
        var before = SchematicDraft.Bounds.of(draft.selection(selection));
        var after = SchematicDraft.Bounds.of(stroke);
        if (!valid || !view.change(() -> draft.transform(selection, orientation,
            mx+after.left()-before.left(), my+after.bottom()-before.bottom()))) return false;
        moving = false;
        held = heldSource = null;
        return true;
    }

    void eraseSelection() {
        if (!selection.isEmpty() && view.change(() -> draft.erase(selection))) cancel();
    }

    private boolean quickRotate() {
        if (hover == null || linking != null || building != null || held != null || !view.editable || view.busy()
            || Dialogs.top() != view || Core.scene.hasField() || !Core.input.keyDown(Binding.rotatePlaced)) return false;
        var b = block(hover);
        return b.rotate && b.quickRotate;
    }

    private boolean rotateInput(int amount) {
        if (quickRotate()) {
            Piece p = hover;
            view.change(() -> draft.edit(p.at(p.id(), p.x(), p.y(), (p.rotation()+amount)%4), draft.state().tags()));
            return true;
        }
        if (Core.input.keyDown(Binding.diagonalPlacement)) return false;
        if (held == null && (building == null || !building.rotate && gesture != Gesture.PLACE)) return false;
        turn(amount);
        return true;
    }

    boolean canFlip() { return building == null && (held != null || !pending() && !draft.state().pieces().isEmpty()); }

    boolean canTurn() { return building != null ? building.rotate : canFlip(); }

    void turn(int amount) {
        if (building != null) {
            if (gesture == Gesture.PLACE && !forceFacing && !diagonalHeld && stroke.size() > 1) {
                forceFacing = true;
            }
            rotation = (rotation + amount) % 4;
            refresh();
        } else transform(new Transform(amount, false));
    }

    void flip(boolean vertical) { transform(new Transform(vertical ? 2 : 0, true)); }

    private void transform(Transform transform) {
        if (held != null) { hold(orientation.then(transform)); return; }
        if (pending() || moving || linking != null || building != null) return;
        var target = selection.isEmpty() ? all() : selection;
        if (!target.isEmpty() && view.change(() -> draft.transform(target, transform, 0, 0)) && selection.isEmpty()) fit();
    }

    private Set<Integer> box(int limit) {
        var area = Placement.normalizeArea(startX, startY, mx, my, 0, false, limit);
        Set<Integer> ids = new HashSet<>();
        for (Piece p : draft.state().pieces()) if (inBox(p, area)) ids.add(p.id());
        return ids;
    }

    private static boolean inBox(Piece p, Placement.NormalizeResult area) {
        return p.left() <= area.x2 && p.right() >= area.x && p.bottom() <= area.y2 && p.top() >= area.y;
    }

    @Override public void act(float delta) {
        super.act(delta);
        if (plans != null || Dialogs.top() != view || Core.scene.hasField() || view.busy()) return;
        // Match detached camera movement without moving the player or touching the world camera.
        if (!Core.input.ctrl() && gesture != Gesture.PAN && Vars.control.input instanceof DesktopInput desktop) {
            float dx = Core.input.axis(Binding.moveX), dy = Core.input.axis(Binding.moveY);
            if (dx != 0 || dy != 0) {
                float speed = Core.input.keyDown(Binding.boost) ? desktop.panBoostSpeed : desktop.panSpeed;
                float distance = delta * 60 * speed * scale / Vars.tilesize / (float)Math.hypot(dx, dy);
                ox -= distance * dx;
                oy -= distance * dy;
                pointer(pointerX, pointerY);
            }
        }
        refreshModifiers();
    }

    private void refreshModifiers() {
        if (gesture == Gesture.PLACE && (diagonalHeld != Core.input.keyDown(Binding.diagonalPlacement)
            || reverse != Core.input.keyDown(Binding.boost))) rebuildStroke();
    }

    /** The ghost and the committed stroke use the same list, including automatic bridges. */
    private void rebuildStroke() {
        prepared = null;
        if (held != null) {
            stroke = held.pieces();
            valid = placement.carry(mx, my, moving ? selection : Set.of());
            return;
        }
        stroke = List.of();
        placement = null;
        valid = true;
        if (building == null || gesture == Gesture.PAN || plans != null && gesture != Gesture.PLACE) return;
        boolean dragging = gesture == Gesture.PLACE;
        reverse = dragging && Core.input.keyDown(Binding.boost);
        diagonalHeld = plans != null ? diagonal : dragging && Core.input.keyDown(Binding.diagonalPlacement);
        var options = new DraftPlacement.Options(diagonalHeld, Core.settings.getBool("conveyorpathfinding", true),
            Core.settings.getBool("blockreplace", true), dragging && forceFacing, rotation);
        var surface = plans == null ? draft : plans.surface();
        var result = new DraftPlacement(surface, building, options).plan(
            dragging ? startX : mx, dragging ? startY : my, mx, my);
        stroke = result.pieces();
        valid = result.valid();
        if (dragging) rotation = result.facing();
        if (stroke.isEmpty()) return;
        var ordered = stroke;
        if (valid && reverse) {
            ordered = new ArrayList<>(stroke);
            Collections.reverse(ordered);
        }
        prepared = valid ? configs.prepare(surface, building, ordered, surface == draft ? view.connections : null)
            : new SchematicDraft.State(stroke, draft.state().tags());
        placement = new PlacementPreview(surface, prepared, stroke.size(), result.blocked(),
            !dragging ? PlacementPreview.Mode.SINGLE : valid && reverse
                ? PlacementPreview.Mode.REVERSED_LINE : PlacementPreview.Mode.LINE);
    }

    @Override protected void drawChildren() {
        if (fit) fitNow();
        var summary = view.summary;
        var preview = view.preview;
        boolean placing = breaking || selecting || pending() || building != null || held != null || moving || gesture == Gesture.SELECT || gesture == Gesture.CUT || linking != null || gesture == Gesture.ERASE;
        if (preview != null) {
            float left = ox + (view.previewX - 1)*scale;
            float bottom = oy + (view.previewY - 1)*scale;
            float width = (preview.width + 2)*scale, height = (preview.height + 2)*scale;
            if (image != null) image.setBounds(left, bottom, width, height);
            summary.place(left + width/2, bottom + height, bottom, placing);
        } else {
            summary.place(getWidth()/2, getHeight() - summary.above(), summary.below(), placing);
        }
        super.drawChildren();
        if (image != null) {
            view.drawDisplay(ox, oy, scale);
            var focus = linking != null && !linking.shape().processor() ? linking
                : building == null && held == null && linking == null ? hover : null;
            inspection.draw(ox + view.previewX*scale, oy + view.previewY*scale, scale,
                focus == null ? -1 : focus.x() - view.previewX, focus == null ? -1 : focus.y() - view.previewY,
                showBridges);
        }
        Draw.reset();
        boolean inspect = linking == null && hover != null && building == null && held == null;
        if (linking != null) view.config.position(linking, ox, oy, scale);
        boolean area = gesture == Gesture.ERASE || gesture == Gesture.CUT || gesture == Gesture.SELECT;
        if (pending() || linking != null || inspect || area || !view.problem.isEmpty() || held == null && !selection.isEmpty()) {
            overlay.begin(ox, oy, scale);
            try {
                if (linking != null) ConfigOverlay.draw(view, linking);
                if (inspect && inspection != null) {
                    DraftOverlay.hover(hover, inspection.at(hover.x()-view.previewX, hover.y()-view.previewY));
                }
                if (!view.problem.isEmpty()) for (Piece p : draft.state().pieces()) if (block(p) == null) DraftOverlay.selected(p, Pal.remove);
                if (held == null && !selection.isEmpty()) for (Piece p : draft.state().pieces()) {
                    if (selection.contains(p.id())) DraftOverlay.selected(p, Pal.accent);
                }
                for (var link : trace) {
                    var endpoint = mode == LinesMode.UPSTREAM ? link.from() : link.to();
                    if (endpoint != null) DraftOverlay.selected(endpoint, link.valid() ? Pal.accent : Pal.remove);
                }
                if (plans != null) plans.drawRemovals();
                if (area) drawArea();
                if (quickRotate()) DraftOverlay.rotate(hover);
            } finally {
                overlay.end();
            }
        }
        if (gesture == Gesture.SELECT) drawDimensions();
        if (plans != null) plans.draw(ox, oy, scale);
        if (!area && (hovered || plans != null) && placement != null) placement.draw(ox, oy, scale);
        Lines.stroke(1);
        Draw.reset();
    }

    private void drawArea() {
        int limit = gesture == Gesture.ERASE ? breakLimit : Vars.maxSchematicSize;
        if (gesture != Gesture.SELECT) {
            var area = Placement.normalizeArea(startX, startY, mx, my, 0, false, limit);
            for (Piece piece : draft.state().pieces()) if (inBox(piece, area)) DraftOverlay.selected(piece, Pal.remove);
        }
        DraftOverlay.area(startX, startY, mx, my, limit, gesture == Gesture.SELECT);
    }

    private void drawDimensions() {
        var r = Placement.normalizeArea(startX, startY, mx, my, 0, false, Vars.maxSchematicSize);
        int width = r.x2-r.x+1, height = r.y2-r.y+1;
        float shift = Scl.scl(40f);
        Fonts.outline.draw(width + "x" + height + " (" + width*height + ")",
            pointerX + (mx >= startX ? shift : -shift), pointerY + (my >= startY ? shift : -shift),
            Pal.accent, 1f, false, mx >= startX ? Align.left : Align.right);
    }

    private void zoom(float amount) {
        if (!hovered || gesture != Gesture.NONE) return;
        zoomTo(scale*(float)Math.pow(1.16, amount));
    }

    private void zoomTo(float target) {
        float next = Math.clamp(target, 1f, Scl.scl(240));
        var b = imageBounds();
        ox += (scale - next) * b.centerX();
        oy += (scale - next) * b.centerY();
        scale = next;
        if (held == null || plans == null) pointer(pointerX, pointerY);
    }

    /** Arc owns tap, pan, long-press and pinch arbitration. No events go to the live input handler. */
    private final class Touch extends ElementGestureListener {
        private float initial, anchorX, anchorY;
        private boolean multi, shift, hold;

        Touch() { super(14, .5f, .3f, .15f); }

        @Override public boolean handle(SceneEvent event) {
            if (!(event instanceof InputEvent input) || input.targetActor != DetailCanvas.this) return false;
            if (input.isTouchFocusCancel() || view.busy()) {
                getGestureDetector().cancel();
                gesture = Gesture.NONE;
                refresh();
                return false;
            }
            return super.handle(event);
        }

        @Override public void touchDown(InputEvent e, float x, float y, int id, KeyCode button) {
            if (id != 0) {
                multi = true;
                initial = scale;
                gesture = Gesture.NONE;
                refresh();
                return;
            }
            multi = hold = false;
            hovered = true;
            anchorX = x;
            anchorY = y;
            int tx = (int)Math.floor((x-ox)/scale), ty = (int)Math.floor((y-oy)/scale);
            shift = plans.movable(tx, ty);
            if (held != null) {
                startX = mx;
                startY = my;
            } else if (selecting) {
                pointer(x, y);
                gesture = Gesture.SELECT;
                startX = mx;
                startY = my;
            }
        }

        @Override public boolean longPress(Element element, float x, float y) {
            if (multi || !view.editable || held != null || selecting || Dialogs.top() != view) return false;
            if (!breaking && building == null) return false;
            hold = true;
            forceFacing = false;
            gesture = breaking ? Gesture.ERASE : Gesture.PLACE;
            pointer(anchorX, anchorY);
            startX = mx;
            startY = my;
            rebuildStroke();
            // Keep Arc's pan callbacks for the rest of this stroke.
            return false;
        }

        @Override public void tap(InputEvent e, float x, float y, int count, KeyCode button) {
            if (multi || hold || selecting || held != null) return;
            int tx = (int)Math.floor((x-ox)/scale), ty = (int)Math.floor((y-oy)/scale);
            if (plans.remove(tx, ty, breaking || building == null)) return;
            if (view.editable && (breaking || building != null)) {
                gesture = breaking ? Gesture.ERASE : Gesture.PLACE;
                pointer(x, y);
                startX = mx;
                startY = my;
                rebuildStroke();
            } else if (!plans.pending()) {
                pointer(x, y);
                if (!view.config.press(hover)) view.config.closeInspector();
            }
        }

        @Override public void pan(InputEvent e, float x, float y, float dx, float dy) {
            if (multi) return;
            if (gesture != Gesture.NONE) pointer(x, y);
            else if (held != null) {
                mx = startX + Math.round((x-anchorX)/scale);
                my = startY + Math.round((y-anchorY)/scale);
                rebuildStroke();
            } else if (shift) {
                int a = Math.round((x-anchorX)/scale), b = Math.round((y-anchorY)/scale);
                if (plans.move(a, b)) {
                    anchorX += a*scale;
                    anchorY += b*scale;
                }
            } else {
                ox += dx;
                oy += dy;
                hovered = false;
                hover = null;
            }
        }

        @Override public void zoom(InputEvent e, float start, float distance) {
            if (start > 0) zoomTo(initial * distance / start);
        }

        @Override public void touchUp(InputEvent e, float x, float y, int id, KeyCode button) {
            if (multi || id != 0 || gesture == Gesture.NONE) return;
            pointer(x, y);
            if (gesture == Gesture.SELECT) {
                selecting = false;
                finishSelection(false);
                return;
            }
            if (gesture == Gesture.ERASE) {
                var area = Placement.normalizeArea(startX, startY, mx, my, 0, false, breakLimit);
                plans.erase(box(breakLimit), p -> inBox(p, area));
            }
            else if (!valid || !plans.add(stroke)) view.info(t("Cannot replace here", "无法在这里替换"));
            gesture = Gesture.NONE;
            refresh();
        }
    }

    private final class Gestures extends InputListener {
        @Override public void enter(InputEvent event, float x, float y, int pointer, Element from) {
            if (pointer != -1 || event.targetActor != DetailCanvas.this) return;
            hovered = true;
            Core.scene.setScrollFocus(DetailCanvas.this);
            pointer(x, y);
            refresh();
        }

        @Override public void exit(InputEvent event, float x, float y, int pointer, Element to) {
            // Arc also emits a touch-pointer exit on button release while the mouse is still over us.
            if (pointer != -1 || event.targetActor != DetailCanvas.this) return;
            hovered = false;
            if (Core.scene.getScrollFocus() == DetailCanvas.this) Core.scene.setScrollFocus(null);
            refresh();
        }

        @Override public boolean mouseMoved(InputEvent event, float x, float y) {
            if (event.targetActor != DetailCanvas.this) return false;
            if (Core.scene.getScrollFocus() != DetailCanvas.this) Core.scene.setScrollFocus(DetailCanvas.this);
            hovered = true;
            if (gesture == Gesture.NONE) pointer(x, y);
            else updateDrag(x, y);
            return true;
        }

        @Override public boolean scrolled(InputEvent event, float x, float y, float horizontal, float vertical) {
            if (!hovered || event.targetActor != DetailCanvas.this) return false;
            pointer(x, y);
            if (Binding.rotate.value.key == KeyCode.scroll && vertical != 0 && rotateInput(vertical < 0 ? 1 : 3)) return true;
            if (gesture != Gesture.NONE || Core.input.keyDown(Binding.rotatePlaced)) return false;
            zoom(-vertical);
            return true;
        }

        @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
            if (view.busy() || pointer > 0 || event.targetActor != DetailCanvas.this) return false;
            hovered = true;
            return begin(x, y, button);
        }

        boolean begin(float x, float y, KeyCode button) {
            pointer(x, y);
            if (button == Binding.schematicSelect.value.key && view.editable) {
                startSelecting();
                return true;
            }
            if (button == Binding.select.value.key && (gesture == Gesture.ERASE || gesture == Gesture.CUT)) {
                cancel();
                return true;
            }
            if (gesture == Gesture.SELECT && button == Binding.breakBlock.value.key) {
                gesture = Gesture.CUT;
            } else if (button == Binding.deselect.value.key || button == Binding.breakBlock.value.key) {
                if (button == Binding.deselect.value.key && cancel()) return true;
                if (button != Binding.breakBlock.value.key || !view.editable) return true;
                gesture = Gesture.ERASE;
            } else if (gesture != Gesture.NONE) {
                return false;
            } else if (button == Binding.pan.value.key) {
                gesture = Gesture.PAN;
            } else if (button == Binding.pick.value.key && view.editable) {
                pick();
                return true;
            } else if (button == Binding.select.value.key) {
                if (Core.input.keyDown(Binding.pan)) gesture = Gesture.PAN;
                else if (held != null && !moving) { placeCopy(); return true; }
                else if (moving) gesture = Gesture.MOVE;
                else if (building != null) gesture = Gesture.PLACE;
                else if (view.config.press(hover)) return true;
                else gesture = Gesture.PAN;
            } else return false;
            locate();
            pressed = button;
            forceFacing = false;
            startX = mx;
            startY = my;
            downX = x;
            downY = y;
            originalX = ox;
            originalY = oy;
            dragged = false;
            rebuildStroke();
            return true;
        }

        @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
            if (gesture != Gesture.NONE) updateDrag(x, y);
        }

        private void updateDrag(float x, float y) {
            if (Math.hypot(x-downX, y-downY) >= Scl.scl(4)) dragged = true;
            if (gesture == Gesture.PAN && dragged) {
                ox = originalX + x - downX;
                oy = originalY + y - downY;
            }
            pointer(x, y);
        }

        @Override public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
            end(x, y, button, event.isTouchFocusCancel());
        }

        void end(float x, float y, KeyCode button, boolean cancelled) {
            if (button == Binding.schematicSelect.value.key && gesture == Gesture.SELECT) {
                if (cancelled) cancel();
                else release(button);
                return;
            }
            if (gesture == Gesture.NONE || pressed != button) return;
            if (cancelled) {
                gesture = Gesture.NONE;
                refresh();
                return;
            }
            pointer(x, y);
            if (gesture == Gesture.CUT) { finishSelection(true); return; }
            refreshModifiers();
            Gesture action = gesture;
            gesture = Gesture.NONE;
            if (!hovered || view.busy()) { refresh(); return; }
            switch (action) {
                case PAN -> {
                    if (!dragged && button == Binding.select.value.key && !Core.input.keyDown(Binding.pan)) {
                        view.config.closeInspector();
                        if (!selection.isEmpty()) cancel();
                    }
                }
                case ERASE -> view.change(() -> draft.erase(box(breakLimit)));
                case PLACE -> {
                    if (!valid || stroke.isEmpty()) view.info(t("Cannot replace here", "无法在这里替换"));
                    else {
                        view.change(() -> configs.commit(draft, prepared));
                    }
                }
                case MOVE -> moveHeld();
            }
            refresh();
        }
    }
}
