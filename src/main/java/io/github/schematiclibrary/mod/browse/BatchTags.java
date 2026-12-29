package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import mindustry.gen.Icon;
import mindustry.io.JsonIO;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Freeze membership when opened. Removing a filter tag must not retarget the next click. */
final class BatchTags extends BaseDialog {
    private final Library lib;
    private final Table body = new Table();
    private final List<BrowseEntry> rows;
    private Set<Path> paths;
    private final Set<String> choices = new LinkedHashSet<>();
    private final Set<String> readOnlyTags = new LinkedHashSet<>();
    private List<BrowseEntry> targets;
    private int skipped, edits;
    private boolean busy;

    BatchTags(Library lib, List<BrowseEntry> results, List<BrowseEntry> rows) {
        super(lib.t("Edit tags", "批量编辑标签") + "  × " + results.size());
        this.lib = lib;
        this.rows = rows;
        setFillParent(false);
        for (var row : rows) choices.addAll(row.tags);
        var candidates = results.stream().filter(row -> row.validLabels && lib.writable(row.input))
            .map(row -> row.input.source().orElseThrow()).toList();
        busy = true;
        body.add("@loading").height(TagControls.height);
        lib.read(store -> store.writableTagTargets(candidates), writable -> {
            if (!isShown()) return;
            paths = writable;
            for (var row : results) {
                if (!row.validLabels || row.input.source().filter(paths::contains).isEmpty()) readOnlyTags.addAll(row.tags);
            }
            skipped = results.size() - paths.size();
            refresh();
        }, error -> {
            hide();
            lib.error(error);
        });
        cont.add(body).width(Math.min(550, Core.scene.getWidth() / Scl.scl() - 60));
        addCloseButton();
        if (lib.history()) {
            buttons.button(Icon.undo, this::undo).name("batch-undo").size(54)
                .tooltip(lib.t("Undo tag change", "撤销标签改动")).disabled(b -> busy || edits == 0);
            Dialogs.shortcuts(this, this::undo, null);
        }
    }

    private void refresh() {
        busy = false;
        targets = rows.stream().filter(row -> row.validLabels && row.input.source().filter(paths::contains).isPresent()).toList();
        var counts = new LinkedHashMap<String, Integer>();
        for (var row : targets) for (String label : new LinkedHashSet<>(row.tags)) counts.merge(label, 1, Integer::sum);
        var common = new LinkedHashSet<String>();
        counts.forEach((label, count) -> {
            if (count == targets.size()) common.add(label);
        });
        var union = new LinkedHashSet<>(counts.keySet());
        union.addAll(readOnlyTags);
        choices.addAll(union);
        body.clearChildren();
        if (skipped > 0) {
            body.add("[lightgray]" + lib.t("Read-only or unreadable", "只读或无法读取") + "  × " + skipped)
                .padBottom(8).row();
        }
        body.pane(pane -> pane.wrapTable(chips -> {
            chips.left().defaults().height(TagControls.height).pad(3);
            for (String label : union) {
                TagControls.chip(chips, label, counts.containsKey(label) ? () -> apply(label, false) : null);
            }
            if (!targets.isEmpty()) chips.button(Icon.addSmall,
                () -> TagControls.choose(choices, common, label -> apply(label, true)))
                .name("batch-add-tag").size(TagControls.height).tooltip("@schematic.addtag");
        }).growX()).scrollX(false).growX()
            .maxHeight(Core.scene.getHeight() / Scl.scl() - 220);
    }

    private void apply(String label, boolean add) {
        var changed = new LinkedHashMap<SchematicInput, String>();
        for (var row : targets) {
            if (row.tags.contains(label) == add) continue;
            var labels = new ArrayList<>(row.tags);
            if (add) labels.add(label);
            else labels.removeIf(label::equals);
            changed.put(row.input, JsonIO.write(labels.toArray(String[]::new)));
        }
        if (changed.isEmpty()) return;
        write(store -> {
            var replacements = new LinkedHashMap<SchematicInput, byte[]>();
            for (var change : changed.entrySet()) {
                replacements.put(change.getKey(), SchematicPayload.withLabels(change.getKey(), change.getValue()));
            }
            return store.editAll(replacements);
        }, 1);
    }

    private void undo() {
        if (edits > 0) write(LibraryFilesStore::undo, -1);
    }

    private void write(Library.StoreTask<LibraryFilesStore.Change> task, int delta) {
        if (busy) return;
        busy = true;
        body.clearChildren();
        body.add("@loading").height(TagControls.height);
        lib.write(task, () -> {
            edits += delta;
            if (isShown()) refresh();
        }, error -> {
            hide();
            lib.error(error);
        });
    }
}
