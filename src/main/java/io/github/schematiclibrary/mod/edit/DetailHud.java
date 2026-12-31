package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.Events;
import arc.graphics.g2d.TextureRegion;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.scene.actions.Actions;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import io.github.schematiclibrary.mod.Library;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.ui.Styles;

/** Only editing actions float over the native dialog. Keep stock navigation in its button row. */
final class DetailHud extends WidgetGroup {
    private static final String paletteKey = "schematic-library-edit-palette";
    private final Table mobileTools = new Table();
    private ImageButton paletteButton;
    final BuildPalette palette;
    private final Details view;
    private final DetailButtons extensions;
    private final Table actions = new Table(Tex.pane), tools = new Table(), hints = new Table(Styles.black6);
    private String notice = "";
    private float lastWidth;
    private float lastRight;

    DetailHud(Details view) {
        this.view = view;
        extensions = new DetailButtons(view);
        Events.fire(extensions);
        touchable = Touchable.childrenOnly;
        setFillParent(true);
        addChild(actions);
        addChild(hints);
        hints.touchable = Touchable.disabled;
        hints.label(this::hint).wrap().width(360).pad(7);
        hints.visible(() -> !hint().isEmpty());
        palette = view.editable ? new BuildPalette(view) : null;
        if (palette != null) {
            addChild(palette);
            if (Vars.mobile) {
                palette.visible = Core.settings.getBool(paletteKey, true);
                mobileTools.defaults().size(52).padRight(4);
                mobileTools.button(Icon.cancel, Styles.defaulti, view.canvas::cancel)
                    .name("cancel-plans").visible(view.canvas::toolActive);
                mobileTools.button(Icon.ok, Styles.defaulti, view.canvas::confirmPlans)
                    .name("confirm-collapsed").visible(() -> !palette.visible && view.canvas.pending());
                paletteButton = new ImageButton(Icon.hammer, Styles.defaulti);
                paletteButton.name = "toggle-build-palette";
                paletteButton.clicked(() -> {
                    palette.visible = !palette.visible;
                    Core.settings.put(paletteKey, palette.visible);
                    invalidateHierarchy();
                });
                paletteButton.update(() -> paletteButton.setChecked(palette.visible));
                addChild(paletteButton);
                addChild(mobileTools);
            }
        }
        actions.margin(4, 10, 4, 10);
        actions.table(this::buildBar).right().row();
        actions.add(tools).right();
        rebuildTools();
    }

    private String hint() { return notice.isEmpty() ? view.canvas.hint() : notice; }

    void notice(String text) {
        notice = text;
        hints.clearActions();
        hints.actions(Actions.delay(2f), Actions.run(() -> notice = ""));
    }

    private String t(String en, String zh) { return view.t(en, zh); }

    private ImageButton button(Table table, Drawable icon, String label, Runnable command) {
        return table.button(icon, Styles.clearNonei, 26, command).size(42).tooltip(label).get();
    }

    private final Drawable turnLeft = mirroredRotate();

    private static Drawable mirroredRotate() {
        var region = new TextureRegion(Icon.rotate.getRegion());
        region.flip(true, false);
        return new TextureRegionDrawable(region);
    }

    private void buildBar(Table bar) {
        if (view.editable) {
            bar.button(Icon.undo, Styles.clearNonei, 26, () -> view.change(view.draft::undo))
                .size(42).tooltip("Ctrl + Z").disabled(b -> view.busy() || view.canvas.pending() || !view.draft.canUndo());
            bar.button(Icon.redo, Styles.clearNonei, 26, () -> view.change(view.draft::redo))
                .size(42).tooltip("Ctrl + Y").disabled(b -> view.busy() || view.canvas.pending() || !view.draft.canRedo());
        }
        if (view.editable || view.pasted) {
            bar.button(Icon.save, Styles.clearNonei, 26, () -> view.save(false, false))
                .name("save-schematic").size(42).tooltip("@save")
                .disabled(b -> view.busy() || view.canvas.pending() || !view.draft.dirty() && view.source != null && view.lib.writable(view.source));
        }
        if (view.editable) {
            button(bar, Icon.copy, t("Save copy", "另存为") + " · Ctrl + Shift + S", () -> view.save(true, false))
                .setDisabled(() -> view.busy() || view.canvas.pending());
        }
        if (view.pasted) {
            var compare = button(bar, Icon.zoom, t("Compare", "比较"), view::compare);
            compare.name = "compare-draft";
            compare.setDisabled(() -> view.busy() || view.canvas.pending() || view.draft.state().pieces().isEmpty());
        }
        if (view.lib.displays()) button(bar, Icon.play, t("Render a still", "重新预览静帧"), view::rePreview)
            .setDisabled(() -> view.canvas.pending() || view.draft.state().pieces().isEmpty());
        bar.button(Icon.infoCircle, Styles.clearNonei, 26, view.summary::toggle).size(42).tooltip(tip -> {
            tip.background(Styles.black9).margin(8);
            tip.add(t("Toggle schematic information", "显示或隐藏蓝图信息")).row();
            if (view.source != null && view.source.source().isPresent()) {
                tip.add(Library.relativePath(view.libraryRoot, view.source)).width(340).wrap().row();
            }
            tip.label(view::status).wrap().width(340);
        });
        if (!Vars.mobile) button(bar, Icon.eyeOff, t("Hide panels · Esc to restore", "隐藏面板 · Esc 恢复"), view::togglePanels);
    }

    void rebuildTools() {
        tools.clearChildren();
        var canvas = view.canvas;
        if (view.editable) {
            if (canvas.linking != null) {
                button(tools, Icon.cancel, t("Stop linking", "退出连接"), canvas::cancel);
                if (Connections.range(NativeLayout.block(canvas.linking)) > 0) {
                    button(tools, Icon.eraser, t("Clear links", "清空连接"), canvas::clearLinks);
                }
            } else {
                tools.button(turnLeft, Styles.clearNonei, Icon.rotate.imageSize() / Scl.scl(), () -> canvas.turn(1))
                    .name("turn-left").size(42).tooltip(t("Turn left", "左转")).disabled(b -> !canvas.canTurn());
                button(tools, Icon.rotate, t("Turn right", "右转"), () -> canvas.turn(3))
                    .setDisabled(() -> !canvas.canTurn());
                button(tools, Icon.flipX, t("Mirror horizontally", "左右镜像"), () -> canvas.flip(false))
                    .setDisabled(() -> !canvas.canFlip());
                button(tools, Icon.flipY, t("Mirror vertically", "上下镜像"), () -> canvas.flip(true))
                    .setDisabled(() -> !canvas.canFlip());
            }
        }
        tools.button(Icon.resize, Styles.clearNonei, 26, canvas::fit).size(42).tooltip(tip -> {
            boolean bound = KeyBind.all.contains(b -> b.value.key == KeyCode.home
                || b.value.min == KeyCode.home || b.value.max == KeyCode.home);
            tip.background(Styles.black9).margin(8).add(t("Fit", "适应窗口") + (bound ? "" : " · " + KeyCode.home));
        });
        button(tools, Icon.link, t("Trace · upstream / downstream / off", "追踪 · 上游 / 下游 / 关闭"), canvas::cycleLinks);
        if (view.preview != null && io.github.schematiclibrary.mod.inspect.Inspection.hasBridges(view.preview)) {
            tools.row();
            tools.check(t("Hide bridges", "隐藏桥连线"), !canvas.showBridges, hidden -> canvas.showBridges = !hidden)
                .colspan(6).right().pad(4).name("hide-bridges").tooltip(t("Hover a bridge to highlight its chain", "悬停桥时仍高亮所在链"));
        }
        if (view.editable && canvas.linking == null) {
            tools.row();
            if (!canvas.selection.isEmpty()) {
                button(tools, Icon.move, t("Move", "移动"), canvas::move);
                button(tools, Icon.copy, t("Copy region", "复制选区"), canvas::copy);
                button(tools, Icon.trash, "@delete", canvas::eraseSelection);
            }
            if (canvas.hasCopy()) button(tools, Icon.paste, t("Paste region", "粘贴选区"), canvas::paste)
                .setDisabled(() -> Vars.mobile && canvas.pending());
        }
        invalidateHierarchy();
    }

    // Use the native button sizes unless the two panels would hide block information.
    // Scale both around the same right edge, including their hit targets.
    private float panelScale() {
        if (palette == null || Vars.mobile) return 1f;
        float available = Core.scene.getHeight() - Scl.scl(38);
        return Math.min(1f, available / (actions.getPrefHeight() + Scl.scl(4) + palette.minimumHeight()));
    }

    float paletteTop() {
        if (Vars.mobile) return Core.scene.getHeight() - Scl.scl(112) - actions.getPrefHeight();
        return (Core.scene.getHeight() - Scl.scl(38)) / panelScale() - actions.getPrefHeight() - Scl.scl(4);
    }

    float reservation() {
        if (Vars.mobile) return 0;
        return visible ? Math.max(actions.getPrefWidth(), palette == null ? 0 : palette.getPrefWidth()) * panelScale() : 0;
    }

    void navigation() {
        float width = Core.scene.getWidth() / Scl.scl();
        float right = palette == null || !visible ? 0 : Vars.mobile ? 60 : palette.footprintWidth() * panelScale();
        if (width == lastWidth && right == lastRight) return;
        lastWidth = width;
        lastRight = right;
        int count = 4 + extensions.extra.size();
        float size = Math.min(Core.graphics.isPortrait() ? 150 : 210, (width - right - 40) / count);
        var row = view.buttons;
        row.clearChildren();
        // Keep the default centered buttons unless the actual block grid covers their right edge.
        row.marginRight(Math.max(0, 2 * right + count * size + 28 - width));
        row.defaults().size(size, 64);
        navigationButtons(true);
        // Keep all labels on one line. At large UI scales omit the icons as a group
        // only if a localized label would otherwise wrap inside its stock button.
        float pixels = Scl.scl(size);
        if (row.getChildren().contains(button -> button.getPrefWidth() > pixels)) {
            row.clearChildren();
            navigationButtons(false);
            for (var button : row.getChildren()) {
                var label = ((TextButton)button).getLabel();
                float extra = button.getPrefWidth() - label.getPrefWidth();
                if (button.getPrefWidth() > pixels) label.setFontScale((pixels-extra-2)/label.getPrefWidth());
            }
        }
        row.invalidateHierarchy();
    }

    private void navigationButtons(boolean icons) {
        navigationButton("@back", icons ? Icon.left : null, view::leave);
        var copy = navigationButton(t("Copy code", "复制蓝图码"), icons ? Icon.paste : null, view::copyCode);
        copy.name = "copy-schematic";
        copy.setDisabled(() -> view.canvas.pending() || view.draft.state().pieces().isEmpty());
        var export = navigationButton("@editor.export", icons ? Icon.upload : null, view::export);
        export.name = "export-schematic";
        export.setDisabled(() -> view.canvas.pending() || view.preview == null || !view.problem.isEmpty());
        navigationButton("@edit", icons ? Icon.edit : null, view.config::metadata)
            .setDisabled(() -> !(view.editable || view.nativeMetadata) || view.busy());
        for (var button : extensions.extra) {
            button.getLabel().setFontScale(1f);
            view.buttons.add(button);
        }
    }

    private TextButton navigationButton(String key, Drawable icon, Runnable action) {
        var row = view.buttons;
        TextButton button = (icon == null ? row.button(key, action) : row.button(key, icon, action)).get();
        button.getLabel().setWrap(false);
        return button;
    }

    @Override public void layout() {
        actions.pack();
        if (Vars.mobile) {
            actions.setPosition(0, getHeight() - Scl.scl(36), Align.topLeft);
        } else actions.setPosition(getWidth(), getHeight() - Scl.scl(38), Align.topRight);
        float scale = panelScale();
        actions.setOrigin(Align.topRight);
        actions.setTransform(scale != 1f);
        actions.setScale(scale);
        if (palette != null) {
            palette.pack();
            if (Vars.mobile) {
                palette.setPosition(getWidth(), Scl.scl(70), Align.bottomRight);
                paletteButton.setSize(Scl.scl(52));
                paletteButton.setPosition(getWidth()-Scl.scl(6), Scl.scl(12), Align.bottomRight);
                mobileTools.pack();
                mobileTools.setPosition(Scl.scl(6), Scl.scl(76));
            } else palette.setPosition(getWidth(), 0, Align.bottomRight);
            palette.setOrigin(Align.bottomRight);
            palette.setTransform(scale != 1f);
            palette.setScale(scale);
        }
        navigation();
        hints.pack();
        hints.setPosition((getWidth() - reservation())/2, Scl.scl(84), Align.bottom);
    }
}
