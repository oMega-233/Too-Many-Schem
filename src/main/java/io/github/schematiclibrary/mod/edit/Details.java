package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.Events;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.input.KeyCode;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.display.DisplayOverlay;
import io.github.schematiclibrary.mod.manage.Management;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.input.Binding;
import mindustry.ui.FileChooser;
import mindustry.ui.dialogs.BaseDialog;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/** A window owns one document and its temporary graphics. No live buildings or input plans. */
public final class Details extends BaseDialog {
    final Library lib;
    final SchematicDraft draft;
    final boolean editable, nativeMetadata, pasted;
    final Path libraryRoot;
    final String problem;
    final DetailCanvas canvas;
    final DetailHud hud;
    final DetailSummary summary;
    final ConfigDialogs config;
    SchematicInput source;
    Connections connections;
    Schematic preview;
    int previewX, previewY;
    private boolean ownedPreview, saving, leaveAfterLabels;
    private DisplayOverlay display;
    private List<Piece> displaySource;
    private final Map<Integer, MschSchematic.Tile> displayTiles = new HashMap<>();
    private final Map<Integer, Transform> directions = new HashMap<>();

    public static void show(Library lib, Schematic schematic, SchematicInput input) {
        open(lib, schematic, input, null);
    }

    public static void paste(Library lib) {
        Dialogs.readClipboard(lib, input -> show(lib, null, input));
    }

    public static void preview(Library lib, SchematicInput input, Path root) {
        open(lib, null, input, root);
    }

    private static void open(Library lib, Schematic schematic, SchematicInput input, Path previewRoot) {
        try {
            new Details(lib, schematic, input, previewRoot).show();
        } catch (Exception ex) {
            lib.error(ex);
        }
    }

    private Details(Library lib, Schematic schematic, SchematicInput input, Path previewRoot) throws IOException {
        super("");
        this.lib = lib;
        this.source = input;
        pasted = previewRoot == null && input != null && input.source().isEmpty();
        boolean incomplete = input != null && !input.structurallyReadable();
        if (incomplete && schematic == null) throw new IOException(t("Unreadable schematic", "无法读取蓝图"));
        MschSchematic layout = input != null && !incomplete ? input.schematic().orElseThrow()
            : schematic == null ? null : NativeLayout.snapshot(schematic);
        Set<String> missing = new LinkedHashSet<>();
        draft = new SchematicDraft(layout, name -> {
            var block = Vars.content.block(name);
            if (block != null) return NativeLayout.shape(block);
            missing.add(name);
            return new Piece.Shape(name, 1, true, false, false);
        });
        problem = incomplete ? t("Native preview only · original could not be decoded", "原文件无法完整读取，仅显示游戏预览")
            : !missing.isEmpty() ? t("Missing blocks", "缺失方块") + " · " + String.join(", ", missing)
            : layout != null && !ContentBindings.canEdit(layout)
                ? t("Missing or invalid content bindings · read only", "内容映射缺失或无效 · 只读")
            : input != null && input.formatVersion() == 0 ? t("Legacy MSCH · read only", "旧版蓝图 · 只读") : "";
        libraryRoot = previewRoot == null ? lib.root() : previewRoot;
        editable = previewRoot == null && lib.editor() && problem.isEmpty();
        // The layout switch must leave the stock title, description and tags usable.
        nativeMetadata = previewRoot == null && !lib.editor() && input != null && lib.writable(input)
            && ContentBindings.canEditMetadata(schematic, input);
        preview = schematic;
        if (preview == null && input != null) {
            preview = lib.decode(input);
            ownedPreview = true;
        }
        connections = new Connections(draft);
        config = new ConfigDialogs(this);
        canvas = new DetailCanvas(this);
        summary = new DetailSummary(this);
        hud = new DetailHud(this);
        title.setEllipsis(true);
        cont.setClip(true);
        cont.add(canvas).grow();
        addChild(hud);
        hud.navigation();
        keyDown(this::shortcut);
        addListener(new InputListener() {
            @Override public boolean keyUp(InputEvent event, KeyCode key) {
                return !Vars.mobile && canvas.release(key);
            }
        });
        shown(() -> {
            canvas.fit();
            canvas.requestTexture();
            if (layout != null && lib.displays()) startDisplay(layout, true);
        });
        hidden(() -> {
            if (display != null) display.dispose();
            display = null;
            releasePreview();
            canvas.requestTexture();
            if (Core.scene.getScrollFocus() == canvas) Core.scene.setScrollFocus(null);
        });
    }

    String t(String en, String zh) { return lib.t(en, zh); }
    String name() {
        return nativeMetadata ? preview.name() : draft.state().tags().getOrDefault("name", t("New schematic", "新建蓝图"));
    }
    String status() { return display == null ? "" : display.status(); }
    boolean busy() { return saving; }
    void info(String text) { Vars.ui.showInfoFade(text); }

    private void releasePreview() {
        if (preview != null && ownedPreview) lib.disposePreview(preview);
        preview = null;
    }

    private void startDisplay(MschSchematic layout, boolean animate) {
        if (display != null) display.dispose();
        display = animate && source != null ? new DisplayOverlay(source, null, true)
            : DisplayOverlay.forLayout(layout, null, animate);
        displaySource = draft.state().pieces();
        remapDisplay();
    }

    private void remapDisplay() {
        if (display == null) return;
        displayTiles.clear();
        directions.clear();
        for (Piece p : draft.state().pieces()) {
            displayTiles.put(p.id(), p.toTile(0, 0));
            directions.put(p.id(), p.orientation());
        }
        display.updateTiles(displayTiles.values());
    }

    void drawDisplay(float x, float y, float scale) {
        if (display == null) return;
        // A child dialog may commit the first edit. Keep the last pixels until it returns.
        if (Dialogs.top() != this) {
            display.suspend();
            return;
        }
        display.drawAt(x, y, scale, i -> displayTiles.get(displaySource.get(i).id()), i -> {
            Piece before = displaySource.get(i);
            return before.orientation().inverse().then(directions.getOrDefault(before.id(), before.orientation()));
        });
        display.drawBadge(0, 0, 1f);
    }

    void rePreview() {
        try {
            if (!draft.state().pieces().isEmpty()) startDisplay(draft.document(), false);
        } catch (IOException e) {
            lib.error(e);
        }
    }

    @FunctionalInterface
    interface Mutation { void run() throws IOException; }

    boolean change(Mutation mutation) {
        if (!editable || saving) return false;
        var before = draft.state();
        try {
            mutation.run();
        } catch (IOException | RuntimeException e) {
            lib.error(e);
            return false;
        }
        if (draft.state() == before) return true;
        if (display != null) display.freeze();
        if (draft.state().pieces().equals(before.pieces())) {
            summary.rebuild();
            return true;
        }
        remapDisplay();
        Connections previous = connections;
        connections = new Connections(draft);
        var affected = connections.changedTargets(previous);
        if (!affected.isEmpty()) canvas.warnLinks(affected);
        releasePreview();
        if (!draft.state().pieces().isEmpty()) {
            try {
                preview = NativeLayout.decode(draft.encode(false));
                previewX = draft.bounds().left();
                previewY = draft.bounds().bottom();
                ownedPreview = true;
            } catch (IOException | RuntimeException failure) {
                lib.error(failure);
            }
        }
        canvas.requestTexture();
        canvas.changed();
        summary.rebuild();
        return true;
    }

    void edit(Piece p) { edit(p, draft.state().tags()); }

    void edit(Piece p, Map<String, String> tags) {
        if (change(() -> draft.edit(p, tags))) canvas.configs.remember(p, draft.state());
    }

    private void shortcut(KeyCode key) {
        if (Dialogs.top() != this || Core.scene.hasField()) return;
        if (key == KeyCode.escape || key == KeyCode.back || key == Binding.menu.value.key) {
            if (!hud.visible) togglePanels();
            else if (!canvas.cancel()) leave();
        } else if (saving || Vars.mobile) return;
        else if (!Core.input.ctrl() && key == Binding.toggleMenus.value.key) {
            togglePanels();
        } else if (Core.input.ctrl()) {
            if (key == KeyCode.s) {
                save(Core.input.shift(), false);
                return;
            }
            if (!editable) return;
            switch (key) {
                case z -> change(draft::undo);
                case y -> change(draft::redo);
                case c -> canvas.copy();
                case v -> canvas.paste();
                case a -> canvas.selectAll();
            }
        } else if (!editable) {
            canvas.navigate(key);
        } else if (!hud.palette.shortcut(key)) {
            canvas.key(key);
        }
    }

    void togglePanels() {
        titleTable.visible = buttons.visible = hud.visible = !hud.visible;
        hud.navigation();
    }

    private void share(Consumer<byte[]> action) {
        try {
            action.accept(draft.shareBytes(source));
        } catch (IOException | RuntimeException failure) {
            lib.error(failure);
        }
    }

    void copyCode() {
        if (nativeMetadata || source == null && preview != null && !draft.dirty()) {
            // Native-only entries and the stock metadata dialog use the game's live copy.
            Core.app.setClipboardText(Vars.schematics.writeBase64(preview));
            info("@copied");
            return;
        }
        share(bytes -> {
            Core.app.setClipboardText(Base64.getEncoder().encodeToString(bytes));
            info("@copied");
        });
    }

    void compare() {
        if (temporary() && !draft.dirty()) Management.compareClipboard(lib, source);
        else share(bytes -> Management.compareClipboard(lib, SchematicInput.read(bytes, null)));
    }

    boolean temporary() { return pasted && source.source().isEmpty(); }

    void export() {
        // A batch preview shares the path of the original but may contain different bytes.
        var saved = source == null || ownedPreview ? preview : lib.nativeFor(source);
        if (!draft.dirty() && saved != null && saved.file != null) {
            Vars.ui.schematics.showExport(saved);
            return;
        }
        share(bytes -> FileChooser.export(name(), Vars.schematicExtension, file -> file.writeBytes(bytes)));
    }

    boolean metadata(Map<String, String> tags) {
        if (!change(() -> draft.apply(draft.state().pieces(), tags))) return false;
        if (canSaveLabels()) saveLabels(false);
        return true;
    }

    private boolean canSaveLabels() {
        return draft.labelsOnly() && source != null && lib.writable(source);
    }

    private void saveLabels(boolean exit) {
        saving = true;
        leaveAfterLabels = exit;
        lib.saveLabels(source, draft.state().tags().getOrDefault("labels", "[]"), saved -> {
            saving = false;
            if (saved == null) return;
            source = saved;
            draft.labelsSaved();
            if (leaveAfterLabels) hide();
            else {
                if (!ownedPreview) {
                    preview = lib.nativeFor(saved);
                    canvas.requestTexture();
                }
                summary.rebuild();
            }
            Events.fire(new Saved(saved));
        }, this::conflict);
    }

    void leave() {
        if (canvas.pending()) {
            canvas.cancel();
            return;
        }
        if (saving) {
            leaveAfterLabels = true;
            return;
        }
        if (canSaveLabels()) {
            saveLabels(true);
            return;
        }
        if (!draft.dirty()) {
            hide();
            return;
        }
        var dialog = new BaseDialog(t("Unsaved changes", "尚未保存更改"));
        dialog.setFillParent(false);
        dialog.cont.add(name()).width(460).wrap().center().pad(12).get().setAlignment(arc.util.Align.center);
        dialog.buttons.defaults().size(160, 54);
        dialog.buttons.button(t("Continue", "继续编辑"), dialog::hide);
        dialog.buttons.button(t("Discard", "放弃更改"), Icon.trash, () -> { dialog.hide(); hide(); });
        dialog.buttons.button("@save", Icon.save, () -> { dialog.hide(); save(false, true); });
        dialog.closeOnBack();
        dialog.show();
    }

    void save(boolean asCopy, boolean exit) {
        if (saving || canvas.pending()) return;
        if (temporary() && !asCopy && !draft.dirty()) {
            // Preserve the original frame, legacy data and configs even when editing is disabled.
            publish(source.rawBytes(), true, exit || !editable);
            return;
        }
        if (!editable) return;
        boolean copy = asCopy || source == null || !lib.writable(source);
        if (!draft.dirty() && !copy) return;
        if (!copy && canSaveLabels()) {
            saveLabels(exit);
            return;
        }
        if (draft.state().pieces().isEmpty()) {
            info(t("Cannot save an empty schematic", "无法保存空蓝图"));
            return;
        }
        if (copy || name().isBlank()) {
            Vars.ui.showTextInput(t("Save a copy", "另存为"), "@name", 128, name(), value -> {
                if (value.isBlank()) return;
                var tags = new LinkedHashMap<>(draft.state().tags());
                tags.put("name", value);
                if (copy) tags.remove("steamid");
                if (change(() -> draft.apply(draft.state().pieces(), tags))) saveDraft(copy, exit);
            });
        } else saveDraft(false, exit);
    }

    public record Saved(SchematicInput input) {}

    private void saveDraft(boolean copy, boolean exit) {
        try {
            byte[] bytes = draft.encode(copy);
            NativeLayout.verify(bytes, draft);
            publish(bytes, copy, exit);
        } catch (IOException | RuntimeException ex) {
            lib.error(ex);
        }
    }

    private void publish(byte[] bytes, boolean copy, boolean exit) {
        saving = true;
        lib.save(source, bytes, name(), copy, saved -> {
            saving = false;
            if (saved == null) return;
            source = saved;
            draft.saved();
            summary.rebuild();
            if (exit) hide();
            else info(t("Saved", "已保存") + " · " + name());
            Events.fire(new Saved(saved));
        }, this::conflict);
    }

    private void conflict() {
        saving = false;
        var fresh = lib.inputs().stream().filter(i -> i.source().equals(source.source())).findFirst().orElse(null);
        var prompt = new BaseDialog(t("Source file changed", "源文件已改变"));
        prompt.setFillParent(false);
        prompt.cont.add(t("Your edits are still here. Reload discards them.", "草稿仍在。重新加载会放弃草稿。")).pad(20);
        prompt.buttons.defaults().size(164, 54);
        prompt.buttons.button(t("Continue", "继续编辑"), prompt::hide);
        prompt.buttons.button(t("Save copy", "另存为"), () -> { prompt.hide(); save(true, false); });
        prompt.buttons.button(t("Reload", "重新加载"), () -> {
            prompt.hide();
            try {
                var replacement = new Details(lib, lib.nativeFor(fresh), fresh, null);
                hide();
                replacement.show();
            } catch (Exception ex) {
                lib.error(ex);
            }
        }).disabled(fresh == null || !fresh.structurallyReadable());
        prompt.closeOnBack();
        prompt.show();
    }
}
