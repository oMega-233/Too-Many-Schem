package io.github.schematiclibrary.mod;

import arc.Core;
import arc.func.Boolf;
import arc.func.Cons;
import arc.func.Cons2;
import arc.func.Intc;
import arc.func.Intp;
import arc.graphics.g2d.Draw;
import arc.scene.style.BaseDrawable;
import arc.scene.Element;
import arc.scene.event.Touchable;
import arc.scene.ui.ButtonGroup;
import arc.scene.ui.ImageButton;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.type.Category;
import mindustry.ui.Styles;

import java.util.Collection;

/**
 * PlacementFragment's grid and category strip for the browser and draft editor.
 * The game's fragment binds its buttons to the live input handler and registers world listeners.
 * Only the caller owns selection, available content and the actions under this grid.
 */
public final class BlockPalette extends Table {
    public static final int gridColumns = 4, cellSize = 46, tabsHeight = 40, divider = 4;
    public static final int idleHeight = 30;
    private static final int blockWidth = 214, categorySize = 50;
    public static final int panelWidth = blockWidth + 2 * categorySize;
    public static final int panelHeight = tabsHeight + divider + categorySize * 5;

    public final Table grid = new Table(), footer = new Table();
    public final ScrollPane pane;
    public final TextButton[] tabs = new TextButton[3];
    private final Table menu = new Table(), strip = new Table();

    public BlockPalette(Library lib, Intp planet, Intc selectPlanet) {
        touchable = menu.touchable = Touchable.childrenOnly;
        table(Styles.black6, bar -> {
            String[] labels = {Planets.serpulo.localizedName, Planets.erekir.localizedName, lib.t("All", "全部")};
            String[] names = {"planet-serpulo", "planet-erekir", "planet-all"};
            bar.image().color(Pal.gray).width(divider).growY();
            for (int i = 0; i < tabs.length; i++) {
                int choice = i;
                var tab = tabs[i] = bar.button(labels[i], Styles.flatTogglet, () -> selectPlanet.get(choice))
                    .name(names[i]).checked(b -> planet.get() == choice).height(tabsHeight).minWidth(0).growX().get();
                tab.getLabelCell().minWidth(0);
                tab.getLabel().setEllipsis(true);
            }
            bar.image().color(Pal.gray).width(divider).growY();
        }).width(panelWidth).row();
        image().color(Pal.gray).height(divider).growX().touchable(Touchable.enabled).row();
        // Mask the match HUD directly behind these cells, even when its category differs.
        menu.background(Styles.black);
        add(menu).bottom().right().row();
        var panel = new Table(Tex.pane2);
        menu.add(panel).width(blockWidth).fillY().bottom().touchable(Touchable.enabled);
        panel.margin(4).marginTop(0);
        grid.top().margin(5);
        pane = panel.pane(Styles.smallPane, grid).height(194).grow().get();
        pane.update(() -> {
            Element cursor = Core.scene.getHoverElement();
            if (pane.hasScroll() && (cursor == null || !cursor.isDescendantOf(pane))) Core.scene.setScrollFocus(null);
        });
        panel.row();
        panel.add(footer).growX();
        menu.add(strip).bottom().touchable(Touchable.enabled);
        strip.defaults().size(categorySize);
    }

    public void floatingFilter() {
        touchable = Touchable.enabled;
        menu.background(new BaseDrawable() {
            @Override public void draw(float x, float y, float width, float height) {
                Draw.alpha(Features.panelAlpha());
                Styles.black.draw(x, y, width, height);
                Draw.reset();
            }
        });
    }

    /** Keep enabled categories first. The editor leaves empty slots, filters can mark inactive categories. */
    public void categories(Collection<Category> enabled, Cons<Category> click, Boolf<Category> checked,
                           Cons2<Category, Cell<ImageButton>> customize) {
        strip.clearChildren();
        ButtonGroup<ImageButton> group = new ButtonGroup<>();
        group.setMinCheckCount(0);
        int index = 0;
        for (boolean available : new boolean[]{true, false}) {
            for (Category cat : Category.all) {
                if (enabled.contains(cat) != available) continue;
                if (index++ % 2 == 0) strip.row();
                if (!available && customize == null) {
                    strip.image(Styles.black6);
                    continue;
                }
                var cell = strip.button(Vars.ui.getIcon(cat.name()), Styles.clearTogglei, () -> click.get(cat))
                    .group(group).checked(b -> checked.get(cat)).name("category-" + cat.name());
                cell.get().setDisabled(!available);
                if (customize != null) customize.get(cat, cell);
            }
        }
    }

    public boolean overMenu(Element cursor) { return cursor.isDescendantOf(menu); }

    public void restoreScroll(float scrollY) {
        // Settle the new grid bounds before ScrollPane clamps its scroll to the old category.
        grid.act(0f);
        pane.layout();
        pane.setScrollYForce(scrollY);
        invalidateHierarchy();
    }
}
