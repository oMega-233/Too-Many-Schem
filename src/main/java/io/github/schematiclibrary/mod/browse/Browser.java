package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.event.FocusListener;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Dialog;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WrapTable;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Reflect;
import io.github.schematiclibrary.files.ArchiveMode;
import io.github.schematiclibrary.mod.BlockPalette;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.edit.Details;
import io.github.schematiclibrary.mod.manage.Management;
import io.github.schematiclibrary.mod.browse.BrowseEntry.SavedText;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.input.Binding;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog;

/** One filter and grid implementation for the stock library and isolated management snapshots. */
public final class Browser {
    private final Library lib;
    private final BaseDialog dialog;
    private final BrowseIndex index;
    private final BrowseQuery query;
    private final boolean local;
    private final Runnable changed = () -> index(false);
    private final List<BrowseEntry> rows;
    private ScrollPane pane, tagPane;
    private TextField search, maxWidth, maxHeight;
    private Label count;
    private Table chips;
    private BlockPicker.Results content;
    private List<String> stockTags = List.of();
    private List<BrowseEntry> batchResults = List.of();
    private BatchSelection selection;
    private Table batchMenu;
    private CardGrid grid;
    private BlockPicker picker;
    private boolean showPicker;
    private boolean expanded, nativeChange, extracting, submit, open;
    private volatile int extractionSession;
    private int nativeRows;
    private float scroll;
    private SchematicInput justSaved;

    public static void install(Library lib) {
        if (lib.browser()) new Browser(lib);
        else if (lib.history()) new ArchiveHook(lib);
        if (lib.browser() || lib.history()) {
            Dialogs.shortcuts(Vars.ui.schematics, () -> lib.undo(() -> {}),
                lib.browser() ? () -> ClipboardPreview.show(lib) : null);
        }
    }

    private Browser(Library lib, BaseDialog dialog, Snapshot actions) {
        this.lib = lib;
        this.dialog = dialog;
        local = actions == null;
        index = new BrowseIndex(lib.catalog(), Vars.content::block, actions != null && actions.compact());
        query = index.query;
        rows = index.rows;
        showPicker = lib.filters();
        dialog.hidden(() -> {
            open = submit = false;
            justSaved = null;
            if (batchMenu != null) batchMenu.remove();
            selection = null;
            batchMenu = null;
            extractionSession++;
            scroll = pane.getScrollY();
            grid.release();
        });
        // Enter belongs to the focused search, even when the same query is still extracting.
        dialog.addCaptureListener(new FocusListener() {
            @Override public void keyboardFocusChanged(FocusEvent event, Element actor, boolean focused) {
                if (actor == search && !focused) submit = false;
            }
        });
        // Consume the event before TextField releases focus. A frame-level keyTap can
        // be gone by the time the game update runs, particularly while a map is paused.
        dialog.addCaptureListener(new InputListener() {
            @Override public boolean keyDown(InputEvent event, KeyCode key) {
                if (!open || Dialogs.top() != dialog) return false;
                if (selection != null && (key == KeyCode.escape || key == KeyCode.back)) {
                    toggleBatch();
                    event.stop();
                    return true;
                }
                if (!search.hasKeyboard()) return false;
                if (key == Binding.chat.value.key) {
                    submit = true;
                    filter(false);
                } else if (key == KeyCode.down) {
                    grid.focusResults(search);
                    if (!grid.hasKeyboard()) return false;
                } else return false;
                event.stop();
                return true;
            }
        });
    }

    private Browser(Library lib) {
        this(lib, Vars.ui.schematics, null);
        dialog.shown(() -> {
            open = true;
            mount();
            lib.onChange(changed);
            lib.reopen();
        });
        dialog.hidden(() -> lib.removeListener(changed));
        Events.on(Details.Saved.class, event -> {
            if (!open) return;
            justSaved = event.input();
            checkSaved();
        });
        Events.on(EventType.WorldLoadEvent.class, e -> {
            scroll = 0;
            expanded = false;
            reset();
        });
        Events.run(EventType.Trigger.update, () -> {
            if (open) update();
        });
    }

    /** Management supplies the snapshot and extra card actions. No native hooks or global event handlers. */
    public record Snapshot(Supplier<Path> root, boolean compact, BiConsumer<Table, SchematicInput> actions,
                           Map<SchematicInput, String> unsupported) {}

    public static Browser files(Library lib, BaseDialog host, Snapshot actions) {
        var browser = new Browser(lib, host, actions);
        browser.mountFiles(actions);
        return browser;
    }

    private void mountFiles(Snapshot actions) {
        open = true;
        var bar = dialog.cont.table().growX().padBottom(4).get();
        dialog.cont.row();
        bar.image(Icon.zoom);
        search = bar.field("", ignored -> searchChanged()).name("library-search").growX().get();
        search.setMessageText("@schematic.search");
        search.setProgrammaticChangeEvents(false);
        search.clicked(KeyCode.mouseRight, () -> {
            search.clearText();
            searchChanged();
        });
        var tagRow = dialog.cont.table().growX().height(42).get().left();
        dialog.cont.row();
        tagRow.add("@schematic.tags").padRight(4);
        tagPane = tagRow.pane(Styles.noBarPane, t -> {}).height(42).scrollY(false).growX().get();
        pane = dialog.cont.pane(t -> {}).scrollX(false).grow().get();
        grid = new CardGrid(lib, pane, actions);
        mountControls();
        content.name = actions.compact() ? "additions-grid" : "target-grid";
        dialog.shown(this::focus);
    }

    public void replace(List<SchematicInput> files) {
        replace(files, false);
    }

    public void replace(List<SchematicInput> files, boolean scrollToTop) {
        scroll = scrollToTop ? 0 : pane.getScrollY();
        index.replace(files);
        tags();
        apply(false);
    }

    static ScrollPane nativePane(SchematicsDialog dialog) {
        return (ScrollPane)dialog.cont.getChildren().find(actor -> actor instanceof ScrollPane);
    }

    private void mount() {
        if (grid != null) grid.release();
        pane = nativePane(Vars.ui.schematics);
        search = dialog.cont.find(actor -> actor instanceof TextField);
        tagPane = dialog.cont.find(actor -> actor instanceof ScrollPane && actor != pane);
        // The stock Enter handler would otherwise place its stale first result before
        // the filtered grid gets a chance to resolve the current selection.
        Reflect.set(SchematicsDialog.class, dialog, "firstSchematic", null);
        grid = new CardGrid(lib, Vars.ui.schematics, pane);
        grid.selecting(selection);
        search.setText(query.rawText());
        search.setCursorPosition(query.rawText().length());
        Reflect.set(SchematicsDialog.class, dialog, "search", query.rawText());
        Reflect.set(SchematicsDialog.class, dialog, "rebuildPane", (Runnable)this::searchChanged);
        stockTags = nativeTags();
        Reflect.set(SchematicsDialog.class, dialog, "rebuildTags", (Runnable)this::nativeTagChange);
        mountControls();
        index(true);
        focus();
    }

    private void mountControls() {
        pane.setWidget(grid);
        content = new BlockPicker.Results() {
            @Override public void layout() {
                super.layout();
                fitNavigation(showPicker ? BlockPalette.panelWidth * picker.scaleX : 0);
            }
        };
        arc.scene.ui.layout.Cell<?> body = dialog.cont.getCell(pane);
        body.setElement(content);
        showResults();
        ((Table)search.parent).marginLeft(10);
        ((Table)search.parent).getCell(search).minWidth(0).padLeft(8);
        toolbar((Table)search.parent);
        Table tagRow = (Table)tagPane.parent;
        tagRow.button(Icon.downOpen, Styles.emptyTogglei, () -> {
            expanded = !expanded;
            tags();
        }).checked(b -> expanded).size(42).tooltip(lib.t("Expand or collapse tags", "展开或折叠标签"));
    }

    private List<String> nativeTags() {
        Seq<String> tags = Reflect.get(SchematicsDialog.class, dialog, "tags");
        return List.of(tags.toArray(String.class));
    }

    private void nativeTagChange() {
        // The tag manager selects a tag by clicking its usage count. Consume that
        // command before a later stock setup can apply a second, hidden filter.
        Seq<String> selected = Reflect.get(SchematicsDialog.class, dialog, "selectedTags");
        if (selected.any()) {
            query.tags.clear();
            query.tag(selected.first(), false);
            selected.clear();
            if (open) apply(true);
        } else {
            var next = nativeTags();
            submit = false;
            query.editTags(stockTags, next);
            stockTags = next;
            nativeChange = true;
        }
        if (open) tags();
    }

    private void searchChanged() {
        if (!open) return;
        if (!query.rawText().equals(search.getText())) {
            query.search(search.getText());
            var matches = filter(true);
            if (showPicker) picker.recount(matches);
        }
    }

    private void update() {
        // setup() rebuilds both scroll panes on resize and on stock imports.
        if (content.parent != dialog.cont) {
            scroll = pane.getScrollY();
            nativeChange |= nativeRows != Vars.schematics.all().size;
            mount();
        }
        if (Dialogs.top() != dialog) {
            submit = false;
            return;
        }
        if (nativeChange) {
            nativeChange = false;
            lib.refresh();
        }
    }

    private void focus() {
        Core.app.post(() -> {
            if (open && Dialogs.top() == dialog && !grid.hasKeyboard() && !Core.scene.hasField()) {
                search.requestKeyboard();
            }
        });
    }

    private void index(boolean mounting) {
        if (!open) return;
        if (!mounting) scroll = pane.getScrollY();
        nativeRows = Vars.schematics.all().size;
        index.replace(lib.inputs(), Vars.schematics.all(), lib::input);
        tags();
        apply(false);
    }

    private void checkSaved() {
        if (justSaved == null) return;
        var entry = index.entry(justSaved);
        if (entry == null || query.pending(entry)) return;
        justSaved = null;
        if (!query.matches(entry)) {
            Vars.ui.showInfoFade(lib.t("Saved. Hidden by the current filters.", "已保存，当前筛选条件隐藏了这张蓝图。"));
        }
    }

    private void apply(boolean queryChanged) {
        var matches = filter(queryChanged);
        rebuildChips();
        if (showPicker) picker.refresh(matches);
    }

    /** Text edits only change the matches and prospective counts, not the block controls. */
    private List<BrowseEntry> filter(boolean queryChanged) {
        if (queryChanged) submit = false;
        List<SavedText> pending = new ArrayList<>();
        int failures = 0;
        if (query.searching() && !query.scopes.isEmpty()) {
            for (var row : rows) {
                boolean failed = false;
                for (var scope : query.scopes) {
                    var field = scope.field(row);
                    if (field.pending()) pending.add(field);
                    failed |= field.failed();
                }
                if (failed) failures++;
            }
        }
        if (!pending.isEmpty() && !extracting) {
            extracting = true;
            int session = extractionSession;
            lib.async(() -> pending.stream().takeWhile(item -> session == extractionSession)
                .map(SavedText::extract).toList(), extracted -> {
                extracting = false;
                extracted.forEach(SavedText.Extraction::publish);
                if (open) {
                    scroll = pane.getScrollY();
                    apply(false);
                }
            }, error -> {
                extracting = submit = false;
                lib.error(error);
            });
        }
        var results = index.matches();
        boolean waiting = !pending.isEmpty() || local && !lib.ready();
        batchResults = waiting ? List.of() : results;
        if (selection != null) selection.results(results);
        count.setText(results.size() + " / " + rows.size() + (waiting ? " …" : "")
            + (failures == 0 ? "" : " [orange]! " + failures));
        if (grid.set(results)) {
            if (queryChanged) scroll = 0;
        } else {
            scroll = pane.getScrollY();
        }
        checkSaved();
        pane.validate();
        pane.setScrollY(scroll);
        pane.updateVisualScroll();
        if (submit && !waiting) {
            submit = false;
            if (Dialogs.top() == dialog) grid.submit();
        }
        return results;
    }

    private void toolbar(Table row) {
        row.table(scope -> {
            scope.check(lib.t("Messages", "信息板"), null).name("search-messages")
                .checked(b -> query.scopes.contains(BrowseQuery.Scope.MESSAGES)).padRight(10)
                .tooltip(lib.t("Search message text", "搜索信息板内容")).get().clicked(() -> {
                    query.toggle(BrowseQuery.Scope.MESSAGES);
                    apply(true);
                });
            scope.check("Mlog", null).name("search-code").checked(b -> query.scopes.contains(BrowseQuery.Scope.CODE))
                .tooltip(lib.t("Search processor code", "搜索处理器代码")).get().clicked(() -> {
                    query.toggle(BrowseQuery.Scope.CODE);
                    apply(true);
                });
        }).padLeft(8).padRight(8);
        // Keep the native search field wide enough to type into on a small window.
        boolean wrap = Core.graphics.getWidth() < Scl.scl(local ? (lib.history() ? 1060 : 905) : 570);
        if (wrap) row.row();
        var actions = row.table().growX().colspan(wrap ? 3 : 1).get();
        count = actions.add("").padLeft(6).padRight(4).growX().get();
        if (lib.filters()) {
            actions.button(Icon.filter, Styles.emptyTogglei, () -> {
                scroll = pane.getScrollY();
                showPicker = !showPicker;
                showResults();
                apply(false);
                if (!showPicker) focus();
            }).name("toggle-block-filter").size(42).checked(b -> showPicker)
                .tooltip(lib.t("Block filter", "方块筛选"));
        } else {
            actions.button(Icon.resize, Styles.emptyi, () -> {
                var menu = new Popup();
                dimensions(menu.cont);
                menu.showAt(actions.find("size-filter"));
            }).name("size-filter").size(42).tooltip(lib.t("Maximum size", "最大尺寸"));
        }
        if (local && lib.history()) archiveChoice(lib, actions);
        actions.defaults().size(42);
        actions.button(Icon.eraser, Styles.emptyi, this::reset).tooltip(lib.t("Reset all filters", "重置全部筛选"));
        if (local) {
            actions.button(Icon.refresh, Styles.emptyi, () -> lib.refresh()).tooltip(lib.t("Refresh files", "刷新文件"));
            actions.button(Icon.paste, Styles.emptyi, () -> ClipboardPreview.show(lib))
                .tooltip(lib.t("Preview clipboard", "预览剪贴板"));
            if (lib.editor()) {
                actions.button(Icon.add, Styles.emptyi, () -> Details.show(lib, null, null))
                    .tooltip(lib.t("New schematic", "新建蓝图"));
            }
            if (lib.history()) {
                Management.undoHint(lib, actions.button(Icon.undo, Styles.emptyi, () -> lib.undo(() -> {})).get());
            }
            actions.button(lib.t("Batch", "批量操作"), Icon.downOpen, Styles.flatTogglet, 18f, this::toggleBatch)
                .name("batch-toggle").width(130).checked(b -> selection != null)
                .disabled(b -> selection == null && batchResults.isEmpty());
        }
        row.row();
        chips = row.table().colspan(wrap ? 3 : 4).left().growX().get();
    }

    private void toggleBatch() {
        if (selection == null) {
            var batch = new BatchSelection();
            selection = batch;
            batch.results(batchResults);
            batchMenu = new Table(Styles.black9);
            batchMenu.name = "batch-menu";
            batchMenu.table(row -> {
                row.check("", null).name("batch-select-all").checked(b -> batch.count() == batch.size())
                    .size(40).get().clicked(() -> batch.all(batch.count() != batch.size()));
                row.label(() -> lib.t("Selected  ", "已选  ") + batch.count() + " / " + batch.size())
                    .name("batch-count").growX();
            }).growX().row();
            for (var action : BatchDialog.Action.values()) {
                batchMenu.button(action.title(lib), action.icon(), Styles.flatt, 24, () -> {
                    var selected = batch.selected();
                    if (!selected.isEmpty()) new BatchDialog(lib, action, selected, rows, () -> {
                        if (selection == batch) toggleBatch();
                    }).show();
                }).name("batch-" + action.key()).disabled(b -> batchResults.isEmpty() || batch.count() == 0)
                    .growX().height(42).with(button -> button.marginLeft(12)).row();
            }
        } else {
            selection = null;
            batchMenu = null;
        }
        grid.selecting(selection);
        showResults();
        dialog.requestKeyboard();
    }

    private void dimensions(Table actions) {
        actions.add(lib.t("Max", "最大")).padRight(4);
        maxWidth = dimensionField(actions, query.width, true);
        actions.add(" × ");
        maxHeight = dimensionField(actions, query.height, false);
        actions.button(Icon.rotate, Styles.clearTogglei, () -> {
            query.rotate = !query.rotate;
            apply(true);
        }).checked(b -> query.rotate).name("size-rotate").size(40)
            .tooltip(lib.t("Allow a quarter turn", "允许旋转 90°"));
    }

    private void showResults() {
        if (showPicker && picker == null) picker = new BlockPicker(lib, query, rows, () -> apply(true), this::dimensions);
        content.show(pane, showPicker ? picker : null, batchMenu);
        // Dialog defaults to 3 units of padding on both its stack and content cells.
        var body = dialog.cont.getCell(content);
        body.padRight(showPicker ? -3 - dialog.getMarginRight() / Scl.scl() : 3)
            .padBottom(showPicker ? -3 - dialog.getMarginBottom() / Scl.scl() : 3);
    }

    private void fitNavigation(float right) {
        // BaseDialog overlays Back and Import. Move the original pair just enough
        // to clear the palette and scale together only when a full pair cannot fit.
        float width = Core.scene.getWidth() / Scl.scl();
        var buttons = dialog.buttons;
        float span = local ? 432 : buttons.getPrefWidth() / Scl.scl();
        float scale = Math.min(1f, (width - right - 28) / span);
        buttons.setOrigin(Align.bottomLeft);
        buttons.setTransform(scale != 1f);
        buttons.setScale(scale);
        buttons.setTranslation(Scl.scl(Math.min(0, width - right - 14 - scale * (width + span) / 2)), 0);
    }

    public static void archiveChoice(Library lib, Table bar) {
        bar.button(b -> {
            b.image(Icon.folderSmall).padRight(4);
            b.label(() -> lib.archiveMode() == ArchiveMode.APPEND_ARCHIVED_EXTENSION ? ".archived" : "_archive");
            b.image(Icon.downOpenSmall).padLeft(4);
        }, Styles.flatt, () -> Browser.archiveMenu(lib, bar.find("archive-method")))
            .name("archive-method").height(38).padRight(4).tooltip(lib.t("Archive method", "归档方式"));
    }

    private static void archiveMenu(Library lib, Element anchor) {
        var menu = new Popup();
        for (ArchiveMode mode : ArchiveMode.values()) {
            boolean suffix = mode == ArchiveMode.APPEND_ARCHIVED_EXTENSION;
            menu.cont.button(suffix ? lib.t("Append .archived", "追加 .archived 后缀")
                : lib.t("Move to _archive", "移至 _archive 文件夹"), Styles.flatTogglet, () -> {
                lib.archiveMode(mode);
                menu.hide();
            }).name(suffix ? "archive-suffix" : "archive-folder").checked(mode == lib.archiveMode())
                .growX().height(44).row();
        }
        menu.showAt(anchor);
    }

    /** A focused dropdown keeps the live results visible and closes on an outside press. */
    static class Popup extends Dialog {
        Popup() {
            super("");
            background(Tex.button);
            margin(8);
            setCentered(false);
            closeOnBack();
            addListener(new InputListener() {
                @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    if (x < 0 || x > getWidth() || y < 0 || y > getHeight()) hide();
                    return false;
                }
            });
        }

        @Override protected void drawStageBackground(float x, float y, float width, float height) {}

        void showAt(Element anchor) {
            var point = anchor.localToStageCoordinates(new Vec2());
            show(Core.scene, null);
            setPosition(point.x, point.y >= getHeight() ? point.y - getHeight() : point.y + anchor.getHeight());
            keepInStage();
        }
    }

    private void reset() {
        query.clear();
        if (picker != null) picker.clearSearch();
        if (maxWidth != null) {
            maxWidth.clearText();
            maxHeight.clearText();
        }
        if (!open) return;
        search.setText("");
        if (local) Reflect.set(SchematicsDialog.class, dialog, "search", "");
        tags();
        apply(true);
        focus();
    }

    private void rebuildChips() {
        chips.clearChildren();
        if (query.blocks.isEmpty()) return;
        chips.pane(Styles.noBarPane, strip -> {
            strip.left().defaults().height(36).padRight(3);
            FilterButtons.blocks(strip, query, () -> apply(true));
        }).height(40).growX().scrollY(false);
        chips.button(Icon.cancel, Styles.emptyi, () -> {
            query.blocks.clear();
            apply(true);
        }).size(38).tooltip(lib.t("Clear blocks", "清空方块"));
    }

    private void tags() {
        var labels = new LinkedHashSet<String>();
        labels.addAll(stockTags);
        for (var row : rows) labels.addAll(row.tags);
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
            var button = FilterButtons.tag(label, query, () -> {
                tags();
                apply(true);
            });
            if (expanded) button.getLabelCell().minWidth(0).ellipsis(true);
            buttons.add(button).height(38).pad(2).wrapLabel(false)
                .tooltip(label + "\n" + lib.t("Left click to include · Right click to exclude", "左键包含 · 右键排除"));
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

    private TextField dimensionField(Table row, int value, boolean horizontal) {
        var field = row.field(value == 0 ? "" : String.valueOf(value), input -> size(input, horizontal))
            .name(horizontal ? "size-width" : "size-height").width(76).height(38)
            .maxTextLength(6).valid(Browser::dimension)
            .tooltip(horizontal ? lib.t("Maximum occupied width", "最大占用宽度") :
                lib.t("Maximum occupied height", "最大占用高度")).get();
        field.setMessageText(horizontal ? lib.t("W", "宽") : lib.t("H", "高"));
        field.setProgrammaticChangeEvents(false);
        field.clicked(KeyCode.mouseRight, () -> {
            field.clearText();
            size("", horizontal);
        });
        return field;
    }

    private static boolean dimension(String value) {
        return value.isEmpty() || value.matches("[1-9][0-9]{0,5}");
    }

    private void size(String value, boolean horizontal) {
        if (!dimension(value)) return;
        int max = value.isEmpty() ? 0 : Integer.parseInt(value);
        if (horizontal) query.width = max;
        else query.height = max;
        apply(true);
    }
}
