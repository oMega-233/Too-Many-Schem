package io.github.schematiclibrary.mod.browse;

import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.util.Map;

/** Filtering the preview never changes the commit scope. */
final class BatchPreview extends BaseDialog {
    private final Library lib;
    private final BatchDialog.Action action;
    private final BatchPlan plan;
    private final Browser browser;
    private boolean after, writing;

    BatchPreview(Library lib, BatchDialog.Action action, BatchPlan plan, int total, Runnable done) {
        super(action.title(lib) + "  ·  " + lib.t("Preview", "预览"));
        this.lib = lib;
        this.action = action;
        this.plan = plan;
        int count = plan.before().size();
        cont.table(bar -> {
            bar.add(lib.t("Affected  ", "将更改  ") + count + " / " + total).pad(8);
            if (plan.skipped() > 0) bar.add("[lightgray]" + lib.t("Skipped  ", "已跳过  ") + plan.skipped()).pad(8);
            bar.add().growX();
            if (plan.renames().isEmpty()) {
                bar.button(lib.t("Before", "改动前"), Styles.flatTogglet, () -> display(false))
                    .name("batch-before").checked(b -> !after).size(140, 44);
                bar.button(lib.t("After", "改动后"), Styles.flatTogglet, () -> display(true))
                    .name("batch-after").checked(b -> after).size(140, 44);
            }
        }).growX().row();
        browser = Browser.files(lib, this, new Browser.Snapshot(lib::root, true, this::describe, Map.of()));
        display(plan.renames().isEmpty());
        buttons.defaults().size(190, 54);
        buttons.button("@back", Icon.left, this::hide).name("batch-back").disabled(b -> writing);
        closeOnBack();
        var accept = buttons.button("", Icon.ok, () -> {
            String prompt = lib.t("Apply “" + action.title(lib) + "” to " + count + " schematics?",
                "是否在 " + count + " 张蓝图上执行「" + action.title(lib) + "」？");
            Vars.ui.showConfirm(prompt, () -> commit(done));
        }).name("batch-accept").disabled(b -> writing).get();
        accept.getLabel().setText(() -> writing ? lib.t("Writing…", "正在写入…") : lib.t("Accept", "接受"));
    }

    private void display(boolean next) {
        after = next;
        browser.replace(after ? plan.after() : plan.before());
    }

    private void describe(Table row, SchematicInput file) {
        if (action == BatchDialog.Action.RENAME) {
            String old = Library.relativePath(lib.root(), file);
            String next = lib.root().relativize(plan.renames().get(file)).toString().replace("[", "[[");
            row.table(lines -> {
                lines.add(old).fontScale(.8f).ellipsis(true).growX().minWidth(0).with(Dialogs::showOverflow).row();
                lines.add("[accent]→ " + next).fontScale(.8f).ellipsis(true).growX().minWidth(0).with(Dialogs::showOverflow);
            }).width(120);
        } else if (action == BatchDialog.Action.TAGS) {
            var labels = TagControls.read(file.schematic().orElseThrow().tags.getOrDefault("labels", "[]"));
            String names = String.join("  ", labels);
            row.add(names).ellipsis(true).width(115).fontScale(.85f).with(Dialogs::showOverflow);
        } else {
            var data = file.schematic().orElseThrow();
            row.add(data.width + "×" + data.height + " · " + data.tiles.size()).width(118).fontScale(.85f);
        }
    }

    @Override public void hide() {
        if (!writing) super.hide();
    }

    private void commit(Runnable done) {
        writing = true;
        lib.write(plan::commit, () -> {
            writing = false;
            hide();
            done.run();
            String message = action.title(lib) + "  × " + plan.before().size();
            Vars.ui.showInfoFade(message + lib.t(" · Ctrl+Z to undo", " · Ctrl+Z 撤销"));
        }, error -> {
            writing = false;
            hide();
            done.run();
            lib.error(error);
        });
    }
}
