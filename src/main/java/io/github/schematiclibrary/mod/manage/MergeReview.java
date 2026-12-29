package io.github.schematiclibrary.mod.manage;

import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.merge.MergePlan.Decision;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.Browser;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static io.github.schematiclibrary.mod.manage.Management.literal;

/** Undo here restores the previous plan and never touches persistent operations. */
final class MergeReview {
    private final Library lib;
    private final Runnable changed;
    // Only replacements are conditional on the exact set of approved originals.
    private record Choice(Decision action, Set<String> ids, Set<String> originals, Supplier<String> description) {}
    private final ArrayDeque<Choice> history = new ArrayDeque<>();
    private MergePlan plan;
    private List<Row> pending = List.of();
    private List<SchematicInput> additions = List.of();
    private int replacements, unreadable;

    MergeReview(Library lib, Runnable changed) {
        this.lib = lib;
        this.changed = changed;
    }

    void clear() {
        history.clear();
        plan = null;
        pending = List.of();
        additions = List.of();
    }

    void load(MergePlan next) {
        load(next, true);
    }

    boolean load(MergePlan next, boolean complete) {
        boolean reset = false;
        if (complete && history.stream().anyMatch(c -> c.action == Decision.REPLACE)) {
            var matches = next.matchingIds();
            reset = history.removeIf(choice -> choice.action == Decision.REPLACE
                && !choice.originals.equals(matches.get(choice.ids.iterator().next())));
        }
        update(next);
        return reset;
    }

    private void update(MergePlan value) {
        var decisions = new HashMap<String, Decision>();
        // Newest first, so excluding a planned addition also cancels any replacement.
        for (Choice choice : history) {
            for (String id : choice.ids) decisions.putIfAbsent(id, choice.action);
        }
        plan = value.withChoices(decisions);
        pending = plan.pending().stream().map(Row::conflict).toList();
        additions = plan.additions();
        replacements = plan.replacements().size();
        unreadable = plan.unreadableCount();
    }

    boolean dirty() { return !history.isEmpty(); }
    boolean canCommit() { return !additions.isEmpty(); }
    List<Row> pending() { return pending; }
    List<SchematicInput> replacementsFor(SchematicInput file) { return plan.matchingOriginals(file.id()); }

    Cell<TextButton> undoButton(Table buttons, Runnable revert) {
        return buttons.button(lib.t("Undo choice", "撤销选择"), Icon.undo, revert)
            .tooltip(Management.hint(() -> dirty() ? history.peek().description().get()
                : lib.t("No choice to undo", "没有可撤销的选择")));
    }

    private void apply(Choice choice) {
        history.push(choice);
        update(plan);
        changed.run();
    }

    void undo() {
        if (!dirty()) return;
        history.pop();
        update(plan);
        changed.run();
    }

    void choose(SchematicInput incoming, Decision action) {
        var originals = action == Decision.REPLACE
            ? replacementsFor(incoming).stream().map(SchematicInput::id).collect(Collectors.toSet())
            : Set.<String>of();
        var path = plan.directory().relativize(incoming.source().orElseThrow());
        var choice = new Choice(action, Set.of(incoming.id()), originals, () -> switch (action) {
            case EXCLUDE -> lib.t("Exclude", "排除");
            case ADD -> lib.t("Add directly", "直接加入");
            case REPLACE -> lib.t("Keep incoming", "保留传入");
        } + "  " + literal(path));
        if (originals.size() > 1) {
            Vars.ui.showConfirm(lib.t("Archive all matching originals on commit?", "合并时归档匹配的全部原库蓝图？")
                + "  × " + originals.size(), () -> apply(choice));
        } else apply(choice);
    }

    void keepExactOriginals() {
        var ids = plan.pendingExactIncomingIds();
        if (ids.isEmpty()) return;
        apply(new Choice(Decision.EXCLUDE, ids, Set.of(), () -> lib.t("Keep library copies", "完全重复组全留库内") + "  × " + ids.size()));
    }

    String summary() {
        if (plan == null) return "";
        return lib.t("Add", "新增") + " " + additions.size()
            + "   " + lib.t("Replace", "替换") + " " + replacements
            + "   " + lib.t("Identical", "相同") + " " + plan.identical().size()
            + "   " + lib.t("Excluded", "排除") + " " + (plan.incoming().size() - additions.size() - unreadable)
            + "   " + lib.t("Failed", "失败") + " " + unreadable
            + "   " + lib.t("Unresolved", "未决") + " " + pending.size();
    }

    void confirm(String destination, Consumer<MergePlan> publish) {
        var confirmed = plan;
        String warning = pending.isEmpty() ? "" : "\n[accent]" +
            lib.t("Unresolved conflicts will keep both versions.", "未决冲突将同时保留两侧蓝图。");
        Vars.ui.showConfirm(lib.t("Commit merge?", "确认合并？"),
            lib.t("Target", "目标库") + "  " + literal(destination) + "\n"
                + lib.t("Incoming (read only)", "传入库（只读）") + "  " + literal(confirmed.directory()) + "\n"
                + summary() + warning,
            () -> publish.accept(confirmed));
    }

    void showAdditions(Path target, boolean editable) {
        new AdditionsDialog(target, editable).show();
    }

    private void roots(Table parent, Path target) {
        parent.table(paths -> {
            paths.add(lib.t("Target", "目标库")).left().padRight(12);
            path(paths, target);
            paths.add(lib.t("Incoming (read only)", "传入库（只读）")).left().padRight(12);
            path(paths, plan.directory());
        }).growX().pad(6f).row();
    }

    private static void path(Table paths, Path root) {
        ReviewPanel.rootLabel(paths, () -> root, "").row();
    }

    private final class AdditionsDialog extends BaseDialog {
        private final Browser browser;

        AdditionsDialog(Path target, boolean editable) {
            super(lib.t("Files to add", "即将新增的蓝图"));
            roots(cont, target);
            cont.label(MergeReview.this::summary).wrap().growX().pad(8f).row();
            browser = Browser.files(lib, this, true, file -> preview(file, target), editable ? file -> {
                choose(file, Decision.EXCLUDE);
                replace();
            } : null);
            addCloseButton();
            if (editable) {
                Runnable revert = () -> {
                    undo();
                    replace();
                };
                undoButton(buttons, revert).disabled(b -> !dirty());
                Dialogs.shortcuts(this, revert, null);
            }
            replace();
        }

        private void replace() {
            browser.replace(additions);
        }
    }

    private void preview(SchematicInput file, Path target) {
        var preview = new BaseDialog(lib.schematicTitle(file));
        roots(preview.cont, target);
        ReviewCanvas.addSingle(preview, lib, file);
        preview.addCloseButton();
        preview.show();
    }
}
