package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.geom.Intersector;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Button;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.display.DisplayOverlay;
import io.github.schematiclibrary.mod.edit.ContentBindings;
import io.github.schematiclibrary.mod.edit.Details;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.util.Base64;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.SchematicsDialog;
import mindustry.ui.dialogs.SchematicsDialog.SchematicImage;

/** Keep the native card hierarchy and bind only rows inside or adjacent to the viewport. */
final class CardGrid extends WidgetGroup {
    private static final int cardWidth = 200, actionHeight = 50, padding = 4;
    private static final int columnWidth = cardWidth + 2 * padding;

    /** Bind one row above and below the visible rows, even after shrinking the result set. */
    record Window(int first, int end) {
        static Window around(int total, int columns, int top, int shown) {
            int rows = Math.ceilDiv(total, columns);
            int start = Math.clamp(top, 0, Math.max(0, rows - shown));
            return new Window(Math.max(0, start - 1) * columns, Math.min(total, (start + shown + 1) * columns));
        }
    }

    private final Library lib;
    private final SchematicsDialog dialog;
    private final ScrollPane pane;
    private final Browser.Snapshot incoming;
    private final Map<BrowseEntry, Card> visible = new IdentityHashMap<>();
    private List<BrowseEntry> results = List.of();
    private Window bound;
    private int columns = 1, selected;
    private boolean navigating;
    private TextField search;
    private BatchSelection selection;

    CardGrid(Library lib, SchematicsDialog dialog, ScrollPane pane) {
        this(lib, dialog, pane, null);
    }

    CardGrid(Library lib, ScrollPane pane, Browser.Snapshot incoming) {
        this(lib, null, pane, incoming);
    }

    private CardGrid(Library lib, SchematicsDialog dialog, ScrollPane pane, Browser.Snapshot incoming) {
        this.lib = lib;
        this.dialog = dialog;
        this.pane = pane;
        this.incoming = incoming;
        setTransform(false);
        if (incoming == null) addCaptureListener(new Sweep());
        addListener(new InputListener() {
            @Override public boolean keyDown(InputEvent event, KeyCode key) {
                if (!hasKeyboard() || !isDescendantOf(Dialogs.top()) || modified()) return false;
                if (key == KeyCode.up && selected < columns) {
                    search.requestKeyboard();
                } else if (results.isEmpty()) {
                    return false;
                } else if (key == KeyCode.enter) {
                    activate(results.get(selected));
                } else {
                    int next = navigate(key, selected, columns, results.size());
                    if (next < 0) return false;
                    select(next);
                }
                event.stop();
                return true;
            }
        });
    }

    private float rowHeight() {
        return Scl.scl(columnWidth + (selection == null ? actionHeight : 0));
    }

    void selecting(BatchSelection next) {
        if (selection == next) return;
        float topRow = pane.getScrollY() / rowHeight();
        selection = next;
        for (var card : visible.values()) card.updateMode();
        bound = null;
        invalidateHierarchy();
        pane.validate();
        pane.setScrollY(topRow * rowHeight());
        pane.updateVisualScroll();
    }

    /** Capture the stroke before a card can place the schematic or open a dialog. */
    private final class Sweep extends InputListener {
        private float lastX, lastY;
        private boolean checked;

        @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
            if (selection == null || button != KeyCode.mouseLeft) return false;
            for (var card : visible.values()) {
                if (x < card.x || x > card.x + card.getWidth() || y < card.y || y > card.y + card.getHeight()) continue;
                navigating = false;
                selected = card.index;
                checked = !selection.checked(card.entry);
                selection.set(card.entry, checked);
                lastX = x;
                lastY = y;
                requestKeyboard();
                event.stop();
                return true;
            }
            return false;
        }

        @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
            if (selection == null) return;
            for (var card : visible.values()) {
                if (Intersector.intersectSegmentRectangle(lastX, lastY, x, y, card.x, card.y,
                    card.getWidth(), card.getHeight())) selection.set(card.entry, checked);
            }
            lastX = x;
            lastY = y;
        }
    }

    private static boolean modified() {
        return Core.input.ctrl() || Core.input.shift() || Core.input.alt();
    }

    /** Single-line search keeps its editing shortcuts. Down hands off to the visible cards. */
    void focusResults(TextField field) {
        if (results.isEmpty() || modified()) return;
        search = field;
        requestKeyboard();
        int firstRow = (int)(pane.getVisualScrollY() / rowHeight());
        select(Math.clamp(firstRow * columns, 0, results.size() - 1));
    }

    /** Match the horizontal-wrap desktop list. Do not jump rows or switch columns at an edge. */
    static int navigate(KeyCode key, int index, int columns, int size) {
        return switch (key) {
            case left -> index % columns == 0 ? index : index - 1;
            case right -> (index + 1) % columns == 0 || index + 1 == size ? index : index + 1;
            case up -> index < columns ? index : index - columns;
            case down -> index + columns >= size ? index : index + columns;
            case home -> 0;
            case end -> size - 1;
            default -> -1;
        };
    }

    private void select(int index) {
        navigating = true;
        selected = index;
        float row = rowHeight(), top = index / columns * row;
        pane.scrollTo(0, getHeight() - top - row, 0, row);
        pane.updateVisualScroll();
    }

    // Keep the scrollbar next to the last column, independent of the result count.
    private static final int scrollGutter = 32;

    static int columns(float available) {
        return Math.max(1, (int)((available - scrollGutter) / columnWidth));
    }

    static float paneWidth(float available) {
        return Math.min(available, columns(available) * columnWidth + scrollGutter);
    }

    @Override
    public float getPrefHeight() {
        return Math.ceilDiv(results.size(), columns) * rowHeight();
    }

    boolean set(List<BrowseEntry> results) {
        if (!results.isEmpty() && this.results.equals(results)) return false;
        int restored = hasKeyboard() && !this.results.isEmpty() ? results.indexOf(this.results.get(selected)) : -1;
        if (results.isEmpty() || this.results.isEmpty()) release();
        bound = null;
        this.results = results;
        selected = restored >= 0 ? restored : 0;
        if (results.isEmpty()) {
            var empty = new Table();
            empty.add(!lib.ready() && incoming == null ? "@loading" :
                incoming == null && lib.inputs().isEmpty() && Vars.schematics.all().isEmpty() ?
                    "@none" : "@none.found").color(Color.lightGray);
            empty.setFillParent(true);
            addChild(empty);
        }
        invalidateHierarchy();
        return true;
    }

    void release() {
        results = List.of();
        for (var card : visible.values()) card.release();
        visible.clear();
        clearChildren();
        bound = null;
    }

    @Override
    public void act(float delta) {
        bindWindow();
        super.act(delta);
    }

    /** Keep the card and its native thumbnail together when filtering or shifting rows. */
    void bindWindow() {
        if (results.isEmpty() || pane.getWidth() <= 0 || pane.getHeight() <= 0) return;
        int cols = columns(pane.getWidth() / Scl.scl());
        if (columns != cols) {
            columns = cols;
            invalidateHierarchy();
        }
        float row = rowHeight();
        var window = Window.around(results.size(), columns, (int)(pane.getVisualScrollY() / row),
            (int)Math.ceil(pane.getHeight() / row) + 1);
        if (window.equals(bound)) return;
        bound = window;
        for (int i = window.first; i < window.end; i++) {
            var entry = results.get(i);
            var card = visible.get(entry);
            if (card == null) {
                card = new Card(i);
                visible.put(entry, card);
                addChild(card);
            } else if (card.index != i) {
                card.index = i;
                if (selection != null) card.name = "batch-card-" + i;
            }
        }
        visible.values().removeIf(card -> {
            int i = card.index;
            if (i >= window.first && i < window.end && results.get(i) == card.entry) return false;
            card.release();
            card.remove();
            return true;
        });
        invalidate();
    }

    @Override
    public void layout() {
        int cols = columns;
        float x = (width - Math.min(cols, results.size()) * Scl.scl(columnWidth)) / 2;
        float row = rowHeight();
        for (var card : visible.values()) card.setBounds(
            x + Scl.scl(card.index % cols * columnWidth + padding), height - (card.index / cols + 1) * row + Scl.scl(padding),
            Scl.scl(cardWidth), row - Scl.scl(2 * padding));
    }

    void submit() {
        if (!results.isEmpty()) activate(results.getFirst());
    }

    private void activate(BrowseEntry entry) {
        if (selection != null) {
            selection.set(entry, !selection.checked(entry));
        } else if (incoming != null || Vars.state.isMenu()) {
            inspect(entry);
        } else if (!Vars.state.rules.schematicsAllowed) {
            Vars.ui.showInfo("@schematic.disabled");
        } else if (entry.nativeRow == null) {
            Vars.ui.showInfo(lib.t("File only. Save as MSCH before placement.", "仅文件。放置前请先保存为 MSCH。"));
        } else {
            Vars.control.input.useSchematic(entry.nativeRow);
            dialog.hide();
        }
    }

    private void inspect(BrowseEntry entry) {
        if (entry.nativeRow == null && !entry.enumerated) {
            Vars.ui.showInfo(reason(entry));
        } else if (incoming != null) {
            Details.preview(lib, entry.input, incoming.root().get());
        } else {
            Details.show(lib, entry.nativeRow, entry.input);
        }
    }

    private String reason(BrowseEntry entry) {
        if (entry.input == null) {
            Schematic s = entry.nativeRow;
            if (lib.ready() && s.file != null && s.mod == null && s.file.file().toPath().toAbsolutePath().normalize().startsWith(lib.root())) {
                return lib.t("Listed by the game but excluded from local file operations.",
                    "游戏仍列出此蓝图，但已排除本地文件操作。");
            }
            return "";
        }
        if (incoming != null && incoming.unsupported().containsKey(entry.input)) {
            return incoming.unsupported().get(entry.input);
        }
        String state = entry.input.issues().stream().map(i -> i.detail()).reduce((a, b) -> a + "\n" + b).orElse("");
        if (incoming == null && entry.nativeRow == null && state.isEmpty()) {
            state = lib.t("File only. Not loaded by the game.", "仅文件。游戏未加载此蓝图。");
        }
        return state;
    }

    private final class Card extends Button {
        final BrowseEntry entry;
        final Schematic imageSource;
        final Cell<Table> controls;
        int index;

        Card(int index) {
            super(new ButtonStyle(Styles.flati));
            this.index = index;
            this.entry = results.get(index);
            imageSource = entry.nativeRow != null ? entry.nativeRow : entry.enumerated ? lib.decode(entry.input) : null;
            getStyle().up = Tex.pane;
            top();
            margin(0);
            controls = table().growX();
            updateMode();
            row();
            Stack preview = new Stack();
            if (imageSource != null) {
                var image = new SchematicImage(imageSource);
                preview.add(image);
                if (lib.displays() && entry.hasDisplay()) {
                    if (entry.input != null) preview.add(new DisplayOverlay(entry.input, image, false));
                    else {
                        var layout = entry.nativeDisplay();
                        if (layout != null) preview.add(DisplayOverlay.forLayout(layout, image, false));
                    }
                }
            } else {
                preview.add(new Table(t -> t.image(Icon.warning)));
            }
            var issue = reason(entry);
            String name = incoming == null ? entry.title : entry.enumerated ? lib.schematicTitle(entry.input) : filename();
            preview.add(new Table(overlay -> caption(overlay, name, issue)));
            add(preview).size(cardWidth);
            clicked(() -> {
                if (!childrenPressed()) activate(entry);
            });
        }

        void updateMode() {
            boolean batch = selection != null;
            name = batch ? "batch-card-" + index : null;
            controls.height(batch ? 0 : actionHeight);
            Table bar = controls.get();
            bar.visible = !batch;
            if (!batch && bar.getChildren().isEmpty()) actions(bar);
            invalidateHierarchy();
        }

        @Override public void draw() {
            super.draw();
            boolean focused = navigating && CardGrid.this.hasKeyboard() && selected == index;
            if (selection != null) {
                boolean checked = selection.checked(entry);
                if (!checked) {
                    Draw.color(Color.black, .25f * parentAlpha);
                    Fill.crect(x, y, width, height);
                }
                // SchematicImage normally uses gold for hover. In batch mode
                // gold belongs exclusively to the selection, including on hover.
                Color border = checked ? Pal.accent : isOver() ? Pal.lightishGray : Pal.gray;
                Draw.color(border, parentAlpha);
                Lines.stroke(Scl.scl(4));
                Lines.rect(x, y, width, height);
                if (focused) {
                    float inset = Scl.scl(4);
                    Draw.color(Color.white, parentAlpha);
                    Lines.stroke(Scl.scl(2));
                    Lines.rect(x + inset, y + inset, width - 2 * inset, height - 2 * inset);
                }
                Draw.reset();
            } else if (focused || imageSource == null && isOver()) {
                Draw.color(Pal.accent, parentAlpha);
                Lines.stroke(Scl.scl(2));
                Lines.rect(x, y, width, height);
                Draw.reset();
            }
        }

        void release() {
            if (entry.nativeRow == null && imageSource != null) lib.disposePreview(imageSource);
        }

        private String filename() {
            return Library.relativePath(incoming.root().get(), entry.input);
        }

        private void caption(Table overlay, String name, String state) {
            overlay.top();
            overlay.table(Styles.black3, title -> title.add(name).name("schematic-title").style(Styles.outlineLabel)
                .color(Color.white).top().growX().maxWidth(192f).ellipsis(true)
                .labelAlign(Align.center).with(Dialogs::showOverflow)).growX().margin(1).pad(4).maxWidth(192f).padBottom(0);
            if (incoming != null && !incoming.compact() && entry.enumerated) {
                overlay.row();
                overlay.table(Styles.black3, title -> title.add(filename()).name("source-filename")
                    .style(Styles.outlineLabel).color(Pal.lightishGray).fontScale(.9f)
                    .growX().maxWidth(192f).ellipsis(true).labelAlign(Align.center).with(Dialogs::showOverflow))
                    .growX().margin(1).maxWidth(192f);
            }
            if (!state.isEmpty()) {
                boolean unsupported = incoming != null && incoming.unsupported().containsKey(entry.input)
                    || entry.input != null && !entry.input.semanticallyComparable();
                String label = !entry.enumerated ? lib.t("Read error", "读取失败") :
                    unsupported ? lib.t("Unsupported", "无法比较") :
                    entry.nativeRow == null ? lib.t("File only", "仅文件") : lib.t("Warning", "警告");
                overlay.row();
                overlay.table(Styles.black3, box -> box.add(label, Color.orange).tooltip(state)).bottom().expandY().padBottom(4);
            }
        }

        private void copy() {
            String value = entry.input != null && entry.enumerated
                ? Base64.getEncoder().encodeToString(entry.input.rawBytes())
                : Vars.schematics.writeBase64(entry.nativeRow);
            Core.app.setClipboardText(value);
            Vars.ui.showInfoFade("@copied");
        }

        private void actions(Table buttons) {
            Schematic s = entry.nativeRow;
            boolean local = entry.input != null && lib.writable(entry.input);
            buttons.left();
            buttons.defaults().size(40f, actionHeight);
            var info = buttons.button(Icon.info, Styles.emptyi, () -> inspect(entry));
            if (incoming != null) info.name("preview-incoming");
            info.tooltip(incoming != null && incoming.compact() && entry.enumerated ? filename() : "@info.title");
            if (s != null) buttons.button(Icon.upload, Styles.emptyi, () -> dialog.showExport(s)).tooltip("@editor.export");
            if (entry.enumerated || s != null) {
                var copy = buttons.button(Icon.copy, Styles.emptyi, this::copy).tooltip(entry.input != null && entry.enumerated ? lib.t("Copy original code", "复制原始蓝图码")
                    : lib.t("Copy native re-export", "复制游戏重新导出的蓝图码"));
                if (incoming != null) copy.name("copy-incoming");
            }
            if (incoming != null) {
                incoming.actions().accept(buttons, entry.input);
                return;
            }
            // The native pencil reserializes its entire in-memory layout. Avoid dropping
            // missing blocks when the game has only decoded part of the source.
            if (local && s != null && entry.input.schematic()
                .filter(doc -> doc.tiles.size() == s.tiles.size && ContentBindings.canEdit(doc)).isPresent()) {
                buttons.button(Icon.pencil, Styles.emptyi, () -> {
                    dialog.showEdit(s);
                    Dialogs.top().hidden(lib::refresh);
                }).tooltip("@schematic.edit");
            }
            // The local file index includes TXT. It supports byte-preserving archive
            // even though a native metadata edit is only valid for a registered MSCH.
            if (entry.input != null && lib.history()) {
                buttons.button(Icon.trash, Styles.emptyi, () -> lib.archive(entry.input, () -> {}))
                    .tooltip(lib.t("Archive", "归档"));
            } else if (s != null && s.hasSteamID()) {
                buttons.button(Icon.link, Styles.emptyi, () -> Vars.platform.viewListing(s)).tooltip("@view.workshop");
            } else if (s != null && s.mod != null) {
                buttons.button(Icon.trash, Styles.emptyi, () ->
                    Vars.ui.showInfo(Core.bundle.format("mod.item.remove", s.mod.meta.displayName))).tooltip("@save.delete");
            } else if (local && s != null) {
                buttons.button(Icon.trash, Styles.emptyi, () -> Vars.ui.showConfirm("@confirm", "@schematic.delete.confirm", () -> {
                    Vars.schematics.remove(s);
                    lib.refresh();
                })).tooltip("@save.delete");
            }
        }
    }
}
