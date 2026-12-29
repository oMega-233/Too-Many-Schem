package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.func.Cons;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.ElementGestureListener;
import arc.scene.event.InputEvent;
import arc.scene.ui.Button;
import arc.scene.ui.Image;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import arc.util.Scaling;
import io.github.schematiclibrary.mod.BlockPalette;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.graphics.Pal;
import mindustry.world.Block;

final class BlockPicker extends Table {
    private static final int helpHeight = 52;
    private final Library lib;
    private final BrowseQuery query;
    private final List<BrowseEntry> rows;
    private final Runnable changed;
    private final BlockPalette palette;
    private final boolean removal;
    private final Table selected = new Table();
    private final int[] active = new int[3];
    private final Set<Category> marked = new LinkedHashSet<>();
    private final Set<Category> enabled = new LinkedHashSet<>();
    private final Set<String> listed = new LinkedHashSet<>();
    private BrowseQuery.Palette options;
    private Category category = Category.distribution;
    private int planet;
    private final TextField search = new TextField();
    private String term = "";

    BlockPicker(Library lib, BrowseQuery query, List<BrowseEntry> rows, Runnable changed, Cons<Table> dimensions) {
        this(lib, query, rows, changed, dimensions, false);
    }

    static BlockPicker removal(Library lib, BrowseQuery selected, List<BrowseEntry> rows) {
        var picker = new BlockPicker(lib, selected, rows, null, null, true);
        picker.planet = 2;
        picker.refresh(rows);
        return picker;
    }

    private BlockPicker(Library lib, BrowseQuery query, List<BrowseEntry> rows, Runnable changed,
                        Cons<Table> dimensions, boolean removal) {
        this.lib = lib;
        this.removal = removal;
        this.query = query;
        this.rows = rows;
        this.changed = removal ? () -> rebuildPalette(false) : changed;
        for (var block : lib.blocks(null, 2)) listed.add(block.name);

        bottom();
        palette = new BlockPalette(lib, () -> planet, this::selectPlanet);
        palette.footer.image().color(Pal.gray).height(BlockPalette.divider).growX().colspan(2).row();
        palette.footer.label(() -> removal ? lib.t("Selected  ", "已选  ") + query.blocks.size() : query.blocks.isEmpty() ? lib.t("No conditions", "未设条件")
            : query.blocks.size() + lib.t(" conditions", " 个条件")).color(Pal.accent).left().padLeft(6).growX();
        palette.footer.button(Icon.eraser, Styles.emptyi, () -> {
            query.blocks.clear();
            this.changed.run();
        }).size(48).name("clear-blocks").tooltip(lib.t("Clear blocks", "清空方块"))
            .disabled(b -> query.blocks.isEmpty());

        if (!removal) {
            var help = new Table(Tex.buttonEdge2);
            help.add(lib.t("[accent]LMB[] to include · [accent]RMB[] to exclude\n[accent]Hold LMB[] to set a range",
                "[accent]左键[]包含 · [accent]右键[]排除\n[accent]长按[]设置数量范围")).fontScale(.85f).labelAlign(Align.center);
            add(help).name("block-filter-help").size(BlockPalette.panelWidth, helpHeight).visible(() -> {
                var cursor = Core.scene.getHoverElement();
                return cursor != null && cursor.isDescendantOf(this) && cursor.isDescendantOf(e -> e instanceof Choice);
            }).row();
        }

        // Keep the same grid and category coordinates as the HUD. Only the extra
        // controls above them need to scroll on short windows.
        pane(Styles.smallPane, header -> {
            if (dimensions != null) header.table(dimensions).growX().row();
            header.add(selected.left()).growX().row();
            header.table(bar -> {
                bar.image(Icon.zoom).padRight(5);
                bar.add(search).name("block-search").growX();
                search.setProgrammaticChangeEvents(false);
                search.changed(() -> {
                    term = BrowseQuery.normalize(search.getText().strip());
                    rebuild(true);
                });
                search.setMessageText(lib.t("Block name", "方块名称"));
                search.clicked(KeyCode.mouseRight, () -> {
                    clearSearch();
                    rebuild(true);
                });
            }).growX();
        }).scrollX(false).width(BlockPalette.panelWidth).minHeight(0).row();
        add(palette).width(BlockPalette.panelWidth).row();
    }

    private void selectPlanet(int choice) {
        planet = choice;
        if (lib.blocks(category, planet).isEmpty()) {
            for (Category candidate : Category.all) if (!lib.blocks(candidate, planet).isEmpty()) {
                category = candidate;
                break;
            }
        }
        rebuildPalette(true);
    }

    /** The native grid stays at full scale until the extra filters or a card would no longer fit. */
    static class Results extends WidgetGroup {
        private ScrollPane grid;
        private BlockPicker picker;
        private Table menu;

        void show(ScrollPane grid, BlockPicker picker, Table menu) {
            clearChildren();
            this.grid = grid;
            this.picker = picker;
            this.menu = menu;
            if (menu != null) addChild(menu);
            addChild(grid);
            if (picker != null) {
                picker.name = "block-sidebar";
                addChild(picker);
            }
            invalidateHierarchy();
        }

        @Override public void layout() {
            float reserve = 0;
            if (picker != null || menu != null) {
                float width = Scl.scl(BlockPalette.panelWidth);
                float menuHeight = menu == null ? 0 : menu.getPrefHeight();
                float minimum = menuHeight + (picker == null ? 0 : Scl.scl(BlockPalette.panelHeight + 90 + helpHeight));
                float scale = Math.min(1f, Math.min((getWidth() - Scl.scl(240)) / width, getHeight() / minimum));
                scale = Math.max(0.1f, scale);
                if (menu != null) {
                    menu.setBounds(getWidth() - width, getHeight() - menuHeight, width, menuHeight);
                    menu.setOrigin(Align.topRight);
                    menu.setTransform(scale != 1f);
                    menu.setScale(scale);
                }
                if (picker != null) {
                    picker.setBounds(getWidth() - width, 0, width, getHeight() / scale - menuHeight);
                    picker.setOrigin(Align.bottomRight);
                    picker.setTransform(scale != 1f);
                    picker.setScale(scale);
                }
                reserve = width * scale + Scl.scl(4);
            }
            grid.setBounds(0, 0, getWidth() - reserve, getHeight());
        }
    }

    static String name(String key) {
        var block = Vars.content.block(key);
        return block == null ? key : block.localizedName;
    }

    void clearSearch() {
        search.clearText();
        term = "";
    }

    void refresh(List<BrowseEntry> matches) {
        options = new BrowseQuery.Palette(rows, matches);
        rebuildPalette(false);
    }

    void updateAvailability(List<BrowseEntry> matches) {
        options.update(matches);
        for (Element element : palette.grid.getChildren()) {
            if (element instanceof Choice choice) choice.updateAvailability();
        }
    }

    private void rebuildPalette(boolean resetScroll) {
        marked.clear();
        enabled.clear();
        String[] labels = {Planets.serpulo.localizedName, Planets.erekir.localizedName, lib.t("All", "全部")};
        for (int i = 0; i < palette.tabs.length; i++) {
            active[i] = 0;
            for (Block block : lib.blocks(null, i)) {
                if (planet == i) enabled.add(block.category);
                if (!query.blocks.containsKey(block.name)) continue;
                active[i]++;
                if (planet == i) marked.add(block.category);
            }
            if (i == 2) active[i] = query.blocks.size();
            palette.tabs[i].setText(labels[i] + (active[i] > 0 ? " · " + active[i] : ""));
        }
        palette.categories(enabled, item -> {
            clearSearch();
            category = item;
            rebuild(true);
        }, item -> term.isEmpty() && category == item, (item, cell) -> {
            var button = cell.tooltip(lib.categoryName(item)).get();
            var dot = new Image(Tex.whiteui);
            dot.setColor(Pal.accent);
            dot.visible(() -> marked.contains(item));
            dot.setSize(Scl.scl(6));
            dot.setPosition(Scl.scl(38), Scl.scl(38));
            button.addChild(dot);
        });
        rebuild(resetScroll);
    }

    private void rebuild(boolean resetScroll) {
        float scroll = resetScroll ? 0 : palette.pane.getScrollY();
        var blocks = palette.grid;
        var focus = Core.scene.getKeyboardFocus();
        String restore = focus instanceof Choice && focus.isDescendantOf(this) ? focus.name : null;
        blocks.clearChildren();
        selected.clearChildren();
        int n = 0;
        for (String key : query.blocks.keySet()) {
            option(selected, key, "active-");
            if (++n % 6 == 0) selected.row();
        }

        var visible = new LinkedHashSet<String>();
        for (Block block : lib.blocks(term.isEmpty() ? category : null, planet)) visible.add(block.name);
        if (planet == 2 && (category == Category.logic || !term.isEmpty())) {
            for (var key : options.maxima.keySet()) if (!listed.contains(key)) visible.add(key);
        }
        int index = 0;
        for (String key : visible) {
            String title = name(key);
            if (!BrowseQuery.normalize(title).contains(term) && !BrowseQuery.normalize(key).contains(term)) continue;
            option(blocks, key, "choice-");
            if (++index % BlockPalette.gridColumns == 0) blocks.row();
        }
        if (index == 0) blocks.add("@none.found").width(BlockPalette.gridColumns * BlockPalette.cellSize).wrap();
        else for (; index < BlockPalette.gridColumns; index++) blocks.add().size(BlockPalette.cellSize);
        palette.restoreScroll(scroll);
        if (restore != null) {
            Element replacement = find(restore);
            if (replacement != null) replacement.requestKeyboard();
        }
    }

    private void option(Table parent, String key, String prefix) {
        int maximum = options.maxima.getOrDefault(key, 0);
        var button = new Choice(key, maximum, query.blocks.get(key));
        parent.add(button).name(prefix + key).size(BlockPalette.cellSize);
    }

    private final class Choice extends Button {
        private final String key;
        private final Element icon;
        private boolean held;

        void updateAvailability() {
            icon.color.a = !options.available.contains(key) && !query.blocks.containsKey(key) ? 0.28f : 1f;
        }

        Choice(String key, int maximum, Range range) {
            super(Range.absent.equals(range) ? FilterButtons.excluded : Styles.selecti);
            margin(0);
            var block = Vars.content.block(key);
            this.key = key;
            icon = block == null ? new Table(t -> t.add(key).fontScale(0.65f).wrap().width(44))
                : new Image(block.uiIcon).setScaling(Scaling.fit);
            updateAvailability();
            setChecked(range != null);
            stack(icon, new Table(badge -> {
                badge.bottom().right();
                if (range != null && !range.equals(Range.present) && !range.equals(Range.absent)) {
                    badge.add(range.label()).style(Styles.outlineLabel).fontScale(0.8f);
                }
            })).size(Vars.iconMed);

            if (removal) {
                setDisabled(maximum == 0);
                clicked(() -> {
                    query.block(key, range == null ? Range.present : Range.any);
                    changed.run();
                });
                return;
            }

            Runnable rangeEditor = () -> new RangeDialog(lib, key, maximum, query, changed).showAt(this);
            var gesture = new ElementGestureListener() {
                @Override public void touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    requestKeyboard();
                    held = false;
                    if (button != KeyCode.mouseLeft) getGestureDetector().cancel();
                }

                @Override public boolean longPress(Element element, float x, float y) {
                    if (!hasKeyboard() || !getClickListener().isPressed()) return false;
                    held = true;
                    rangeEditor.run();
                    return true;
                }
            };
            gesture.getGestureDetector().setLongPressSeconds(0.42f);
            addListener(gesture);
            exited(gesture.getGestureDetector()::cancel);
            Runnable include = () -> {
                query.block(key, range == null ? Range.present : Range.any);
                changed.run();
            };
            Runnable exclude = () -> {
                query.block(key, Range.absent);
                changed.run();
            };
            clicked(() -> {
                if (held) setChecked(range != null);
                else include.run();
            });
            clicked(KeyCode.mouseRight, exclude);
            keyDown(KeyCode.space, include);
            keyDown(KeyCode.del, exclude);
            keyDown(KeyCode.forwardDel, exclude);
            keyDown(KeyCode.enter, rangeEditor);
            keyDown(KeyCode.menu, rangeEditor);
        }
    }
}
