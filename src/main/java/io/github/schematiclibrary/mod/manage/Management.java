package io.github.schematiclibrary.mod.manage;

import arc.func.Cons;
import arc.func.Prov;
import arc.scene.Element;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.fragments.MenuFragment.MenuButton;

import java.nio.file.Path;
import java.util.ArrayList;

public final class Management {
    // Only the current client session remembers this path. Never redirect the game's schematic index.
    private static Path selected;

    private Management() {}

    static ReviewSession.Source target(Library lib) {
        return new ReviewSession.Source(Vars.mobile || selected == null ? lib.root() : selected);
    }

    static ReviewSession.Source select(Path path) {
        selected = path;
        return new ReviewSession.Source(path);
    }

    static Path zipCache() {
        return Vars.dataDirectory.file().toPath().resolve("cache/schematic-library/incoming");
    }

    public static void install(Library lib) {
        var tools = new ArrayList<MenuButton>();
        tools.add(new MenuButton(lib.t("Find duplicates", "蓝图查重"), Icon.copy,
            () -> ReviewDialog.open(lib, ReviewDialog.Mode.DUPLICATES)));
        tools.add(new MenuButton(lib.t("Merge libraries", "合并蓝图库"), Icon.download,
            () -> ReviewDialog.open(lib, ReviewDialog.Mode.MERGE)));
        if (lib.history()) tools.add(new MenuButton(lib.t("Operation history", "操作历史"), Icon.list,
            () -> new HistoryDialog(lib).show()));

        if (Vars.mobile) {
            lib.read(store -> { IncomingZip.cleanup(zipCache()); return null; }, ignored -> {}, Log::err);
            Vars.ui.menufrag.addButton("@schematics", Icon.book, () -> {
                var menu = new BaseDialog("@schematics");
                menu.setFillParent(false);
                menu.cont.defaults().width(280).height(56).pad(3);
                menu.cont.button("@schematics", Icon.book, () -> {
                    menu.hide();
                    Vars.ui.schematics.show();
                }).row();
                for (var tool : tools) menu.cont.button(tool.text, tool.icon, () -> {
                    menu.hide();
                    tool.runnable.run();
                }).row();
                menu.addCloseButton();
                menu.show();
            });
            return;
        }
        var buttons = Vars.ui.menufrag.desktopButtons;
        if (buttons == null) return;
        var database = buttons.find(button -> "@database.button".equals(button.text));
        if (database == null || database.submenu == null) return;
        int position = database.submenu.indexOf(button -> "@schematics".equals(button.text)) + 1;
        for (var tool : tools) database.submenu.insert(position++, tool);
    }

    public static void compareClipboard(Library lib, SchematicInput input) {
        ReviewDialog.clipboard(lib, target(lib), input, ReviewDialog.Mode.CLIPBOARD, ignored -> {});
    }

    public static void undo(Library lib, Runnable done) {
        HistoryDialog.undo(lib, done);
    }

    static Cons<Table> hint(Prov<CharSequence> text) {
        return tip -> {
            tip.background(Styles.black9).margin(8f);
            tip.label(text).width(380).wrap();
        };
    }

    public static void undoHint(Library lib, Element button) {
        button.addListener(new Tooltip(hint(() -> HistoryDialog.summary(lib, true))));
    }

    static ReviewSession.Source current(Library lib) {
        return new ReviewSession.Source(lib.root(), lib.inputs());
    }

    static String literal(Object text) {
        return String.valueOf(text).replace("[", "[[");
    }
}
