package io.github.schematiclibrary.mod.browse;

import arc.scene.Element;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WrapTable;
import arc.struct.Seq;
import arc.util.Reflect;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog;

import java.util.LinkedHashSet;
import java.util.List;

/** Tag presentation for all browsers. Only the live library owns defaults and the stock tag manager. */
final class TagBar {
    private final Library lib;
    private final BaseDialog dialog;
    private final BrowseIndex index;
    private final BrowseQuery query;
    private final Runnable changed;
    private final HiddenTags defaults;
    private ScrollPane tagPane;
    private List<String> stockTags = List.of();
    private boolean expanded;

    TagBar(Library lib, BaseDialog dialog, BrowseIndex index, Runnable changed) {
        this.lib = lib;
        this.dialog = dialog;
        this.index = index;
        this.query = index.query;
        this.changed = changed;
        defaults = dialog instanceof SchematicsDialog ? HiddenTags.load() : new HiddenTags();
    }

    void mount(ScrollPane pane) {
        tagPane = pane;
        var row = (Table)pane.parent;
        if (dialog instanceof SchematicsDialog) {
            ImageButton pencil = row.find(e -> e instanceof ImageButton b && b.getStyle().imageUp == Icon.pencilSmall);
            if (pencil != null) pencil.clicked(this::extendManager);
        }
        row.button(Icon.downOpen, Styles.emptyTogglei, () -> {
            expanded = !expanded;
            rebuild();
        }).checked(b -> expanded).size(42).tooltip(lib.t("Expand or collapse tags · Right-click a tag to exclude it",
            "展开或折叠标签 · 右键标签可排除"));
    }

    void collapse() { expanded = false; }

    void restoreDefaults() { query.restoreHidden(defaults.labels()); }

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
            query.tags.clear();
            restoreDefaults();
            query.tags.put(selected.first(), true);
            selected.clear();
            refresh();
            return false;
        }
        var next = nativeTags();
        var edit = query.editTags(stockTags, next);
        if (edit != null) defaults.rename(edit.old(), edit.replacement());
        stockTags = next;
        rebuild();
        return true;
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

    private void extendManager() {
        if (!(Dialogs.top() instanceof BaseDialog manager) || manager == dialog) return;
        ScrollPane pane = manager.cont.find(e -> e instanceof ScrollPane);
        if (pane == null || !(pane.getWidget() instanceof Table list)) return;
        list.update(new Runnable() {
            private Element lastRow;
            @Override public void run() {
                var rows = list.getChildren();
                if (rows.isEmpty() || rows.peek() == lastRow) return;
                lastRow = rows.peek();
                decorate(list);
            }
        });
    }

    private void decorate(Table list) {
        // A native action or resize rebuilds the rows, including the trailing creation controls.
        var rows = list.getChildren();
        var lastRow = rows.peek();
        for (var row : rows) {
            if (row == lastRow || !(row instanceof Table group)) continue;
            for (var child : group.getChildren()) {
                if (!(child instanceof Table card)) continue;
                Label title = card.find(element -> element instanceof Label);
                if (title == null || !(title.parent instanceof Table text)) continue;
                String tag = title.getText().toString();
                text.row();
                text.check(lib.t("Hide by default", "默认隐藏"), null)
                    .name("hide-tag-" + tag).height(35).left()
                    .checked(button -> defaults.contains(tag)).get().clicked(() -> toggle(tag));
                FilterButtons.mark(title, () -> defaults.contains(tag));
            }
        }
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
            var button = FilterButtons.tag(label, query, this::refresh);
            boolean hidden = defaults.contains(label);
            if (hidden) FilterButtons.mark(button.getLabel(), () -> true);
            if (expanded) button.getLabelCell().minWidth(0).ellipsis(true);
            var cell = buttons.add(button).height(38).pad(2).wrapLabel(false);
            if (hidden) cell.tooltip(lib.t("Hidden by default", "默认隐藏"));
            else if (expanded) Dialogs.showOverflow(button.getLabel());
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
