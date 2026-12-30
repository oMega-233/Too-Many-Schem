package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.ElementGestureListener;
import arc.scene.event.InputEvent;
import arc.scene.event.Touchable;
import arc.scene.ui.Button;
import arc.scene.ui.Label;
import arc.scene.ui.Image;
import arc.scene.ui.ScrollPane;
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
    static final int chipHeight = 40;
    // Clear the bevel of buttonEdge2 even when the first selected icon is square.
    private static final int headerInset = 10, headerPadding = headerInset + BlockPalette.divider;
    private final Library lib;
    private final BrowseQuery query;
    private final List<BrowseEntry> rows;
    private final Runnable changed;
    private final BlockPalette palette;
    private final boolean removal;
    private final HiddenFilters hidden;
    private final Table selected = new Table();
    private final Table header = new Table(Tex.buttonEdge2);
    private final RangePanel editor;
    private String pinned;
    private final Set<Category> marked = new LinkedHashSet<>();
    private final Set<Category> enabled = new LinkedHashSet<>();
    private BrowseQuery.Palette options;
    private Category category = Category.distribution;
    private int planet, menuChoice, worldChoice = -1;
    private boolean inGame;

    BlockPicker(Library lib, BrowseQuery query, List<BrowseEntry> rows, Runnable changed, HiddenFilters hidden) {
        this(lib, query, rows, changed, false, hidden);
    }

    static BlockPicker removal(Library lib, BrowseQuery selected, List<BrowseEntry> rows) {
        var picker = new BlockPicker(lib, selected, rows, null, true, null);
        picker.planet = 2;
        picker.refresh(rows);
        return picker;
    }

    private BlockPicker(Library lib, BrowseQuery query, List<BrowseEntry> rows, Runnable changed, boolean removal, HiddenFilters hidden) {
        this.hidden = hidden;
        this.lib = lib;
        this.removal = removal;
        this.query = query;
        this.rows = rows;
        this.changed = removal ? () -> rebuildPalette(false) : changed;

        bottom();
        palette = new BlockPalette(lib, () -> planet, this::selectPlanet);
        palette.footer.image().color(Pal.gray).height(BlockPalette.divider).growX().colspan(2).row();
        palette.footer.label(() -> removal ? lib.t("Selected  ", "已选  ") + query.blocks.size() : query.blocks.isEmpty() ? lib.t("No conditions", "未设条件")
            : query.blocks.size() + lib.t(query.blocks.size() == 1 ? " condition" : " conditions", " 个条件")).color(Pal.accent).left().padLeft(6).growX();
        palette.footer.button(Icon.eraser, Styles.emptyi, () -> {
            pinned = null;
            query.blocks.clear();
            this.changed.run();
        }).size(48).name("clear-blocks").tooltip(lib.t("Clear blocks", "清空方块"))
            .disabled(b -> query.blocks.isEmpty());

        // Anchor the editor to the planet tabs. Extra rows of selected blocks
        // scroll above it, so a drag never moves the slider under the pointer.
        editor = removal ? null : new RangePanel(lib, this::select, this::removeFilter);
        header.margin(headerInset).marginBottom(BlockPalette.divider);
        header.pane(Styles.smallPane, selected.left()).scrollX(false).growX().minHeight(0).row();
        if (editor != null) {
            header.add(editor).name("block-range").height(RangePanel.panelHeight).growX();
        }
        update(() -> {
            if (editor == null) header.visible = !query.blocks.isEmpty();
            else updateEditor();
        });
        var idle = new Table().bottom();
        idle.add(new Table(Tex.buttonEdge2)).name("block-idle").growX().height(BlockPalette.idleHeight);
        idle.visible(() -> !header.visible);
        idle.touchable = Touchable.disabled;
        stack(idle, header).width(BlockPalette.panelWidth)
            .minHeight(removal ? BlockPalette.idleHeight : headerPadding + RangePanel.panelHeight).row();
        image().color(Pal.gray).height(BlockPalette.divider).growX().row();
        add(palette).width(BlockPalette.panelWidth).row();
    }

    // Keep editing when a slider passes through the unrestricted range.
    private void select(String key, Range range) {
        query.block(key, range);
        pinned = key;
        changed.run();
    }

    void pin(String key) {
        // Long-press can pin the range before the first filter changes the layout.
        if (pinned == null) parent.invalidate();
        pinned = key;
        showRange(key);
        editor.focusLower();
    }

    private void removeFilter(String key) {
        query.blocks.remove(key);
        pinned = query.blocks.isEmpty() ? null : query.blocks.lastEntry().getKey();
        changed.run();
    }

    private void updateEditor() {
        if (editor.dragging() || options == null) return;
        String key = pinned;
        Element over = Core.scene.getHoverElement();
        if (!editor.typing() && over != null && over.isDescendantOf(this)) {
            for (var element = over; element != this; element = element.parent) {
                if (element instanceof Choice choice) {
                    key = choice.key;
                    break;
                }
            }
        }
        if (header.visible != (key != null)) {
            header.visible = key != null;
            parent.invalidate();
        }
        if (key == null && editor.typing()) Core.scene.setKeyboardFocus(null);
        if (key != null) showRange(key);
    }

    private void showRange(String key) {
        editor.bind(key, options.maxima.getOrDefault(key, 0), query.blocks.getOrDefault(key, Range.any));
    }

    /** Only the main browser follows the current map. Snapshots and erase drafts stay independent. */
    void followMap(boolean newWorld) {
        if (newWorld) worldChoice = -1;
        inGame = Vars.state.isGame();
        if (!inGame) planet = menuChoice;
        else if (worldChoice >= 0) planet = worldChoice;
        else {
            var map = Vars.state.getPlanet();
            planet = map == Planets.serpulo ? 0 : map == Planets.erekir ? 1 : 2;
        }
    }

    private void selectPlanet(int choice) {
        if (inGame) worldChoice = choice;
        else menuChoice = choice;
        planet = choice;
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

        private static final int baseHeight = BlockPalette.panelHeight + BlockPalette.divider;
        private static final int fullHeight = baseHeight + headerPadding + RangePanel.panelHeight + BlockPalette.cellSize;

        enum Header { IDLE, HOVER, PINNED }

        // Work in UI units. Column positions always use the ordinary browser scale.
        record Fit(float normal, float palette, float menu) {
            static Fit measure(float widthLimit, float height, float menuHeight, boolean filtered, Header state) {
                // Reserve a chip row for stable columns and slider drags, not for an idle menu.
                float room = height - (filtered ? 0 : chipHeight);
                float normal = Math.max(.1f, Math.min(widthLimit, room / fullHeight));
                if (menuHeight == 0) return new Fit(normal, normal, normal);

                float available = state == Header.PINNED ? room : height;
                float fixed = state == Header.PINNED ? fullHeight : baseHeight + BlockPalette.idleHeight;
                float scale = Math.clamp(available / (fixed + menuHeight), .1f, normal);
                // A hover must never move its own target. Fit just the menu above the preview.
                float menu = scale;
                if (state == Header.HOVER) {
                    float preview = fullHeight - (filtered ? 0 : BlockPalette.cellSize);
                    menu = Math.clamp((height - preview * scale) / menuHeight, .1f, scale);
                }
                return new Fit(normal, scale, menu);
            }
        }

        @Override public void layout() {
            float reserve = 0;
            if (picker != null || menu != null) {
                float width = Scl.scl(BlockPalette.panelWidth);
                float menuHeight = menu == null ? 0 : menu.getPrefHeight();
                float limit = Math.min(1f, (getWidth() - Scl.scl(240)) / width);
                float menuScale;
                if (picker != null) {
                    var state = picker.pinned != null ? Header.PINNED : picker.header.visible ? Header.HOVER : Header.IDLE;
                    var fit = Fit.measure(limit, getHeight() / Scl.scl(), menuHeight / Scl.scl(),
                        !picker.query.blocks.isEmpty(), state);
                    menuScale = fit.menu;
                    reserve = width * fit.normal;
                    float height = (getHeight() - menuHeight * menuScale) / fit.palette;
                    // The hidden range controls still participate in Arc's minimum table size.
                    picker.setBounds(getWidth() - width, 0, width, Math.max(Scl.scl(fullHeight), height));
                    picker.setOrigin(Align.bottomRight);
                    picker.setTransform(fit.palette != 1f);
                    picker.setScale(fit.palette);
                } else {
                    menuScale = Math.max(.1f, Math.min(limit, getHeight() / menuHeight));
                    reserve = width * menuScale;
                }
                if (menu != null) {
                    menu.setBounds(getWidth() - width, getHeight() - menuHeight, width, menuHeight);
                    menu.setOrigin(Align.topRight);
                    menu.setTransform(menuScale != 1f);
                    menu.setScale(menuScale);
                }
                reserve += Scl.scl(4);
            }
            float space = getWidth() - reserve;
            float paneWidth = CardGrid.paneWidth(space / Scl.scl()) * Scl.scl();
            grid.setBounds((space - paneWidth) / 2, 0, paneWidth, getHeight());
        }
    }

    static String name(String key) {
        var block = Vars.content.block(key);
        return block == null ? key : block.localizedName;
    }

    void refresh(List<BrowseEntry> matches) {
        if (!query.blocks.containsKey(pinned)) pinned = query.blocks.isEmpty() ? null : query.blocks.lastEntry().getKey();
        options = new BrowseQuery.Palette(rows, matches);
        rebuildPalette(false);
    }

    void updateFilters(List<BrowseEntry> matches) {
        // A drag usually changes just the bounds. Rebuild tabs and selection
        // only when the set of filtered blocks changes.
        if (selected.getChildren().size == query.blocks.size()) {
            updateAvailability(matches);
            for (Element element : selected.getChildren()) ((Choice)element).updateAvailability();
        } else {
            options.update(matches);
            rebuildPalette(false);
        }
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
            int active = 0;
            for (Block block : lib.blocks(null, i)) {
                if (planet == i) enabled.add(block.category);
                if (!query.blocks.containsKey(block.name)) continue;
                active++;
                if (planet == i) marked.add(block.category);
            }
            if (i == 2) active = query.blocks.size();
            palette.tabs[i].setText(labels[i] + (active > 0 ? " · " + active : ""));
        }
        if (!enabled.contains(category) && !enabled.isEmpty()) category = enabled.iterator().next();
        palette.categories(enabled, item -> {
            category = item;
            rebuild(true);
        }, item -> category == item, (item, cell) -> {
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

        int index = 0;
        for (Block block : lib.blocks(category, planet)) {
            option(blocks, block.name, "choice-");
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
        var button = new Choice(key, maximum, parent == selected);
        parent.add(button).name(prefix + key).size(BlockPalette.cellSize);
    }

    private final class Choice extends Button {
        private final String key;
        private final Element icon;
        private Label badge;
        private boolean held;

        void updateAvailability() {
            Range range = query.blocks.get(key);
            icon.color.a = !options.available.contains(key) && range == null ? 0.28f : 1f;
            var style = Range.absent.equals(range) ? FilterButtons.excluded : Styles.selecti;
            if (getStyle() != style) setStyle(style);
            setChecked(range != null);
            if (!removal) updateBadge(range == null ? "" : range.badge());
        }

        private void updateBadge(String text) {
            if (text.isEmpty()) {
                if (badge != null) badge.visible = false;
                return;
            }
            if (badge == null) {
                badge = new Label("", Styles.outlineLabel);
                badge.update(() -> badge.color.a = lib.badgeAlpha());
                badge.touchable = Touchable.disabled;
                badge.setAlignment(Align.bottomRight, Align.right);
                badge.setPosition(Scl.scl(3), Scl.scl(3));
                badge.setSize(Scl.scl(BlockPalette.cellSize - 6));
                addChild(badge);
            }
            badge.visible = true;
            badge.setText(text);
            // Fit the widest line and both rows without changing the button bounds.
            badge.setFontScale(.86f);
            float fit = Math.min(badge.getWidth() / badge.getPrefWidth(), badge.getHeight() / badge.getPrefHeight());
            if (fit < 1f) badge.setFontScale(.86f * fit);
        }

        Choice(String key, int maximum, boolean activeIcon) {
            super(Styles.selecti);
            margin(0);
            var block = Vars.content.block(key);
            this.key = key;
            icon = block == null ? new Table(t -> t.add(key).fontScale(0.65f).wrap().width(44))
                : new Image(block.uiIcon).setScaling(Scaling.fit);
            add(icon).size(Vars.iconMed);
            updateAvailability();

            if (removal) {
                setDisabled(maximum == 0);
                clicked(() -> {
                    query.block(key, query.blocks.containsKey(key) ? Range.any : Range.present);
                    changed.run();
                });
                return;
            }

            Runnable pin = () -> pin(key);
            Runnable include = () -> {
                if (activeIcon) pin.run();
                else if (query.blocks.containsKey(key)) removeFilter(key);
                else select(key, Range.present);
            };
            Runnable exclude = () -> select(key, Range.absent);
            var gesture = new ElementGestureListener() {
                @Override public void touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    requestKeyboard();
                    held = false;
                    if (button != KeyCode.mouseLeft) getGestureDetector().cancel();
                }

                @Override public boolean longPress(Element element, float x, float y) {
                    if (!hasKeyboard() || !getClickListener().isPressed()) return false;
                    held = true;
                    pin.run();
                    return true;
                }
            };
            gesture.getGestureDetector().setLongPressSeconds(.42f);
            addListener(gesture);
            exited(gesture.getGestureDetector()::cancel);
            clicked(() -> {
                // Arc toggles the button on release, even after a long press.
                if (!held) include.run();
                if (held || activeIcon) setChecked(query.blocks.containsKey(key));
            });
            if (hidden == null) clicked(KeyCode.mouseRight, exclude);
            else {
                FilterButtons.mark(icon, () -> hidden.contains(key));
                new HoldClick(this, KeyCode.mouseRight, exclude, () -> {
                    if (hidden.toggle(key)) exclude.run();
                    else if (Range.absent.equals(query.blocks.get(key))) removeFilter(key);
                });
            }
            keyDown(KeyCode.space, include);
            keyDown(KeyCode.del, exclude);
            keyDown(KeyCode.forwardDel, exclude);
            keyDown(KeyCode.enter, pin);
            keyDown(KeyCode.menu, pin);
        }
    }
}
