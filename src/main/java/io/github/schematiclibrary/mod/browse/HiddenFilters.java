package io.github.schematiclibrary.mod.browse;

import arc.Core;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Per-profile defaults. Preview libraries and batch drafts have no persistent exclusions. */
final class HiddenFilters {
    private final String key;
    private final Set<String> names = new LinkedHashSet<>();

    static HiddenFilters tags() { return new HiddenFilters("schematic-library-hidden-tags"); }
    static HiddenFilters blocks() { return new HiddenFilters("schematic-library-hidden-blocks"); }

    private HiddenFilters(String key) {
        this.key = key;
        names.addAll(List.of(Core.settings.getJson(key, String[].class, () -> new String[0])));
    }

    Set<String> labels() { return java.util.Collections.unmodifiableSet(names); }
    boolean contains(String name) { return names.contains(name); }

    boolean toggle(String name) {
        boolean hide = names.add(name);
        if (!hide) names.remove(name);
        save();
        return hide;
    }

    void rename(String old, String replacement) {
        if (!names.remove(old)) return;
        if (replacement != null) names.add(replacement);
        save();
    }

    private void save() {
        Core.settings.putJson(key, names.toArray(new String[0]));
    }
}
