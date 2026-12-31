package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.event.FocusListener;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Dialog;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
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
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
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
    private final List<BrowseEntry> rows;
    private final TagBar tags;
    private final HiddenFilters hiddenBlocks;
    private ScrollPane pane;
    private TextField search;
    private Label count;
    private Table body, chips;
    private BlockPicker.Results content;
    private List<BrowseEntry> batchResults = List.of();
    private BatchSelection selection;
    private Table batchMenu;
    private CardGrid grid;
    private BlockPicker picker;
    private boolean showPicker;
    private MobileBrowser mobile;
    private boolean nativeChange, extracting, submit, open;
    private volatile int extractionSession;
    private int nativeRows, prepared;
    private float scroll, toolbarWidth;
    private SchematicInput justSaved;

    public static void install(Library lib) {
        if (lib.browser()) new Browser(lib);
        else if (lib.history()) new ArchiveHook(lib);
        if (lib.browser() || lib.history()) {
            Dialogs.shortcuts(Vars.ui.schematics, () -> lib.undo(() -> {}),
                lib.browser() ? () -> Details.paste(lib) : null);
        }
    }

    private Browser(Library lib, BaseDialog dialog, Snapshot actions) {
        this.lib = lib;
        this.dialog = dialog;
        local = actions == null;
        index = new BrowseIndex(lib.catalog(), Vars.content::block, actions != null && actions.compact(), lib.filters());
        query = index.query;
        rows = index.rows;
        tags = new TagBar(lib, dialog, index, () -> {
            if (open) apply(true);
        });
        showPicker = lib.filters() && (!Vars.mobile || MobileBrowser.expanded());
        hiddenBlocks = local && lib.filters() ? HiddenFilters.blocks() : null;
        dialog.hidden(() -> {
            open = submit = false;
            justSaved = null;
            if (picker != null) picker.closeRange();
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
                if (mobile != null && showPicker && (key == KeyCode.escape || key == KeyCode.back)) {
                    if (!picker.closeRange()) togglePicker();
                    event.stop();
                    return true;
                }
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
        StockBrowser.install(Vars.ui.schematics, this::buildShell);
        lib.onChange(() -> {
            prepared = 0;
            if (open) index(false);
        });
        dialog.shown(() -> {
            if (Vars.mobile) showPicker = lib.filters() && MobileBrowser.expanded();
            tags.open();
            restoreDefaults();
            open = true;
            mount();
            lib.reopen();
        });
        if (lib.editor()) Events.on(Details.Saved.class, event -> {
            if (!open) return;
            justSaved = event.input();
            checkSaved();
        });
        Events.on(EventType.WorldLoadEvent.class, e -> {
            scroll = 0;
            if (picker != null) picker.followMap(true);
            reset();
        });
        Events.run(EventType.Trigger.update, () -> {
            if (open) update();
            else if (prepared < lib.inputs().size()) prepareEntries();
        });
    }

    // Decoding labels and counting tiles touches host content. Spread that work
    // over idle frames, and let replace() resolve any missing revisions on open.
    private void prepareEntries() {
        var inputs = lib.inputs();
        long end = System.nanoTime() + 1_000_000L;
        do {
            var input = inputs.get(prepared++);
            index.prepare(input, lib.nativeFor(input));
        } while (prepared < inputs.size() && System.nanoTime() < end);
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
        tags.mount(buildShell());
        grid = new CardGrid(lib, pane, actions);
        mountControls();
        content.name = actions.compact() ? "additions-grid" : "target-grid";
        dialog.shown(this::focus);
    }

    /** Construct the stock search and tag rows with an empty viewport for CardGrid. */
    private ScrollPane buildShell() {
        if (local) {
            dialog.cont.clear();
            dialog.cont.top();
        }
        var bar = dialog.cont.table().growX().padBottom(4).get();
        dialog.cont.row();
        bar.image(Icon.zoom);
        if (local) {
            search = Reflect.get(SchematicsDialog.class, dialog, "searchField");
            bar.add(search).growX();
        } else {
            search = bar.field("", ignored -> searchChanged()).name("library-search").growX().get();
            search.setMessageText("@schematic.search");
            search.setProgrammaticChangeEvents(false);
            search.clicked(KeyCode.mouseRight, () -> {
                search.clearText();
                searchChanged();
            });
        }
        var tagRow = dialog.cont.table().growX().height(42).get().left();
        dialog.cont.row();
        tagRow.add("@schematic.tags").padRight(4);
        var tagPane = tagRow.pane(Styles.noBarPane, t -> {}).height(42).scrollY(false).fillX();
        pane = dialog.cont.pane(t -> {}).scrollX(false).grow().get();
        return tagPane.get();
    }

    public void replace(List<SchematicInput> files) {
        replace(files, false);
    }

    public void replace(List<SchematicInput> files, boolean scrollToTop) {
        scroll = scrollToTop ? 0 : pane.getScrollY();
        index.replace(files);
        tags.rebuild();
        apply(false);
    }

    static ScrollPane nativePane(SchematicsDialog dialog) {
        return (ScrollPane)dialog.cont.getChildren().find(actor -> actor instanceof ScrollPane);
    }

    private void mount() {
        if (grid != null) grid.release();
        pane = nativePane(Vars.ui.schematics);
        search = dialog.cont.find(actor -> actor instanceof TextField);
        tags.mount(dialog.cont.find(actor -> actor instanceof ScrollPane && actor != pane));
        // The stock Enter handler would otherwise place its stale first result before
        // the filtered grid gets a chance to resolve the current selection.
        Reflect.set(SchematicsDialog.class, dialog, "firstSchematic", null);
        grid = new CardGrid(lib, Vars.ui.schematics, pane);
        grid.selecting(selection);
        search.setText(query.rawText());
        search.setCursorPosition(query.rawText().length());
        Reflect.set(SchematicsDialog.class, dialog, "search", query.rawText());
        Reflect.set(SchematicsDialog.class, dialog, "rebuildPane", (Runnable)this::searchChanged);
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
                if (!Vars.mobile) fitNavigation(showPicker ? BlockPalette.panelWidth * picker.scaleX : 0);
            }
        };
        body = new Table();
        chips = body.table().name("library-filters").growX().minWidth(0).padLeft(10).padRight(local && !Vars.mobile ? TagBar.helpWidth : 6).get();
        body.row();
        body.add(content).grow();
        if (Vars.mobile) {
            if (mobile != null) mobile.remove();
            mobile = new MobileBrowser(dialog, lib, this::togglePicker);
        } else if (local) body.addChild(tags.help().visible(() -> selection == null));
        Cell<?> slot = dialog.cont.getCell(pane);
        slot.setElement(body);
        showResults();
        ((Table)search.parent).marginLeft(10);
        ((Table)search.parent).getCell(search).minWidth(0).padLeft(8);
        toolbar((Table)search.parent);
    }

    private void nativeTagChange() {
        submit = false;
        if (tags.nativeChange()) nativeChange = true;
    }

    private void searchChanged() {
        if (!open) return;
        if (!query.rawText().equals(search.getText())) {
            query.search(search.getText());
            var matches = filter(true);
            if (showPicker) picker.updateAvailability(matches);
        }
    }

    private void update() {
        // setup() rebuilds both scroll panes on resize and on stock imports.
        if (body.parent != dialog.cont) {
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
        if (Vars.mobile) {
            dialog.requestKeyboard();
            return;
        }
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
        prepared = lib.inputs().size();
        tags.syncNative();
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

    private void blockChanged() {
        picker.updateFilters(filter(true));
        rebuildChips();
    }

    private void apply(boolean queryChanged) {
        var matches = filter(queryChanged);
        rebuildChips();
        if (showPicker) picker.refresh(matches);
    }

    /** Text edits update matches and dim unavailable blocks without rebuilding the palette. */
    private List<BrowseEntry> filter(boolean queryChanged) {
        if (queryChanged) {
            submit = false;
            extractionSession++;
        }
        String needle = query.searchText();
        List<SavedText> pending = new ArrayList<>();
        int failures = 0;
        if (query.searching() && !query.scopes.isEmpty()) {
            for (var row : rows) {
                boolean failed = false;
                for (var scope : query.scopes) {
                    var field = scope.field(row);
                    if (field.pending(needle)) pending.add(field);
                    failed |= field.failed();
                }
                if (failed) failures++;
            }
        }
        if (!pending.isEmpty() && !extracting) {
            extracting = true;
            int session = extractionSession;
            lib.async(() -> {
                var results = new ArrayList<SavedText.Extraction>();
                for (var item : pending) {
                    var result = item.extract(needle, () -> session != extractionSession);
                    if (result == null) break;
                    results.add(result);
                }
                return results;
            }, extracted -> {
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
        // Input and disk callbacks can change the list after the scene's last act().
        grid.bindWindow();
        if (submit && !waiting) {
            submit = false;
            if (Dialogs.top() == dialog) grid.submit();
        }
        return results;
    }

    private void scopes(Table row) {
        row.table(scope -> {
            scope.check(lib.t("Messages", "信息板"), null).name("search-messages")
                .checked(b -> query.scopes.contains(BrowseQuery.Scope.MESSAGES)).padRight(10)
                .get().clicked(() -> {
                    query.toggle(BrowseQuery.Scope.MESSAGES);
                    apply(true);
                });
            scope.check("Mlog", null).name("search-code").checked(b -> query.scopes.contains(BrowseQuery.Scope.CODE))
                .get().clicked(() -> {
                    query.toggle(BrowseQuery.Scope.CODE);
                    apply(true);
                });
        }).padLeft(8).padRight(8);
    }

    private void toolbar(Table row) {
        if (Vars.mobile) {
            touchToolbar(row);
            return;
        }
        scopes(row);
        // Keep the native search field wide enough to type into on a small window.
        boolean wrap = Core.graphics.getWidth() < Scl.scl(local ? (lib.history() ? 1140 : 965) : 570);
        if (wrap) row.row();
        var actions = row.table().growX().colspan(wrap ? 3 : 1).get();
        count = actions.add("").padLeft(6).padRight(12).growX().get();
        if (lib.filters()) {
            actions.button(Icon.filter, Styles.emptyTogglei, this::togglePicker).name("toggle-block-filter").size(42).padRight(6).checked(b -> showPicker)
                .tooltip(lib.t("Block filter", "方块筛选"));
        }
        if (local && lib.history()) archiveChoice(lib, actions);
        actions.defaults().size(42).padLeft(4);
        actions.button(Icon.eraser, Styles.emptyi, this::reset).tooltip(lib.t("Reset all filters", "重置全部筛选"));
        if (local) {
            actions.button(Icon.refresh, Styles.emptyi, () -> lib.refresh()).tooltip(lib.t("Refresh files", "刷新文件"));
            actions.button(Icon.paste, Styles.emptyi, () -> Details.paste(lib)).name("preview-clipboard").padLeft(12)
                .tooltip(lib.t("Preview clipboard", "预览剪贴板"));
            if (lib.editor()) {
                actions.button(Icon.add, Styles.emptyi, () -> Details.show(lib, null, null))
                    .tooltip(lib.t("New schematic", "新建蓝图"));
            }
            if (lib.history()) {
                Management.undoHint(lib, actions.button(Icon.undo, Styles.emptyi, () -> lib.undo(() -> {})).get());
            }
            actions.button(button -> {
                button.margin(0);
                button.add(lib.t("Batch", "批量操作")).padRight(8);
                button.image(Icon.downOpenSmall).size(20).update(icon ->
                    icon.setDrawable(selection == null ? Icon.downOpenSmall : Icon.upOpenSmall));
            }, Styles.flatTogglet, this::toggleBatch)
                .name("batch-toggle").width(132).padLeft(12).checked(b -> selection != null)
                .disabled(b -> selection == null && batchResults.isEmpty());
        }
    }

    private void togglePicker() {
        if (mobile != null && selection != null) toggleBatch();
        scroll = pane.getScrollY();
        showPicker = !showPicker;
        if (!showPicker) picker.closeRange();
        showResults();
        apply(false);
        if (!showPicker) focus();
    }

    private void touchToolbar(Table row) {
        Element zoom = row.getChildren().first();
        zoom.clicked(() -> {
            var popup = new Popup();
            scopes(popup.cont);
            popup.showAt(zoom);
        });
        count = new Label("");
        var controls = row.table().get();
        // The stock resize callback skips covered dialogs. Reflow only our controls,
        // preserving the field, selection and grid even when a detail view is on top.
        Runnable resize = () -> {
            float width = Core.scene.getWidth() / Scl.scl();
            if (width == toolbarWidth && controls.hasChildren()) return;
            toolbarWidth = width;
            controls.clearChildren();
            zoom.touchable = width < 890 ? Touchable.enabled : Touchable.disabled;
            controls.table(t -> touchActions(t, width));
            if (local) MobileBrowser.fitButtons(dialog, width, lib.filters());
        };
        resize.run();
        controls.update(resize);
    }

    private void touchActions(Table row, float width) {
        boolean medium = width >= 660, regular = width >= 500;
        if (width >= 890) scopes(row);
        row.add(count).padLeft(8).padRight(6);
        row.defaults().size(48);
        row.button(Icon.eraser, Styles.emptyi, this::reset);
        if (!local) return;
        if (regular) row.button(Icon.paste, Styles.emptyi, () -> Details.paste(lib)).name("preview-clipboard");
        if (medium && lib.editor()) row.button(Icon.add, Styles.emptyi, () -> Details.show(lib, null, null));
        if (width > 1000 && lib.history()) row.button(Icon.undo, Styles.emptyi, () -> lib.undo(() -> {}));
        if (regular) row.button(lib.t("Batch", "批量"), Styles.flatTogglet, this::toggleBatch)
            .name("batch-toggle").width(74).checked(b -> selection != null).disabled(b -> selection == null && batchResults.isEmpty());
        row.button(Icon.menu, Styles.emptyi, () -> {
            var menu = new Popup();
            var options = menu.cont;
            options.defaults().width(234).height(48);
            if (!regular) {
                options.button(lib.t("Batch", "批量操作"), () -> { menu.hide(); toggleBatch(); })
                    .disabled(b -> selection == null && batchResults.isEmpty()).name("batch-toggle").row();
                options.button(lib.t("Clipboard", "剪贴板"), Icon.paste, () -> { menu.hide(); Details.paste(lib); }).row();
            }
            if (!medium && lib.editor()) options.button(lib.t("New schematic", "新建蓝图"), Icon.add,
                () -> { menu.hide(); Details.show(lib, null, null); }).row();
            if (lib.history()) {
                if (width <= 1000) options.button(lib.t("Undo", "撤销"), Icon.undo, () -> { menu.hide(); lib.undo(() -> {}); }).row();
                archiveChoice(lib, options);
                options.row();
            }
            options.button(lib.t("Refresh", "刷新"), Icon.refresh, () -> { menu.hide(); lib.refresh(); });
            menu.showAt(row.find("library-menu"));
        }).name("library-menu");
    }

    private void toggleBatch() {
        if (selection == null) {
            if (mobile != null && showPicker) togglePicker();
            var batch = new BatchSelection();
            selection = batch;
            batch.results(batchResults);
            batchMenu = new Table(Styles.black);
            batchMenu.touchable = Touchable.enabled;
            batchMenu.name = "batch-menu";
            batchMenu.table(row -> {
                row.label(() -> lib.t("Selected ", "已选 ") + batch.count() + "/" + batch.size())
                    .name("batch-count").padLeft(10).fontScale(.85f).growX();
                row.button(button -> button.label(() -> batch.count() == batch.size()
                    ? lib.t("Deselect all", "全不选") : lib.t("Select all", "全选")).fontScale(.85f).color(Pal.accent),
                    Styles.flatt, () -> batch.all(batch.count() != batch.size()))
                    .name("batch-select-all").width(116).height(40).disabled(button -> batch.size() == 0);
            }).growX().row();
            for (var action : BatchAction.values()) {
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

    private void showResults() {
        if (showPicker && picker == null) picker = new BlockPicker(lib, query, rows, this::blockChanged, hiddenBlocks);
        if (local && showPicker) picker.followMap(false);
        if (mobile != null) {
            content.show(pane, null, null);
            mobile.show(showPicker ? picker : batchMenu);
            return;
        }
        content.show(pane, showPicker ? picker : null, batchMenu);
        // Dialog defaults to 3 units of padding on both its stack and content cells.
        dialog.cont.getCell(body).padRight(showPicker ? -3 - dialog.getMarginRight() / Scl.scl() : 3)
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

    private void restoreDefaults() {
        tags.restoreDefaults();
        if (hiddenBlocks != null) {
            for (String key : hiddenBlocks.labels()) query.block(key, BrowseQuery.Range.absent);
        }
    }

    private void reset() {
        query.clear();
        restoreDefaults();
        if (!open) return;
        search.setText("");
        if (local) Reflect.set(SchematicsDialog.class, dialog, "search", "");
        tags.rebuild();
        apply(true);
        focus();
    }

    private void rebuildChips() {
        chips.clearChildren();
        if (query.blocks.isEmpty()) return;
        chips.pane(Styles.noBarPane, strip -> {
            strip.left().defaults().height(36).padRight(3);
            FilterButtons.blocks(strip, query, key -> {
                if (!showPicker) {
                    if (mobile != null && selection != null) toggleBatch();
                    showPicker = true;
                    showResults();
                    picker.refresh(filter(false));
                }
                picker.pin(key);
            }, () -> apply(true));
        }).height(BlockPicker.chipHeight).growX().scrollY(false);
    }
}
