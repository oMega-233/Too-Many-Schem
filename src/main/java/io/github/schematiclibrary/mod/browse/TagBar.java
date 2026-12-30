package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.graphics.Color;
import arc.input.KeyCode;
import arc.scene.event.Touchable;
import arc.scene.ui.Button;
import arc.scene.ui.ImageButton;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WrapTable;
import arc.struct.Seq;
import arc.util.Reflect;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog;

import java.util.LinkedHashSet;
import java.util.List;

/** Tag presentation for all browsers. Only the live library owns defaults and the tag manager. */
final class TagBar {
    private final Library lib;
    private final BaseDialog dialog;
    private final BrowseIndex index;
    private final BrowseQuery query;
    private final Runnable changed;
    private static final String expandKey = "schematic-library-tags-expanded";
    private static final String helpKey = "schematic-library-filter-help";
    private final HiddenFilters defaults;
    private ScrollPane tagPane;
    private List<String> stockTags = List.of();
    private boolean expanded, helpPinned, dismissHover;

    TagBar(Library lib, BaseDialog dialog, BrowseIndex index, Runnable changed) {
        this.lib = lib;
        this.dialog = dialog;
        this.index = index;
        this.query = index.query;
        this.changed = changed;
        defaults = dialog instanceof SchematicsDialog ? HiddenFilters.tags() : null;
        open();
    }

    @SuppressWarnings("unchecked") // Arc exposes the existing pencil cell as a raw Cell.
    void mount(ScrollPane pane) {
        tagPane = pane;
        var row = (Table)pane.parent;
        if (dialog instanceof SchematicsDialog stock) {
            // A stock resize can reconstruct the original pencil and its click handler.
            ImageButton old = row.find(e -> e instanceof ImageButton b && b.getStyle().imageUp == Icon.pencilSmall);
            var pencil = new ImageButton(Icon.pencilSmall);
            pencil.name = "edit-tags";
            pencil.clicked(() -> new TagManager(stock, lib, defaults, this::toggle, this::showTag).show());
            if (old == null) row.add(pencil).size(42).pad(2).tooltip("@schematic.edittags");
            else row.getCell(old).setElement(pencil);
        }
        var arrow = new ImageButton(Icon.downOpen, Styles.emptyTogglei);
        row.add(arrow).name("expand-tags").size(42).checked(b -> expanded);
        new HoldClick(arrow, KeyCode.mouseLeft, () -> expand(false), () -> expand(true));
    }

    void open() {
        expanded = Core.settings.getBool(expandKey, false);
        helpPinned = Core.settings.getBool(helpKey, false);
        dismissHover = false;
    }

    private void expand(boolean remember) {
        expanded = !expanded;
        if (remember) Core.settings.put(expandKey, expanded);
        rebuild();
    }

    /** Overlay the results without adding a row or intercepting input outside the controls. */
    Table help() {
        var overlay = new Table().top().right();
        overlay.setFillParent(true);
        overlay.touchable = Touchable.childrenOnly;
        overlay.marginRight(8);
        var info = new Button(Styles.togglet);
        info.image(Icon.infoSmall).size(20);
        overlay.add(info).name("filter-help").size(36).right().padTop(2).row();
        String message = lib.t("""
            [accent]Tags[]
            Left-click to toggle
            Right-click to exclude
            [accent]Edit tags[]
            Drag to reorder
            Click a count to filter
            [accent]Arrow[]
            Click for this visit
            Hold to remember
            [accent]Info[]   Click to pin""", """
            [accent]标签[]　左键切换
            　　　　　右键排除
            [accent]编辑[]　拖动排序
            　　　　　点数量筛选
            [accent]箭头[]　短按仅本次
            　　　　　长按记住状态
            [accent]提示[]　点击固定或收起""");
        message += lib.filters()
            ? lib.t("\n[accent]Tags & blocks[]\nHold RMB to hide", "\n[accent]标签和方块[]\n长按右键切换默认隐藏")
            : lib.t("\n[accent]Tags[]\nHold RMB to hide", "\n[accent]标签[]　长按右键默认隐藏");
        var hints = overlay.table(Styles.black9).name("filter-hints").right().padTop(4).get();
        hints.margin(10);
        hints.add(message).fontScale(.88f).width(200).wrap();
        hints.visible = false;
        info.clicked(() -> {
            helpPinned = !helpPinned;
            dismissHover = !helpPinned;
            Core.settings.put(helpKey, helpPinned);
        });
        info.update(() -> {
            if (!info.hasMouse()) dismissHover = false;
            boolean visible = helpPinned || info.hasMouse() && !dismissHover;
            info.setChecked(visible);
            info.setColor(visible ? Pal.accent : Color.white);
            hints.visible = visible;
        });
        return overlay;
    }

    void restoreDefaults() {
        if (defaults != null) query.restoreHidden(defaults.labels());
    }

    private void showTag(String name) {
        query.tags.clear();
        restoreDefaults();
        query.tags.put(name, true);
        refresh();
    }

    private List<String> nativeTags() {
        Seq<String> tags = Reflect.get(SchematicsDialog.class, dialog, "tags");
        return List.of(tags.toArray(String.class));
    }

    void syncNative() {
        // Host setup discovers tags only once, before subsequent edits and imports.
        Reflect.invoke(SchematicsDialog.class, dialog, "checkTags", new Object[0]);
        stockTags = nativeTags();
        rebuild();
    }

    /** The manager's usage count requests a filter. Only edits require a file refresh. */
    boolean nativeChange() {
        Seq<String> selected = Reflect.get(SchematicsDialog.class, dialog, "selectedTags");
        if (selected.any()) {
            showTag(selected.first());
            selected.clear();
            return false;
        }
        var next = nativeTags();
        var edit = query.editTags(stockTags, next);
        if (edit != null) defaults.rename(edit.old(), edit.replacement());
        boolean reordered = edit == null && next.size() == stockTags.size() && !next.equals(stockTags);
        stockTags = next;
        rebuild();
        return !reordered;
    }

    private void refresh() {
        rebuild();
        changed.run();
    }

    private void toggle(String tag) {
        if (defaults.toggle(tag)) query.tags.put(tag, false);
        else query.tags.remove(tag, false);
        refresh();
    }

    void rebuild() {
        var labels = new LinkedHashSet<String>();
        labels.addAll(stockTags);
        for (var row : index.rows) labels.addAll(row.tags);
        labels.addAll(query.tags.keySet());
        // The native pane has only its initial width during show and resize.
        // Let Arc wrap at layout time, after the other controls have taken their space.
        Table buttons = expanded ? new WrapTable() {
            @Override protected void sizeChanged() {
                super.sizeChanged();
                float limit = getWidth() / Scl.scl() - 4;
                for (var cell : getCells()) cell.maxWidth(limit);
            }
        } : new Table();
        buttons.top().left();
        for (String label : labels) {
            var button = FilterButtons.tag(label, query, this::refresh, defaults == null ? null : () -> toggle(label));
            button.name = "tag-" + label;
            boolean hidden = defaults != null && defaults.contains(label);
            if (hidden) FilterButtons.mark(button.getLabel(), () -> true);
            if (expanded) button.getLabelCell().minWidth(0).ellipsis(true);
            buttons.add(button).height(38).pad(2).wrapLabel(false);
            if (expanded) Dialogs.showOverflow(button.getLabel());
        }
        var table = (Table)tagPane.parent;
        float maxHeight = expanded ? 3 * 42f : 42f;
        dialog.cont.getCell(table).minHeight(42).maxHeight(maxHeight);
        table.getCell(tagPane).minHeight(42).maxHeight(maxHeight);
        float x = tagPane.getScrollX(), y = tagPane.getScrollY();
        tagPane.setWidget(buttons);
        tagPane.setScrollingDisabled(expanded, !expanded);
        tagPane.validate();
        tagPane.setScrollX(x);
        tagPane.setScrollY(y);
        tagPane.updateVisualScroll();
        table.invalidateHierarchy();
    }
}
