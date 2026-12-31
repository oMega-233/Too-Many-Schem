package io.github.schematiclibrary.mod.browse;

import arc.util.Strings;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The same predicate drives the grid, Enter and batch selection. */
final class BrowseQuery {
    private static final Pattern symbols = Pattern.compile("[`~!@#$%^&*()\\-_=+{}|;:'\",<.>/?]");

    record Range(int min, int max) {
        static final int unlimited = Integer.MAX_VALUE;
        static final Range any = new Range(0, unlimited);
        static final Range present = new Range(1, unlimited);
        static final Range absent = new Range(0, 0);

        Range {
            if (min < 0 || min > max) throw new IllegalArgumentException("Invalid count range");
        }

        Range cycle() {
            if (equals(any)) return present;
            return equals(present) ? absent : any;
        }

        boolean contains(int value) { return min <= value && value <= max; }

        String badge() {
            if (equals(any) || equals(present) || equals(absent)) return "";
            if (min > 0 && min < max && max != unlimited) return "≥" + min + "\n≤" + max;
            return label();
        }

        String label() {
            if (min == max) return "=" + min;
            if (max == unlimited) return "≥" + min;
            return min == 0 ? "≤" + max : min + "–" + max;
        }
    }

    final Map<String, Boolean> tags = new LinkedHashMap<>();
    final LinkedHashMap<String, Range> blocks = new LinkedHashMap<>();
    private String rawText = "", text = "", name = "";
    int width, height;
    boolean rotate = true;
    final EnumSet<Scope> scopes = EnumSet.noneOf(Scope.class);

    enum Scope {
        MESSAGES, CODE;

        BrowseEntry.SavedText field(BrowseEntry entry) {
            return this == MESSAGES ? entry.messages : entry.code;
        }
    }

    void toggle(Scope scope) {
        if (!scopes.remove(scope)) scopes.add(scope);
    }

    boolean pending(BrowseEntry entry) {
        if (!searching()) return false;
        for (var scope : scopes) if (scope.field(entry).pending(text)) return true;
        return false;
    }

    static String normalize(String raw) {
        return Strings.stripColors(raw).toLowerCase(Locale.ROOT);
    }

    static String nameKey(String normalized) {
        return symbols.matcher(normalized).replaceAll("");
    }

    String searchText() { return text; }
    String rawText() { return rawText; }

    void search(String raw) {
        rawText = raw;
        // Strip markup on visible metadata, never on the user's literal Mlog search.
        text = raw.strip().toLowerCase(Locale.ROOT);
        name = nameKey(text);
    }

    String lastBlock() {
        String last = null;
        for (String key : blocks.keySet()) last = key;
        return last;
    }

    boolean searching() { return !text.isEmpty(); }

    void clear() {
        search("");
        tags.clear();
        blocks.clear();
        width = height = 0;
        rotate = true;
        scopes.clear();
    }

    void restoreHidden(Set<String> hidden) {
        for (String label : hidden) tags.put(label, false);
    }

    void tag(String label, boolean exclude) {
        if (exclude) tags.put(label, false);
        else if (tags.remove(label) == null) tags.put(label, true);
    }

    /** A native tag-manager action renames or deletes one tag at a time. A
     * rescan after archiving a file is not a tag edit and must keep the filter. */
    record TagEdit(String old, String replacement) {}

    TagEdit editTags(List<String> before, List<String> after) {
        for (int i = 0; i < before.size(); i++) {
            String label = before.get(i);
            if (after.contains(label)) continue;
            var replacement = before.size() == after.size() ? after.get(i) : null;
            Boolean included = tags.remove(label);
            if (replacement != null && included != null) tags.put(replacement, included);
            return new TagEdit(label, replacement);
        }
        return null;
    }

    void block(String block, Range range) {
        if (range.equals(Range.any)) blocks.remove(block);
        else blocks.put(block, range);
    }

    /** The library sets the slider scale. Only current matches light up unselected icons. */
    static final class Palette {
        private final int total;
        final Map<String, Integer> maxima = new LinkedHashMap<>();
        final Set<String> available = new HashSet<>();

        Palette(List<BrowseEntry> entries, List<BrowseEntry> matches) {
            total = entries.size();
            for (var entry : entries) {
                entry.counts().forEach((name, n) -> maxima.merge(name, n, Math::max));
            }
            update(matches);
        }

        void update(List<BrowseEntry> matches) {
            available.clear();
            if (matches.size() == total) {
                available.addAll(maxima.keySet());
                return;
            }
            for (var entry : matches) {
                if (entry.enumerated) available.addAll(entry.counts().keySet());
            }
        }
    }

    private boolean matchesText(BrowseEntry entry) {
        if (entry.metadata.contains(text) || !name.isEmpty() && entry.nameKey.contains(name)) return true;
        for (var scope : scopes) if (scope.field(entry).matches(text)) return true;
        return false;
    }

    boolean matches(BrowseEntry entry) {
        if (searching() && !matchesText(entry)) return false;
        for (var tag : tags.entrySet()) {
            if (!entry.enumerated || entry.tags.contains(tag.getKey()) != tag.getValue()) return false;
        }
        if (width != 0 || height != 0) {
            if (!entry.boundsKnown || !fits(entry.width, entry.height)
                && !(rotate && fits(entry.height, entry.width))) return false;
        }
        for (var condition : blocks.entrySet()) {
            if (!entry.contains(condition.getKey(), condition.getValue())) return false;
        }
        return true;
    }

    private boolean fits(int w, int h) {
        return (width == 0 || w <= width) && (height == 0 || h <= height);
    }
}
