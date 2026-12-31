package io.github.schematiclibrary.mod.browse;

import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import mindustry.gen.Icon;
import mindustry.io.JsonIO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Draft one union of tags. Unmentioned labels keep their per-file membership. */
final class BatchTags {
    private final Set<String> choices = new LinkedHashSet<>();
    private final Map<SchematicInput, List<String>> original = new LinkedHashMap<>();
    private final Map<String, Boolean> edits = new LinkedHashMap<>();

    BatchTags(List<BrowseEntry> targets, List<BrowseEntry> rows) {
        for (var row : rows) choices.addAll(row.tags);
        for (var row : targets) original.put(row.input, List.copyOf(row.tags));
    }

    void set(String label, boolean add) {
        choices.add(label);
        edits.put(label, add);
    }

    List<String> labels(SchematicInput file) {
        var result = new ArrayList<>(original.get(file));
        edits.forEach((label, add) -> {
            if (!add) result.removeIf(label::equals);
            else if (!result.contains(label)) result.add(label);
        });
        return result;
    }

    void build(Table chips) {
        chips.clearChildren();
        chips.left().defaults().height(TagControls.height).pad(3);
        var union = new LinkedHashSet<String>();
        var common = new LinkedHashSet<>(choices);
        for (var file : original.keySet()) {
            var labels = labels(file);
            union.addAll(labels);
            common.retainAll(labels);
        }
        for (String label : union) {
            TagControls.chip(chips, label, () -> {
                set(label, false);
                build(chips);
            });
        }
        chips.button(Icon.addSmall, () -> TagControls.choose(choices, common, label -> {
            set(label, true);
            build(chips);
        })).name("batch-add-tag").size(TagControls.height).tooltip("@schematic.addtag");
    }

    /** Tag management edits only the indexed local files, even when Workshop rows share a label. */
    static Map<SchematicInput, String> rename(List<BrowseEntry> rows, Predicate<SchematicInput> writable,
                                               String name, String replacement) {
        var edits = new LinkedHashMap<SchematicInput, String>();
        for (var row : rows) {
            if (!row.validLabels || !row.tags.contains(name) || !writable.test(row.input)) continue;
            var next = new ArrayList<>(row.tags);
            if (replacement == null) next.removeIf(name::equals);
            else java.util.Collections.replaceAll(next, name, replacement);
            edits.put(row.input, JsonIO.write(next.toArray(new String[0])));
        }
        return edits;
    }

    BatchPlan.Edit snapshot() {
        // JsonIO belongs to the client thread. Share one encoding for each distinct list.
        var encoded = new LinkedHashMap<List<String>, String>();
        var changed = new LinkedHashMap<SchematicInput, String>();
        original.forEach((file, previous) -> {
            var next = labels(file);
            if (!previous.equals(next)) changed.put(file,
                encoded.computeIfAbsent(next, list -> JsonIO.write(list.toArray(new String[0]))));
        });
        return file -> changed.containsKey(file) ? SchematicPayload.withLabels(file, changed.get(file)) : null;
    }
}
