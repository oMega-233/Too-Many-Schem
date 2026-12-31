package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import io.github.schematiclibrary.mod.Library;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.manage.Management.literal;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** In-game folder selection with direct path entry and asynchronous directory listing. */
final class FolderDialog extends BaseDialog {
    private final Library lib;
    private final TextField path;
    private final Table entries = new Table();
    private int request;

    FolderDialog(Library lib, String title, Path initial, Consumer<Path> select) {
        super(title);
        setFillParent(false);
        this.lib = lib;
        var bar = new Table();
        bar.button(Icon.upOpen, () -> read(folder -> list(folder.getParent()))).size(48f);
        path = bar.field(initial.toString(), value -> {}).growX().height(48f).get();
        path.keyDown(arc.input.KeyCode.enter, () -> read(this::list));
        bar.button(Icon.rightOpen, () -> read(this::list)).size(48f);
        cont.add(bar).growX().row();
        cont.pane(t -> {
            t.button(lib.t("Game library", "游戏蓝图库"), () -> list(lib.root()));
            t.button(lib.t("Home", "主目录"), () -> list(Paths.get(System.getProperty("user.home"))));
            for (Path root : FileSystems.getDefault().getRootDirectories()) {
                t.button(root.toString(), () -> list(root)).minWidth(64f);
            }
        }).scrollY(false).growX().height(50).pad(5f).row();
        cont.pane(entries.top()).scrollX(false)
            .size(Math.min(760, Core.scene.getWidth()/Scl.scl()-60), Math.min(420, Core.scene.getHeight()/Scl.scl()-260));
        addCloseButton();
        buttons.button(lib.t("Select folder", "选择文件夹"), () -> read(folder -> {
            if (Files.isDirectory(folder)) {
                hide();
                select.accept(folder);
            } else {
                list(folder);
            }
        }));
        shown(() -> list(initial));
    }

    private void read(Consumer<Path> accept) {
        try {
            if (!path.getText().isBlank()) accept.accept(Paths.get(path.getText()).toAbsolutePath().normalize());
        } catch (InvalidPathException invalid) {
            lib.error(invalid);
        }
    }

    private void list(Path directory) {
        if (directory == null) return;
        int generation = ++request;
        path.setText(directory.toString());
        entries.clear();
        entries.add("@loading");
        lib.async(() -> {
            try (var stream = Files.list(directory)) {
                return stream.filter(Files::isDirectory).sorted().collect(immutableList());
            }
        }, folders -> {
            if (!isShown() || generation != request) return;
            entries.clear();
            for (Path folder : folders) {
                var cell = entries.button(literal(folder.getFileName()), Icon.folder, Styles.flatt,
                    () -> list(folder)).growX().height(44f);
                cell.get().getLabelCell().growX().minWidth(0f).padLeft(10f).ellipsis(true);
                cell.get().getLabel().setAlignment(Align.left);
                cell.row();
            }
        }, error -> {
            if (!isShown() || generation != request) return;
            entries.clear();
            entries.add(literal(error.getMessage())).wrap().growX();
        });
    }
}
