package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.scene.ui.TextButton;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.manage.Management;
import io.github.schematiclibrary.mod.manage.ReviewCanvas;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;

/** Read only on an explicit paste gesture. Native import and HUD placement stay separate. */
final class ClipboardPreview {
    static void show(Library lib) {
        String text = Core.app.getClipboardText();
        var dialog = new BaseDialog(lib.t("Clipboard preview", "剪贴板预览"));
        dialog.setFillParent(false);
        dialog.cont.add("@loading").pad(12);
        dialog.addCloseButton();
        dialog.show();
        lib.async(() -> SchematicInput.readBase64(text == null ? "" : text).assessLegacyConfigs(lib.catalog()), input -> {
            if (!dialog.isShown()) return;
            dialog.cont.clearChildren();
            if (!input.structurallyReadable()) {
                dialog.cont.add(lib.t("Invalid schematic code", "无效的蓝图码")).row();
                for (var issue : input.issues()) dialog.cont.add(issue.detail()).width(420).wrap().row();
                dialog.pack();
                return;
            }
            dialog.setFillParent(true);
            var data = input.schematic().orElseThrow();
            String name = data.tags.getOrDefault("name", lib.t("Clipboard", "剪贴板"));
            dialog.cont.add(Dialogs.fittedLabel(name)).maxWidth(480).ellipsis(true).with(Dialogs::showOverflow).row();
            ReviewCanvas.addSingle(dialog, lib, input);
            if (lib.management()) {
                dialog.buttons.button(lib.t("Compare", "比较"), Icon.zoom, () -> Management.compareClipboard(lib, input));
            }
            var save = new TextButton(Core.bundle.get("save"));
            save.clicked(() -> {
                if (save.isDisabled()) return;
                save.setDisabled(true);
                lib.save(null, input.rawBytes(), name, true, saved -> {
                    save.setDisabled(false);
                    if (saved == null) return;
                    if (dialog.isShown()) dialog.hide();
                    Vars.ui.showInfoFade("@schematic.saved");
                });
            });
            dialog.buttons.add(save).tooltip(lib.t("Save to game library", "保存至游戏蓝图库"));
        }, error -> {
            if (dialog.isShown()) {
                dialog.hide();
                lib.error(error);
            }
        });
    }
}
