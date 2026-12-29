package io.github.schematiclibrary.mod.manage;

import arc.input.KeyCode;
import arc.util.Strings;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.mod.manage.ReviewSession.RowKey;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.io.JsonIO;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Filtering and skipping are presentation choices. They never change the source report. */
final class ResultList {
    private static final class Tab {
        final List<Row> rows = new ArrayList<>();
        Position position;
        int selected;
    }

    private final Tab exact = new Tab(), near = new Tab();
    private Tab active = exact;
    private List<Row> rows = List.of();
    private final Map<SchematicInput, String> metadata = new IdentityHashMap<>();
    private final Set<RowKey> skipped = new HashSet<>();
    private String query = "";
    private int left, right;

    /** Keeps no input bytes or render state alive during a rescan. */
    private record Position(RowKey row, RowKey next, String left, String right) {}

    List<Row> visible() { return active.rows; }
    boolean near() { return active == near; }
    int count(boolean approximate) {
        var matches = approximate ? near.rows : exact.rows;
        // A clipboard-only preview is not a match.
        return matches.isEmpty() || matches.getFirst().right().isEmpty() ? 0 : matches.size();
    }
    int selected() { return active.selected; }
    int right() { return right; }
    Row current() { return visible().isEmpty() ? null : visible().get(selected()); }

    void tab(boolean approximate) {
        active = approximate ? near : exact;
        restore(false);
    }

    void replace(List<Row> rows) {
        metadata.clear();
        this.rows = rows;
        filter(false);
    }

    void loading() {
        rows = List.of();
        metadata.clear();
        exact.rows.clear();
        near.rows.clear();
    }

    void reset() {
        active = exact;
        exact.selected = near.selected = 0;
        exact.position = near.position = null;
        skipped.clear();
    }

    void search(String value) {
        query = value.strip().toLowerCase(Locale.ROOT);
        filter(true);
    }

    void skip() {
        if (current() == null) return;
        skipped.add(current().key());
        filter(false);
    }

    private void filter(boolean searching) {
        exact.rows.clear();
        near.rows.clear();
        for (var row : rows) {
            if (skipped.contains(row.key()) || !query.isEmpty() && match(row) == null) continue;
            (row.extra() == 0 ? exact : near).rows.add(row);
        }
        if (visible().isEmpty() && (!exact.rows.isEmpty() || !near.rows.isEmpty())) {
            active = near() ? exact : near;
        }
        restore(searching);
    }

    private void restore(boolean searching) {
        if (visible().isEmpty()) return;
        Position position = active.position;
        int index = position == null ? -1 : indexOf(position.row);
        if (index >= 0) {
            active.selected = index;
            Row row = current();
            left = find(row.left(), position.left, 0);
            right = find(row.right(), position.right, row.defaultRight());
            if (row.group() && left == right) left = right == 0 ? 1 : 0;
        } else {
            int next = position == null || searching ? -1 : indexOf(position.next);
            active.selected = next >= 0 ? next : searching ? 0 : Math.min(selected(), visible().size() - 1);
            left = 0;
            right = current().defaultRight();
        }
        revealMatch();
        remember();
    }

    private int indexOf(RowKey key) {
        if (key != null) for (int i = 0; i < visible().size(); i++) {
            if (visible().get(i).key().equals(key)) return i;
        }
        return -1;
    }

    private static int find(List<Side> sides, String identity, int fallback) {
        for (int i = 0; i < sides.size(); i++) {
            if (sides.get(i).identity().equals(identity)) return i;
        }
        return fallback;
    }

    private void remember() {
        Row row = current();
        active.position = new Position(row.key(), selected() + 1 < visible().size() ? visible().get(selected() + 1).key() : null,
            side(true).identity(), row.right().isEmpty() ? null : side(false).identity());
    }

    private boolean matches(Side side) {
        return metadata.computeIfAbsent(side.file(), ResultList::searchText).contains(query);
    }

    /** Match the same visible fields as the desktop result list. Never search paths or contentMap. */
    private static String searchText(SchematicInput input) {
        return input.schematic().map(s -> {
            String labels = s.tags.getOrDefault("labels", "");
            if (!labels.isBlank()) {
                try {
                    labels = String.join(" ", JsonIO.read(String[].class, labels));
                } catch (RuntimeException ignored) {
                    // Older schematics may have literal label text instead of an array.
                }
            }
            return Strings.stripColors(String.join("\n", s.tags.getOrDefault("name", ""),
                s.tags.getOrDefault("description", ""), labels)).toLowerCase(Locale.ROOT);
        }).orElse("");
    }

    Side match(Row row) {
        if (query.isEmpty()) return row.left().getFirst();
        for (Side side : row.left()) if (matches(side)) return side;
        if (!row.group()) for (Side side : row.right()) if (matches(side)) return side;
        return null;
    }

    /** Reveal hidden hits on the left of exact groups, preserving the right-hand retention choice. */
    private void revealMatch() {
        Row row = current();
        if (query.isEmpty() || matches(side(true)) || !row.right().isEmpty() && matches(side(false))) return;
        var hit = match(row);
        int i = row.left().indexOf(hit);
        if (i >= 0) left = i;
        else right = row.right().indexOf(hit);
    }

    void select(int index) {
        if (selected() == index) return;
        active.selected = index;
        left = 0;
        right = current().defaultRight();
        revealMatch();
        remember();
    }

    boolean navigate(KeyCode key, int page) {
        if (current() == null) return false;
        int index = switch (key) {
            case up -> selected() - 1;
            case down -> selected() + 1;
            case home -> 0;
            case end -> visible().size() - 1;
            case pageUp -> selected() - page;
            case pageDown -> selected() + page;
            default -> selected();
        };
        int next = Math.clamp(index, 0, visible().size() - 1);
        if (next == selected()) return false;
        select(next);
        return true;
    }

    void next() {
        if (!visible().isEmpty()) select((selected() + 1) % visible().size());
    }

    Side side(boolean first) {
        return first ? current().left().get(left) : current().right().get(right);
    }

    void member(boolean first, int index) {
        // Choosing the opposite member swaps sides, including two-member groups.
        if (first) {
            if (current().group() && index == right) right = left;
            left = index;
        } else {
            if (current().group() && index == left) left = right;
            right = index;
        }
        remember();
    }
}
