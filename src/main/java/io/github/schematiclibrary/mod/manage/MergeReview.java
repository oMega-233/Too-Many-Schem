package io.github.schematiclibrary.mod.manage;

import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.merge.MergePlan.Decision;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.Browser;
import io.github.schematiclibrary.mod.manage.ReviewSession.Report;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static io.github.schematiclibrary.mod.manage.Management.literal;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Undo here restores the previous plan and never touches persistent operations. */
final class MergeReview {
    private final Library lib;
    private final Runnable changed;
    // Only replacements are conditional on the exact set of approved originals.
    private record Choice(Decision action, Set<String> ids, Set<String> originals, Supplier<String> description) {}
    private final ArrayDeque<Choice> history = new ArrayDeque<>();
    private MergePlan plan;
    private List<Row> pending = List.of();
    enum Tab { ADD, EXCLUDE, ARCHIVE, IDENTICAL, FAILED }
    private final EnumMap<Tab, List<SchematicInput>> groups = new EnumMap<>(Tab.class);

    MergeReview(Library lib, Runnable changed) {
        this.lib = lib;
        this.changed = changed;
    }

    void clear() {
        history.clear();
        plan = null;
        pending = List.of();
        groups.clear();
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
        pending = plan.pending().stream().map(Row::conflict).collect(immutableList());
        groups.put(Tab.ADD, plan.additions());
        groups.put(Tab.EXCLUDE, plan.excluded());
        groups.put(Tab.ARCHIVE, plan.replacements());
        groups.put(Tab.IDENTICAL, plan.identical());
        groups.put(Tab.FAILED, plan.unreadable());
    }

    boolean dirty() { return !history.isEmpty(); }
    List<SchematicInput> files(Tab tab) { return groups.getOrDefault(tab, List.of()); }
    boolean canCommit() { return !files(Tab.ADD).isEmpty(); }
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
        var path = Library.relativePath(plan.directory(), incoming);
        var choice = new Choice(action, Set.of(incoming.id()), originals, () -> switch (action) {
            case EXCLUDE -> lib.t("Exclude", "排除");
            case ADD -> lib.t("Add directly", "直接加入");
            case REPLACE -> lib.t("Keep incoming", "保留传入");
        } + "  " + path);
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

    private String tabLabel(Tab tab) {
        return switch (tab) {
            case ADD -> lib.t("Add", "待加入");
            case EXCLUDE -> lib.t("Excluded", "已排除");
            case ARCHIVE -> lib.t("Archive", "待归档");
            case IDENTICAL -> lib.t("Identical", "已相同");
            case FAILED -> lib.t("Unreadable", "读取失败");
        } + " " + files(tab).size();
    }

    String summary() {
        if (plan == null) return "";
        return counts("   ");
    }

    private String counts(String separator) {
        return tabLabel(Tab.ADD) + "   " + tabLabel(Tab.ARCHIVE) + "   " + tabLabel(Tab.EXCLUDE) + separator
            + tabLabel(Tab.IDENTICAL) + "   " + tabLabel(Tab.FAILED) + "   " + lib.t("Unresolved", "未决") + " " + pending.size();
    }

    private void confirm(Path destination, Consumer<MergePlan> publish) {
        var confirmed = plan;
        String warning = pending.isEmpty() ? "" : "\n[accent]" +
            lib.t("Unresolved conflicts will keep both versions.", "未决冲突将同时保留两侧蓝图。");
        Vars.ui.showConfirm(lib.t("Commit merge?", "确认合并？"),
            lib.t("Target", "目标库") + "  " + literal(destination) + "\n"
                + lib.t("Incoming (read only)", "传入库（只读）") + "  " + literal(confirmed.directory()) + "\n"
                + counts("\n") + warning,
            () -> publish.accept(confirmed));
    }

    void preview(Report report, Consumer<MergePlan> publish) {
        new PreviewDialog(report, publish).show();
    }

    private final class PreviewDialog extends BaseDialog {
        private final Browser browser;
        private Tab selected = Tab.ADD;

        PreviewDialog(Report report, Consumer<MergePlan> publish) {
            super(lib.t("Merge preview", "合并预览"));
            Path target = report.target().root();
            cont.table(tabs -> {
                for (var tab : Tab.values()) {
                    tabs.button("", Styles.flatTogglet, () -> {
                        if (selected == tab) return;
                        selected = tab;
                        refreshFiles(true);
                    }).name("preview-" + tab.name()).checked(b -> selected == tab)
                        .growX().uniformX().minWidth(0).height(42).get().getLabel().setText(() -> tabLabel(tab));
                }
            }).growX().row();
            Supplier<Path> root = () -> selected == Tab.ARCHIVE ? target : plan.directory();
            cont.table(path -> {
                path.label(() -> selected == Tab.ARCHIVE ? lib.t("Target", "目标库")
                    : lib.t("Incoming (read only)", "传入库（只读）")).padRight(12);
                ReviewPanel.rootLabel(path, root, "");
            }).growX().pad(6).row();
            var unsupported = new HashMap<SchematicInput, String>();
            for (var issue : report.issues()) {
                if (issue.status() == ProjectionBuilder.Status.UNSUPPORTED && issue.input().structurallyReadable()) {
                    unsupported.put(issue.input(), issue.details().stream()
                        .map(detail -> literal(detail.code() + "  " + detail.detail())).collect(Collectors.joining("\n")));
                }
            }
            browser = Browser.files(lib, this, new Browser.Snapshot(root, true, this::cardActions, unsupported));
            buttons.defaults().size(180, 54);
            buttons.button("@back", Icon.left, this::hide).name("preview-back");
            closeOnBack();
            Runnable revert = () -> {
                undo();
                refreshFiles(false);
            };
            undoButton(buttons, revert).disabled(b -> !dirty());
            Dialogs.shortcuts(this, revert, null);
            buttons.button(lib.t("Merge", "执行合并"), Icon.download, () -> confirm(target, confirmed -> {
                hide();
                publish.accept(confirmed);
            })).name("commit-merge").disabled(b -> !canCommit());
            refreshFiles(true);
        }

        private void refreshFiles(boolean scrollToTop) {
            browser.replace(files(selected), scrollToTop);
        }

        private void cardActions(Table row, SchematicInput file) {
            if (selected != Tab.ADD && selected != Tab.EXCLUDE) return;
            boolean adding = selected == Tab.EXCLUDE;
            row.button(adding ? lib.t("Add directly", "直接加入") : lib.t("Exclude", "排除"), Styles.cleart, () -> {
                choose(file, adding ? Decision.ADD : Decision.EXCLUDE);
                refreshFiles(false);
            }).name(adding ? "preview-include" : "preview-exclude").width(120).get().getLabel().setFontScale(.88f);
        }
    }
}
