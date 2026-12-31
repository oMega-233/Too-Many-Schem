package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.ButtonGroup;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.util.Scaling;
import arc.util.Time;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.BlockPalette;
import mindustry.Vars;
import mindustry.game.EventType.BlockInfoEvent;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.input.Binding;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.world.Block;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static io.github.schematiclibrary.mod.BlockPalette.*;

/** PlacementFragment's desktop layout with all selection and scrolling local to this draft. */
final class BuildPalette extends Table {
    private static final KeyBind[] numbers = {
        Binding.blockSelect01, Binding.blockSelect02, Binding.blockSelect03, Binding.blockSelect04, Binding.blockSelect05,
        Binding.blockSelect06, Binding.blockSelect07, Binding.blockSelect08, Binding.blockSelect09, Binding.blockSelect10
    };

    private final Details view;
    private final Table info = new Table();
    private final BlockPalette palette;
    private final EnumMap<Category, List<Block>> pages = new EnumMap<>(Category.class);
    private final EnumMap<Category, Block> selected = new EnumMap<>(Category.class);
    private final EnumMap<Category, Float> scroll = new EnumMap<>(Category.class);
    private Category category = Category.distribution;
    private int planet = 2, firstDigit;
    private long lastDigit;
    private boolean inspecting;
    private Block hovered, displayed;
    private float infoLimit;

    BuildPalette(Details view) {
        this.view = view;
        touchable = Touchable.childrenOnly;
        add(info).growX().row();
        palette = new BlockPalette(view.lib, () -> planet, choice -> {
            if (planet != choice) changePlanet(choice);
        });
        add(palette).right().row();
        buildActions();
        changePlanet(planet);
        update(this::updateInfo);
    }

    float footprintWidth() { return panelWidth; }

    // Reserve the shortcut, help button and first cost row. Longer lists scroll.
    float minimumHeight() { return palette.getPrefHeight() + Scl.scl(96); }

    private void changePlanet(int choice) {
        planet = choice;
        pages.clear();
        for (Block block : view.lib.blocks(null, planet)) {
            pages.computeIfAbsent(block.category, ignored -> new ArrayList<>()).add(block);
        }
        if (!pages.containsKey(category)) category = pages.keySet().iterator().next();
        if (view.canvas.building != null && !blocks().contains(view.canvas.building)) {
            if (Vars.mobile) view.canvas.build(view.canvas.building);
            else view.canvas.cancel();
        }
        scroll.clear();
        palette.categories(pages.keySet(), cat -> open(cat, view.canvas.building != null), cat -> category == cat, null);
        rebuildCategory();
    }

    private List<Block> blocks() { return pages.get(category); }

    private void rebuildCategory() {
        lastDigit = 0;
        hovered = displayed = null;
        info.clearChildren();
        var grid = palette.grid;
        grid.clearChildren();
        ButtonGroup<ImageButton> group = new ButtonGroup<>();
        group.setMinCheckCount(0);
        int count = 0;
        for (Block block : blocks()) {
            if (count++ % gridColumns == 0) grid.row();
            ImageButton button = grid.button(new TextureRegionDrawable(block.uiIcon), Styles.selecti, () -> {
                if ((Core.input.keyDown(KeyCode.shiftLeft) || Core.input.keyDown(KeyCode.controlLeft))
                        && block.hasEmoji()) {
                    Core.app.setClipboardText(block.emoji());
                    Vars.ui.showInfoFade("@copied");
                } else {
                    view.canvas.build(block);
                    selected.put(category, view.canvas.building);
                }
            }).size(cellSize).group(group).name("block-" + block.name).checked(b -> view.canvas.building == block).get();
            button.resizeImage(Vars.iconMed);
            if (!Vars.mobile) button.hovered(() -> hovered = block);
        }
        for (; count < gridColumns; count++) grid.add().size(cellSize);
        palette.restoreScroll(scroll.getOrDefault(category, 0f));
    }

    private void buildActions() {
        // Use the host's four action slots, sizing and tooltips. Opening a second copy of
        // Schematics would bypass the dirty draft prompt and discard the browser position.
        Table actions = new Table() {
            @Override public Cell<ImageButton> button(Drawable icon, ImageButton.ImageButtonStyle style, Runnable click) {
                return super.button(icon, style, icon == Icon.paste ? view::leave : click);
            }
        };
        actions.image().color(Pal.gray).height(divider).growX().colspan(4).row();
        if (Vars.mobile) touchActions(actions);
        else Vars.control.input.buildPlacementUI(actions);
        for (var child : actions.getChildren()) if (child instanceof ImageButton button) {
            var icon = button.getStyle().imageUp;
            if (icon == Icon.tree || icon == Icon.map) button.visible(() -> false);
        }
        palette.footer.add(actions).name("inputTable").growX();
    }

    // MobileInput.buildPlacementUI writes to the player's live build queue.
    // Keep the same slots and icons, bound exclusively to the detached canvas.
    private void touchActions(Table bar) {
        var canvas = view.canvas;
        bar.left().margin(0).defaults().size(48);
        bar.button(Icon.hammer, Styles.clearNoneTogglei, canvas::toggleBreak)
            .name("breakmode").checked(b -> canvas.breaking());
        bar.button(Icon.diagonal, Styles.clearNoneTogglei, canvas::toggleDiagonal)
            .name("diagonal").checked(b -> canvas.diagonal());
        bar.button(Icon.copy, Styles.clearNoneTogglei, canvas::rotateOrSelect).name("rotate-select")
            .checked(b -> canvas.selecting()).update(b -> {
                boolean arrow = canvas.building != null && canvas.building.rotate && !canvas.breaking();
                b.getImage().setDrawable(arrow ? Icon.right : Icon.copy);
                b.getImage().setRotationOrigin(arrow ? canvas.rotation() * 90 : 0, arc.util.Align.center);
                b.setDisabled(!arrow && canvas.pending());
            });
        bar.button(Icon.ok, Styles.clearNonei, canvas::confirmPlans)
            .name("confirmplace").visible(canvas::pending).disabled(b -> view.busy());
    }

    private static void showInfo(Block block) {
        Vars.ui.content.show(block);
        Events.fire(new BlockInfoEvent());
    }

    private void updateInfo() {
        // Keep the card open while moving from a block over the planet tabs to the "?" button.
        var cursor = Core.scene.getHoverElement();
        if (cursor == null || !cursor.isDescendantOf(this) || palette.overMenu(cursor) && !cursor.isDescendantOf(palette.pane)) {
            hovered = null;
        }
        var focus = Core.scene.getScrollFocus();
        if (focus != null && focus.isDescendantOf(this) && (cursor == null || !cursor.isDescendantOf(focus))) {
            Core.scene.setScrollFocus(null);
        }
        Block block = hovered != null ? hovered : view.canvas.building;
        boolean inspect = block == null;
        Piece piece = view.canvas.hoveredPiece();
        if (inspect && piece != null) block = NativeLayout.block(piece);
        // Reserve room for the title and editing controls above the stock hover panel.
        float available = (view.hud.paletteTop() - palette.getPrefHeight()) / Scl.scl(1f) - divider;
        if (displayed == block && inspect == inspecting && infoLimit == available) return;
        displayed = block;
        inspecting = inspect;
        infoLimit = available;
        info.clearChildren();
        if (Vars.mobile && available <= 0) return;
        if (block == null && available >= idleHeight) {
            info.add(new Table(Tex.buttonEdge2)).growX().height(idleHeight).row();
        } else if (block != null && available >= 48) {
            var top = new Table(Tex.buttonEdge2);
            top.table(body -> buildInfo(body, displayed)).growX();
            info.pane(Styles.noBarPane, top).maxHeight(available).scrollX(false).growX().row();
        }
        info.image().color(Pal.gray).height(divider).growX();
        invalidateHierarchy();
    }

    private void buildInfo(Table body, Block block) {
        body.top().left().margin(5);
        body.table(header -> {
            header.left();
            header.image(block.uiIcon).scaling(Scaling.fit).size(32);
            header.labelWrap(inspecting ? block.localizedName : block.localizedName + combo(block)).left().width(190).padLeft(5);
            if (inspecting) return;
            header.add().growX();
            header.button("?", Styles.flatBordert, () -> showInfo(block))
                .size(40).padTop(-5).padRight(-5).right().grow().name("blockinfo");
        }).growX().left().row();
        // A hovered draft building has no live bars or inventories.
        if (inspecting) return;
        body.table(cost -> {
            cost.top().left();
            for (var item : block.requirements) {
                cost.table(line -> {
                    line.image(item.item.uiIcon).size(16);
                    line.add(Dialogs.fittedLabel(item.item.localizedName)).maxWidth(140).fillX().color(Color.lightGray)
                        .padLeft(2).left().get().setEllipsis(true);
                    line.add("*/" + item.amount).padLeft(5);
                }).left().row();
            }
        }).growX().left().margin(3);
    }

    private String combo(Block block) {
        if (Vars.mobile) return "";
        int index = blocks().indexOf(block);
        if (index < 0 || index > 99) return "";
        int tens = (index + 1) / 10;
        if (numbers[category.ordinal()].isUnset() || numbers[index % 10].isUnset()
                || index >= 10 && numbers[tens - 1].isUnset()) return "";
        return Core.bundle.format("placement.blockselectkeys", numbers[category.ordinal()].value.key)
            + (index < 10 ? "" : numbers[tens - 1].value.key + ",") + numbers[index % 10].value.key + "]";
    }

    void picked(Block block) {
        selected.put(block.category, block);
        if (planet != 2 && !pages.getOrDefault(block.category, List.of()).contains(block)) {
            category = block.category;
            changePlanet(2);
        }
        if (pages.containsKey(block.category)) open(block.category, false);
    }

    private void open(Category next, boolean select) {
        if (next != category) {
            scroll.put(category, palette.pane.getScrollY());
            category = next;
            rebuildCategory();
        }
        if (select) choose(remembered());
    }

    private Block remembered() {
        Block last = selected.get(category);
        return blocks().contains(last) ? last : blocks().get(0);
    }

    private void choose(Block block) {
        if (view.canvas.building != block) view.canvas.build(block);
        selected.put(category, block);
    }

    boolean shortcut(KeyCode key) {
        for (int i = 0; i < numbers.length; i++) {
            if (key != numbers[i].value.key) continue;
            if (Time.timeSinceMillis(lastDigit) > 400) {
                Category next = Category.all[i];
                if (!pages.containsKey(next)) return true;
                open(next, view.canvas.building != null);
                firstDigit = 0;
                lastDigit = Time.millis();
            } else {
                // The stock sequence accepts both 3,0 and 3,1,0 for the tenth transport block.
                int index = firstDigit == 0 ? i : firstDigit * 10 + (i + 1) % 10 - 1;
                lastDigit = firstDigit == 0 ? Time.millis() : 0;
                firstDigit = i + 1;
                if (index < blocks().size()) choose(blocks().get(index));
            }
            return true;
        }
        if (key == Binding.categoryPrev.value.key || key == Binding.categoryNext.value.key) {
            Category next = category;
            do next = key == Binding.categoryPrev.value.key ? next.prev() : next.next();
            while (!pages.containsKey(next));
            open(next, true);
            return true;
        }
        if (key == Binding.blockInfo.value.key && displayed != null) {
            showInfo(displayed);
            return true;
        }
        int n = blocks().size(), i = blocks().indexOf(remembered());
        if (key == Binding.blockSelectLeft.value.key) i = (i + n - 1) % n;
        else if (key == Binding.blockSelectRight.value.key) i = (i + 1) % n;
        else if (key == Binding.blockSelectUp.value.key) i = i >= gridColumns ? i - gridColumns : i + (n - 1 - i) / gridColumns * gridColumns;
        else if (key == Binding.blockSelectDown.value.key) i = i + gridColumns < n ? i + gridColumns : i % gridColumns;
        else return false;
        choose(blocks().get(i));
        return true;
    }
}
