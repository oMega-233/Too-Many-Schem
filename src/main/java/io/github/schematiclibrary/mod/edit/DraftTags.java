package io.github.schematiclibrary.mod.edit;

import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.TagControls;
import mindustry.gen.Icon;
import mindustry.io.JsonIO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.schematiclibrary.mod.TagControls.height;

final class DraftTags {
    private final List<String> original;
    private final List<String> labels = new ArrayList<>();

    DraftTags(Map<String, String> tags) {
        original = TagControls.read(tags.getOrDefault("labels", "[]"));
        if (original != null) labels.addAll(original);
    }

    void writeTo(Map<String, String> tags) {
        if (original != null && !labels.equals(original)) tags.put("labels", JsonIO.write(labels.toArray(String[]::new)));
    }

    void edit(Table row) {
        build(row, false, () -> edit(row));
    }

    void build(Table row, boolean heading, Runnable changed) {
        row.clearChildren();
        if (heading) row.add("@schematic.tags").padRight(4);
        // Leave unrecognized metadata untouched even when the player edits the name or description.
        if (original == null) {
            row.image(Icon.warning).size(24).tooltip("@schematic.tags");
            return;
        }
        row.pane(chips -> {
            chips.left().defaults().pad(3).height(height);
            for (String label : labels) {
                TagControls.chip(chips, label, changed == null ? null : () -> {
                    labels.remove(label);
                    changed.run();
                });
            }
        }).fillX().left().height(height).scrollY(false);
        if (changed != null) row.button(Icon.addSmall, () -> TagControls.choose(original, labels, label -> {
            labels.add(label);
            changed.run();
        })).name("draft-add-tag").size(height).tooltip("@schematic.addtag");
    }
}
