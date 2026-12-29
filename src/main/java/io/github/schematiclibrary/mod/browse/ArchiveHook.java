package io.github.schematiclibrary.mod.browse;

import arc.Events;
import arc.scene.Element;
import arc.scene.ui.Button;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.util.Reflect;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.SchematicsDialog;
import mindustry.ui.dialogs.SchematicsDialog.SchematicImage;

/** Archive-only installation. Replace the native button, never append to its destructive listener. */
final class ArchiveHook {
    private final SchematicsDialog dialog = Vars.ui.schematics;
    private final Library lib;
    private final Runnable changed = this::rebuild;
    private Element first;
    private boolean open;

    ArchiveHook(Library lib) {
        this.lib = lib;
        dialog.shown(() -> {
            open = true;
            lib.onChange(changed);
            patch();
            lib.reopen();
        });
        dialog.hidden(() -> {
            open = false;
            first = null;
            lib.removeListener(changed);
        });
        Events.run(EventType.Trigger.update, () -> {
            if (open && Dialogs.top() == dialog) patch();
        });
    }

    private void rebuild() {
        Runnable stock = Reflect.get(SchematicsDialog.class, dialog, "rebuildPane");
        stock.run();
        patch();
    }

    private void patch() {
        var pane = Browser.nativePane(dialog);
        if (pane == null || !(pane.getWidget() instanceof Table table)) return;
        var cards = table.getChildren();
        if (cards.isEmpty() || cards.first() == first) return;
        first = cards.first();
        for (Element actor : cards) {
            if (!(actor instanceof Button card)) continue;
            SchematicImage image = card.find(child -> child instanceof SchematicImage);
            if (image == null) continue;
            Schematic s = Reflect.get(SchematicImage.class, image, "schematic");
            if (s.mod != null || s.file == null) continue;
            var local = lib.input(s);
            ImageButton remove = card.find(child -> child instanceof ImageButton b &&
                (b.getStyle().imageUp == Icon.trash || b.getStyle().imageUp == Icon.link && local != null));
            if (remove == null) continue;
            var archive = new ImageButton(Icon.trash, Styles.emptyi);
            archive.clicked(() -> {
                var input = lib.input(s);
                if (input != null && lib.writable(input)) lib.archive(input, () -> {});
                else Vars.ui.showInfo(lib.ready() ? lib.t("This file is read-only.", "此文件只读。") : "@loading");
            });
            Cell<?> cell = ((Table)remove.parent).getCell(remove);
            cell.setElement(archive).tooltip(lib.t("Archive", "归档"));
        }
    }
}
