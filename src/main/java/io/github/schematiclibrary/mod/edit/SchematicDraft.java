package io.github.schematiclibrary.mod.edit;

import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.Tile;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.io.IOException;
import java.util.*;
import java.util.function.Function;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Immutable revisions share unchanged pieces. A whole gesture either publishes once or leaves the draft untouched. */
final class SchematicDraft {
    record Bounds(int left, int bottom, int right, int top) {
        int width() { return right - left + 1; }
        int height() { return top - bottom + 1; }
        float centerX() { return left + width()/2f; }
        float centerY() { return bottom + height()/2f; }

        static Bounds of(Collection<Piece> pieces) {
            if (pieces.isEmpty()) return new Bounds(0, 0, 0, 0);
            int l = Integer.MAX_VALUE, b = l, r = Integer.MIN_VALUE, t = r;
            for (Piece p : pieces) {
                l = Math.min(l, p.left());
                b = Math.min(b, p.bottom());
                r = Math.max(r, p.right());
                t = Math.max(t, p.top());
            }
            return new Bounds(l, b, r, t);
        }
    }

    record State(List<Piece> pieces, Map<String, String> tags) {
        State {
            pieces = List.copyOf(pieces);
            tags = Map.copyOf(tags);
        }
    }

    private final Deque<State> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int nextId;
    private State current, baseline;
    private enum Difference { NONE, LABELS, OTHER }
    private Difference difference;
    private Piece[] cells;
    private Bounds bounds;

    SchematicDraft(MschSchematic original, Function<String, Piece.Shape> shapes) {
        var initial = new ArrayList<Piece>();
        if (original != null) {
            for (Tile tile : original.tiles) {
                initial.add(new Piece(nextId++, shapes.apply(tile.block), tile.x, tile.y, tile.rotation, tile.configType, tile.config));
            }
        }
        install(new State(initial, original == null ? Map.of() : original.tags));
        saved();
    }

    // A placement surface shares immutable pieces and preserves the original IDs.
    private SchematicDraft(State state, int nextId) {
        this.nextId = nextId;
        install(state);
        saved();
    }

    SchematicDraft without(Set<Integer> ids) {
        return ids.isEmpty() ? this : new SchematicDraft(new State(remaining(ids), current.tags), nextId);
    }

    private List<Piece> remaining(Set<Integer> ids) {
        return current.pieces.stream().filter(p -> !ids.contains(p.id())).collect(immutableList());
    }

    State state() { return current; }
    Bounds bounds() { return bounds; }
    boolean dirty() { return difference != Difference.NONE; }
    boolean labelsOnly() { return difference == Difference.LABELS; }
    void saved() {
        baseline = current;
        difference = Difference.NONE;
    }

    // A direct label save must not appear as a local undo step or be reversed by undoing a build.
    void labelsSaved() {
        saved();
        carryLabels(undo);
        carryLabels(redo);
    }

    private void carryLabels(Deque<State> history) {
        State last = current;
        for (int i = history.size(); i > 0; i--) {
            State step = history.removeFirst();
            var tags = new LinkedHashMap<>(step.tags);
            tags.put("labels", current.tags.getOrDefault("labels", "[]"));
            State updated = new State(step.pieces, tags);
            if (!updated.equals(last)) history.addLast(updated);
            last = updated;
        }
    }

    // Compare once per revision. The HUD also asks for this every frame.
    private Difference compareSaved() {
        if (baseline == null || current == baseline) return Difference.NONE;
        if (current.pieces.size() != baseline.pieces.size()) return Difference.OTHER;
        var sameContent = ContentBindings.comparison(baseline, current);
        for (Piece before : baseline.pieces) {
            Piece now = at(before.x(), before.y());
            if (now == null || before.x() != now.x() || before.y() != now.y() || !before.shape().equals(now.shape())
                || before.rotation() != now.rotation() || before.type() != now.type()
                || !Piece.sameValue(before.config(), now.config(), sameContent)) return Difference.OTHER;
        }
        if (current.tags.equals(baseline.tags)) return Difference.NONE;
        var before = metadata(baseline);
        var now = metadata(current);
        String oldLabels = before.remove("labels"), labels = now.remove("labels");
        if (!before.equals(now)) return Difference.OTHER;
        if (Objects.equals(oldLabels, labels)) return Difference.NONE;
        var original = TagControls.read(oldLabels == null ? "[]" : oldLabels);
        return original != null && original.equals(TagControls.read(labels == null ? "[]" : labels))
            ? Difference.NONE : Difference.LABELS;
    }

    private static Map<String, String> metadata(State state) {
        var tags = new HashMap<>(state.tags);
        tags.remove("description", "");
        // Referenced names were compared with the configs above.
        tags.remove("contentMap");
        return tags;
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    void undo() {
        if (canUndo()) {
            redo.push(current);
            install(undo.pop());
        }
    }

    void redo() {
        if (canRedo()) {
            undo.push(current);
            install(redo.pop());
        }
    }

    Piece at(int x, int y) {
        if (x < bounds.left || x > bounds.right || y < bounds.bottom || y > bounds.top) return null;
        return cells[(y - bounds.bottom) * bounds.width() + x - bounds.left];
    }

    private void install(State state) {
        Bounds box = Bounds.of(state.pieces);
        if (box.width() > 128 || box.height() > 128) throw new IllegalArgumentException("128 × 128");
        Piece[] grid = new Piece[box.width() * box.height()];
        for (Piece piece : state.pieces) {
            for (int x = piece.left(); x <= piece.right(); x++) {
                for (int y = piece.bottom(); y <= piece.top(); y++) {
                    int index = (y - box.bottom) * box.width() + x - box.left;
                    if (grid[index] != null) throw new IllegalArgumentException("Overlap / 重叠 · " + x + ", " + y);
                    grid[index] = piece;
                }
            }
        }
        current = state;
        cells = grid;
        bounds = box;
        difference = compareSaved();
    }

    void apply(List<Piece> pieces, Map<String, String> tags) {
        State next = new State(pieces, tags);
        if (next.equals(current)) return;
        State previous = current;
        install(next);
        undo.push(previous);
        redo.clear();
    }

    void edit(Piece changed, Map<String, String> tags) {
        apply(current.pieces.stream().map(p -> p.id() == changed.id() ? changed : p).collect(immutableList()), tags);
    }

    void erase(Set<Integer> ids) {
        apply(remaining(ids), current.tags);
    }

    List<Piece> selection(Set<Integer> ids) {
        return current.pieces.stream().filter(p -> ids.contains(p.id())).collect(immutableList());
    }

    void place(List<Piece> stroke) {
        place(stroke, current.tags);
    }

    void place(List<Piece> stroke, Map<String, String> tags) {
        place(stroke, tags, Set.of());
    }

    void place(List<Piece> stroke, Map<String, String> tags, Set<Integer> removals) {
        int assigned = nextId;
        Map<Integer, Piece> replacements = new HashMap<>();
        List<Piece> additional = new ArrayList<>();
        for (Piece piece : stroke) {
            if (piece.id() >= 0) replacements.put(piece.id(), piece);
            else additional.add(piece.at(assigned++, piece.x(), piece.y(), piece.rotation()));
        }
        var result = new ArrayList<Piece>();
        for (Piece p : current.pieces) if (!removals.contains(p.id())) result.add(replacements.getOrDefault(p.id(), p));
        result.addAll(additional);
        apply(result, tags);
        nextId = assigned;
    }

    void paste(List<Piece> pieces, Map<String, String> tags, int x, int y) {
        int assigned = nextId;
        Bounds box = Bounds.of(pieces);
        var result = new ArrayList<>(current.pieces);
        for (Piece p : pieces) result.add(p.at(assigned++, p.x() + x - box.left, p.y() + y - box.bottom, p.rotation()));
        apply(result, tags);
        nextId = assigned;
    }

    /** Resolve endpoints against the source revision, including links crossing a selection edge. */
    void transform(Set<Integer> ids, Transform orientation, int dx, int dy) throws IOException {
        var selected = selection(ids);
        Bounds region = Bounds.of(selected);
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        for (int x : new int[]{region.left, region.right}) for (int y : new int[]{region.bottom, region.top}) {
            var corner = orientation.applyHalf(2*x, 2*y);
            minX = Math.min(minX, corner.x());
            minY = Math.min(minY, corner.y());
        }
        Transform tr = orientation.translatedBy(2*(region.left + dx) - minX, 2*(region.bottom + dy) - minY);
        var result = new ArrayList<Piece>();
        for (Piece piece : current.pieces) {
            boolean moves = ids.contains(piece.id());
            Piece out = moves ? relocate(piece, orientation, tr) : piece;
            result.add(out.mapLinks((rx, ry) -> {
                int x = piece.x()+rx, y = piece.y()+ry;
                Piece linked = at(x, y);
                if (linked != null ? ids.contains(linked.id()) : moves) {
                    var endpoint = tr.applyHalf(x*2, y*2);
                    x = endpoint.x()/2;
                    y = endpoint.y()/2;
                }
                return MschSchematic.point(x - out.x(), y - out.y());
            }));
        }
        apply(result, current.tags);
    }

    /** The pointer is the pivot, even after a flip of an even-sized selection. */
    static State plan(State source, Transform orientation) throws IOException {
        Bounds box = Bounds.of(source.pieces);
        var pivot = orientation.applyHalf(-2*(box.left + box.width()/2), -2*(box.bottom + box.height()/2));
        return orient(source, orientation, pivot.x(), pivot.y());
    }

    /** A whole layout moves together, including relative endpoints outside its occupied bounds. */
    static State orient(State source, Transform orientation, int dx2, int dy2) throws IOException {
        var tr = orientation.translatedBy(dx2, dy2);
        var result = new ArrayList<Piece>();
        for (Piece piece : source.pieces) {
            var out = relocate(piece, orientation, tr);
            result.add(out.mapLinks((rx, ry) -> {
                var point = orientation.applyPointConfig(rx, ry, piece.offset());
                return MschSchematic.point(point.x(), point.y());
            }));
        }
        return new State(result, source.tags);
    }

    private static Piece relocate(Piece p, Transform orientation, Transform tr) {
        int d = p.offset();
        var center = tr.applyHalf(2*p.x() + d, 2*p.y() + d);
        int facing = p.shape().lockRotation() ? p.rotation() : orientation.applyRotation(p.rotation(), p.shape().invertFlip());
        return p.at(p.id(), (center.x()-d)/2, (center.y()-d)/2, facing).oriented(orientation);
    }

    MschSchematic document() throws IOException {
        return document(bounds);
    }

    private MschSchematic document(Bounds frame) throws IOException {
        var tiles = current.pieces.stream().map(p -> p.toTile(frame.left, frame.bottom)).collect(immutableList());
        return MschSchematic.create(frame.width(), frame.height(), current.tags, tiles);
    }

    /** Copy, export and comparison all use the displayed revision without committing it. */
    byte[] shareBytes(SchematicInput source) throws IOException {
        return !dirty() && source != null ? source.rawBytes() : encode(true);
    }

    byte[] encode(boolean copy) throws IOException {
        return encode(copy, bounds);
    }

    byte[] encode(boolean copy, Bounds frame) throws IOException {
        if (current.pieces.isEmpty()) throw new IOException("Empty schematic / 蓝图为空");
        var doc = document(frame);
        if (doc.tiles.stream().map(t -> t.block).distinct().count() > 128) throw new IOException("Too many block types / 方块种类超限");
        if (copy && doc.tags.containsKey("steamid")) {
            var tags = new LinkedHashMap<>(doc.tags);
            tags.remove("steamid");
            doc = MschSchematic.create(doc.width, doc.height, tags, doc.tiles);
        }
        return MschSchematic.write(doc);
    }
}
