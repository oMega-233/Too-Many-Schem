package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.event.Touchable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import io.github.schematiclibrary.mod.BlockPalette;
import io.github.schematiclibrary.mod.Library;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/** An overlay outside the scrolling viewport. Opening a tool never reallocates grid columns. */
final class MobileBrowser extends WidgetGroup {
    private static final String key = "schematic-library-filter-expanded";
    private final ImageButton toggle;
    private Table panel;

    static boolean expanded() { return Core.settings.getBool(key, false); }

    MobileBrowser(BaseDialog dialog, Library lib, boolean local, Runnable change) {
        touchable = Touchable.childrenOnly;
        setFillParent(true);
        toggle = new ImageButton(Icon.filter, Styles.defaulti);
        toggle.name = "toggle-block-filter";
        if (lib.filters()) {
            addChild(toggle);
            new HoldClick(toggle, KeyCode.mouseLeft, change, () -> {
                change.run();
                Core.settings.put(key, panel instanceof BlockPicker);
            });
            toggle.update(() -> toggle.setChecked(panel instanceof BlockPicker));
        }
        if (local) {
            float width = Core.scene.getWidth() / Scl.scl();
            float size = Math.min(210, (width - (lib.filters() ? 140 : 28)) / 2);
            if (dialog.buttons.getChildren().size == 2) {
                for (var cell : dialog.buttons.getCells()) cell.width(size);
                dialog.buttons.invalidateHierarchy();
            }
        }
        dialog.addChild(this);
    }

    void show(Table next) {
        if (panel != null) panel.remove();
        panel = next;
        if (next != null) {
            if (next instanceof BlockPicker) next.name = "block-sidebar";
            addChild(next);
        }
        invalidateHierarchy();
    }

    @Override public void layout() {
        toggle.setSize(Scl.scl(54));
        toggle.setPosition(width - Scl.scl(8), Scl.scl(9), Align.bottomRight);
        if (panel == null) return;
        boolean filter = panel instanceof BlockPicker;
        float w = Scl.scl(BlockPalette.panelWidth), h = panel.getPrefHeight();
        float scale = Math.min(1, Math.min((width - Scl.scl(16)) / w, (height - Scl.scl(filter ? 76 : 100)) / h));
        panel.setSize(w, h);
        int anchor = filter ? Align.bottomRight : Align.topRight;
        panel.setOrigin(anchor);
        panel.setTransform(scale != 1f);
        panel.setScale(scale);
        panel.setPosition(width - Scl.scl(8), filter ? Scl.scl(70) : height - Scl.scl(96), anchor);
    }
}
