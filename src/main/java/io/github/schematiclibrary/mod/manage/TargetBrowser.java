package io.github.schematiclibrary.mod.manage;

import arc.scene.event.Touchable;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.Browser;
import io.github.schematiclibrary.mod.manage.ReviewSession.Source;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.util.List;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.manage.Management.literal;

/** Browse all target files, including singletons, without redirecting the stock library. */
final class TargetBrowser extends BaseDialog {
    private final Library lib;
    private final Browser filter;
    private Source source;
    private boolean busy, refreshOnClose, closeRequested;

    TargetBrowser(Library lib, Source source, Consumer<Boolean> refreshReview) {
        super(lib.t("Browse target library", "浏览目标库"));
        this.lib = lib;
        this.source = source;
        cont.touchable(() -> busy ? Touchable.disabled : Touchable.childrenOnly);
        cont.table(header -> {
            ReviewPanel.rootLabel(header, () -> this.source.root(), "").padRight(14);
            Browser.archiveChoice(lib, header);
            header.button(Icon.refresh, Styles.emptyi, this::reload).size(44f).tooltip(lib.t("Refresh files", "刷新文件"));
        }).growX().pad(6).row();
        filter = Browser.files(lib, this, false, this::preview, this::archive);
        filter.replace(source.files());
        addCloseButton();
        HistoryDialog.undoButton(lib, buttons, this::undo).disabled(b -> busy || lib.nextUndo() == null);
        Dialogs.shortcuts(this, this::undo, this::paste);
        hidden(() -> refreshReview.accept(refreshOnClose));
    }

    // Keep the parent locked until the file operation settles. Even a cancelled undo must
    // return through hidden so the comparison can pick up rules edited in a nested dialog.
    @Override public void hide() {
        if (busy) closeRequested = true;
        else super.hide();
    }

    private void finished() {
        busy = false;
        // A failed mutation may have published some files. Discard the parent's snapshot
        // after any file operation, but retain it for navigation and clipboard rule edits.
        refreshOnClose = true;
        if (closeRequested) hide();
    }

    private void preview(SchematicInput file) {
        if (!file.structurallyReadable()) {
            Vars.ui.showInfo(literal(file.issues().getFirst().detail()));
            return;
        }
        var dialog = new BaseDialog(lib.schematicTitle(file));
        ReviewCanvas.addSingle(dialog, lib, file);
        dialog.addCloseButton();
        dialog.show();
    }

    private void paste() {
        if (!busy) ReviewDialog.paste(lib, source, ReviewDialog.Mode.CLIPBOARD, refresh -> {
            if (refresh && isShown()) reload();
        });
    }

    private void archive(SchematicInput file) {
        if (busy) return;
        busy = true;
        var mode = lib.archiveMode();
        lib.write(store -> store.archive(List.of(file), source.root(), mode), () -> {
            replace(new Source(source.root(), source.files().stream().filter(f -> f != file).toList()));
            Vars.ui.showInfoFade(lib.t("Archived", "已归档"));
        }, this::failure);
    }

    private void undo() {
        if (busy) return;
        busy = true;
        HistoryDialog.undo(lib, this::reload, this::finished);
    }

    private void reload() {
        busy = true;
        if (closeRequested) {
            finished();
            return;
        }
        var target = Management.target(lib);
        if (target.root().equals(lib.root())) {
            lib.refresh(() -> replace(Management.current(lib)), this::failure);
        } else {
            var session = lib.reviews();
            lib.async(() -> session.load(target, new ReviewSession.Job()), this::replace, this::failure);
        }
    }

    private void failure(Throwable error) {
        finished();
        lib.error(error);
    }

    private void replace(Source next) {
        source = next;
        if (!closeRequested) filter.replace(source.files());
        finished();
    }
}
