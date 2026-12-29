package io.github.schematiclibrary.mod;

import arc.Core;
import arc.func.Cons;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.io.JsonIO;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.IconSelectDialog;
import mindustry.ui.dialogs.SchematicsDialog;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/** Detail drafts and filtered selections share the same tag controls, but own their edits. */
public final class TagControls {
    public static final float height = 42f;

    private TagControls() {}

    public static List<String> read(String raw) {
        try {
            // The game's compact syntax permits unquoted numbers and '#' in labels.
            return List.of(JsonIO.read(String[].class, raw));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    public static void chip(Table chips, String label, Runnable remove) {
        chips.table(Tex.button, chip -> {
            chip.add(label).padRight(4).height(height).labelAlign(Align.center);
            if (remove != null) chip.button(Icon.cancelSmall, Styles.emptyi, remove)
                .name("draft-remove-tag").size(height).padRight(-9).padLeft(-9);
        });
    }

    public static void choose(Collection<String> available, Collection<String> common, Cons<String> add) {
        var choices = new LinkedHashSet<String>();
        Seq<String> stock = Reflect.get(SchematicsDialog.class, Vars.ui.schematics, "tags");
        for (String label : stock) choices.add(label);
        choices.addAll(available);
        choices.removeAll(common);
        var dialog = new BaseDialog("@schematic.addtag");
        dialog.setFillParent(false);
        dialog.addCloseButton();
        Cons<String> select = label -> {
            if (common.contains(label)) {
                Vars.ui.showInfo("@schematic.tagexists");
                return;
            }
            dialog.hide();
            add.get(label);
        };
        var list = dialog.cont.pane(pane -> {
            if (!choices.isEmpty()) pane.wrapTable(chips -> {
                chips.left().defaults().height(height).pad(2);
                for (String label : choices) {
                    chips.button(label, () -> select.get(label)).wrapLabel(false);
                }
            }).growX().row();
            pane.wrapTable(actions -> {
                actions.left().defaults().height(height).pad(2);
                actions.button("@schematic.texttag", Icon.add, () ->
                    Vars.ui.showTextInput("@schematic.addtag", "", "", select))
                    .name("draft-text-tag").wrapLabel(false).get().getLabelCell().padLeft(4);
                actions.button("@schematic.icontag", Icon.add, () -> new IconSelectDialog(false).show(code -> {
                    if (code > 0) select.get(Character.toString(code));
                })).name("draft-icon-tag").wrapLabel(false).get().getLabelCell().padLeft(4);
            }).growX();
        }).scrollX(false);
        dialog.resized(true, () -> {
            float width = Core.scene.getWidth() / Scl.scl();
            list.maxWidth(Math.min(width - 50, width * (Core.graphics.isPortrait() ? 1f : .8f)))
                .maxHeight(Core.scene.getHeight() / Scl.scl() - 170);
            dialog.invalidateHierarchy();
        });
        dialog.show();
    }
}
