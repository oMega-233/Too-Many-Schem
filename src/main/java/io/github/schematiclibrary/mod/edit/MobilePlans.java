package io.github.schematiclibrary.mod.edit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Pending taps and strokes. Only confirmation may publish a revision to the draft. */
final class MobilePlans {
    private final SchematicDraft draft;
    private final PlacementConfigs configs;
    private final List<Piece> builds = new ArrayList<>();
    private final Set<Integer> removals = new HashSet<>();
    private SchematicDraft surface;
    private SchematicDraft.State source;
    private SchematicDraft.State prepared;
    private PlacementPreview preview;

    MobilePlans(SchematicDraft draft, PlacementConfigs configs) {
        this.draft = draft;
        this.configs = configs;
    }

    boolean pending() { return !builds.isEmpty() || !removals.isEmpty(); }

    void clear() {
        builds.clear();
        removals.clear();
        source = null;
        surface = null;
        prepared = null;
        preview = null;
    }

    SchematicDraft surface() {
        if (surface == null || source != draft.state()) {
            source = draft.state();
            surface = draft.without(removals);
        }
        return surface;
    }

    private Piece at(int x, int y) {
        for (Piece p : builds) {
            if (x >= p.left() && x <= p.right() && y >= p.bottom() && y <= p.top()) return p;
        }
        return null;
    }

    boolean movable(int x, int y) { return at(x, y) != null; }

    boolean remove(int x, int y, boolean restore) {
        var plan = at(x, y);
        if (plan != null) {
            builds.remove(plan);
            rebuild();
            return true;
        }
        if (!restore) return false;
        var old = draft.at(x, y);
        if (old == null || !removals.remove(old.id())) return false;
        builds.removeIf(p -> p.left() <= old.right() && p.right() >= old.left()
            && p.bottom() <= old.top() && p.top() >= old.bottom());
        surface = null;
        rebuild();
        return true;
    }

    void erase(Set<Integer> ids, Predicate<Piece> inside) {
        builds.removeIf(inside);
        if (removals.addAll(ids)) surface = null;
        rebuild();
    }

    boolean add(List<Piece> stroke) {
        if (stroke.isEmpty()) return false;
        for (Piece p : stroke) {
            for (int x = p.left(); x <= p.right(); x++) for (int y = p.bottom(); y <= p.top(); y++) {
                if (at(x, y) != null) return false;
            }
        }
        var next = new ArrayList<>(builds);
        next.addAll(stroke);
        if (!fits(next)) return false;
        builds.addAll(stroke);
        rebuild();
        return true;
    }

    boolean move(int dx, int dy) {
        if (dx == 0 && dy == 0) return true;
        var moved = new ArrayList<Piece>(builds.size());
        for (Piece p : builds) {
            for (int x = p.left(); x <= p.right(); x++) for (int y = p.bottom(); y <= p.top(); y++) {
                if (surface().at(x + dx, y + dy) != null) return false;
            }
            moved.add(p.at(-1, p.x() + dx, p.y() + dy, p.rotation()));
        }
        if (!fits(moved)) return false;
        builds.clear();
        builds.addAll(moved);
        rebuild();
        return true;
    }

    private boolean fits(List<Piece> next) {
        var box = SchematicDraft.Bounds.of(next);
        var old = surface().bounds();
        return box.width() <= 128 && box.height() <= 128 && (surface().state().pieces().isEmpty() ||
            Math.max(box.right(), old.right()) - Math.min(box.left(), old.left()) < 128 &&
            Math.max(box.top(), old.top()) - Math.min(box.bottom(), old.bottom()) < 128);
    }

    private void rebuild() {
        if (builds.isEmpty()) {
            prepared = null;
            preview = null;
            return;
        }
        prepared = configs.prepareBatch(surface(), builds);
        preview = new PlacementPreview(surface(), prepared, builds.size(), new BitSet(), PlacementPreview.Mode.LINE);
    }

    void draw(float ox, float oy, float scale) {
        if (preview != null) preview.draw(ox, oy, scale);
    }

    void drawRemovals() {
        if (!removals.isEmpty()) for (Piece p : draft.state().pieces()) {
            if (removals.contains(p.id())) DraftOverlay.selected(p, mindustry.graphics.Pal.remove);
        }
    }

    void commit() {
        // Editing the name or tags while a plan is open must survive confirmation.
        if (source != draft.state()) rebuild();
        if (prepared == null) draft.erase(removals);
        else configs.commit(draft, prepared, removals);
        clear();
    }
}
