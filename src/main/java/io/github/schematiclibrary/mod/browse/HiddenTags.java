package io.github.schematiclibrary.mod.browse;

import arc.Core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Local preference keyed by exact label, never encoded into shared schematic metadata. */
final class HiddenTags {
    private static final String key = "schematic-library-hidden-tags";
    private final Set<String> labels = new LinkedHashSet<>();

    static HiddenTags load() {
        var prefs = new HiddenTags();
        prefs.labels.addAll(List.of(Core.settings.getJson(key, String[].class, () -> new String[0])));
        return prefs;
    }

    Set<String> labels() { return Set.copyOf(labels); }
    boolean contains(String label) { return labels.contains(label); }

    boolean toggle(String label) {
        boolean hide = labels.add(label);
        if (!hide) labels.remove(label);
        save();
        return hide;
    }

    void rename(String old, String replacement) {
        if (!labels.remove(old)) return;
        if (replacement != null) labels.add(replacement);
        save();
    }

    private void save() {
        Core.settings.putJson(key, labels.toArray(String[]::new));
    }
}
