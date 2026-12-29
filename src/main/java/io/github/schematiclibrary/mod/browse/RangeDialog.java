package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Label;
import arc.scene.ui.Slider;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import java.util.List;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/** Live block filter with a separate, unbounded detent past the largest finite value. */
final class RangeDialog extends Browser.Popup {
    private final BrowseQuery query;
    private final List<BrowseEntry> rows;
    private final String block;
    private final Slider low, high;
    private final TextField min, max;
    private final Label count;
    private Range proposed;
    private boolean syncing;
    private final Runnable changed;

    RangeDialog(Library lib, String block, int maximum, BrowseQuery query, List<BrowseEntry> rows, Runnable accepted) {
        changed = accepted;
        this.query = query;
        this.rows = rows;
        this.block = block;
        proposed = query.blocks.getOrDefault(block, Range.any);
        int limit = Math.max(1, Math.max(maximum, Math.max(proposed.min(), proposed.max() == Range.unlimited ? 0 : proposed.max())));
        low = new Slider(0, limit, 1, false);
        high = new Slider(0, limit + 1, 1, false);
        min = field(true);
        max = field(false);
        cont.table(bar -> {
            var type = mindustry.Vars.content.block(block);
            if (type != null) bar.image(type.uiIcon).size(24).padRight(6);
            bar.add(BlockPicker.name(block)).color(Pal.accent).left().growX().minWidth(0).ellipsis(true);
            bar.add(lib.t("Library max ", "库中最多 ") + maximum).color(arc.graphics.Color.lightGray);
        }).growX().row();
        Table bounds = cont.table().get();
        bounds.defaults().pad(5);
        bounds.add(lib.t("At least", "至少"));
        bounds.add(low).width(225);
        bounds.add(min).width(88).row();
        bounds.add(lib.t("At most", "最多"));
        bounds.add(high).width(225);
        bounds.add(max).width(88);
        cont.row();
        cont.table(t -> {
            t.defaults().size(76, 46).pad(2);
            t.button("≥", () -> change(new Range(proposed.min(), Range.unlimited)))
                .tooltip(lib.t("At least the lower value", "不低于下限"));
            t.button("≤", () -> change(new Range(0, proposed.max() == Range.unlimited ? proposed.min() : proposed.max())))
                .tooltip(lib.t("At most the upper value", "不超过上限"));
            t.button("=", () -> change(new Range(proposed.min(), proposed.min())))
                .tooltip(lib.t("Exactly the lower value", "正好等于下限"));
            t.button("∞", () -> change(new Range(proposed.min(), Range.unlimited)))
                .tooltip(lib.t("Remove the upper limit", "取消上限"));
        }).row();
        Table footer = cont.table().growX().get();
        count = footer.add("").growX().left().pad(5).get();
        footer.button(lib.t("Clear", "清除"), Styles.flatt, () -> {
            change(Range.any);
            hide();
        }).name("clear-range").height(40);
        low.moved(n -> slide(true, (int)n));
        high.moved(n -> slide(false, n == high.getMaxValue() ? Range.unlimited : (int)n));
        wheel(low, true);
        wheel(high, false);
        change(proposed);
    }

    private TextField field(boolean lower) {
        var field = new TextField();
        field.setProgrammaticChangeEvents(false);
        field.setMaxLength(7);
        if (!lower) field.setMessageText("∞");
        field.setValidator(s -> !lower && (s.isBlank() || s.equals("∞")) || s.matches("[0-9]{1,7}"));
        field.changed(() -> {
            if (!field.isValid()) return;
            String value = field.getText();
            int number = value.isBlank() || value.equals("∞") ? Range.unlimited : Integer.parseInt(value);
            slide(lower, number);
        });
        wheel(field, lower);
        return field;
    }

    private void wheel(Element item, boolean lower) {
        // Arc dispatches wheel events to the scroll focus, not the hovered element.
        item.addListener(new InputListener() {
            @Override public void enter(InputEvent e, float x, float y, int pointer, Element from) {
                if (pointer == -1) item.requestScroll();
            }
            @Override public boolean mouseMoved(InputEvent e, float x, float y) {
                item.requestScroll();
                return false;
            }
            @Override public void exit(InputEvent e, float x, float y, int pointer, Element to) {
                if (pointer == -1 && item.hasScroll()) Core.scene.setScrollFocus(null);
            }
        });
        item.scrolled(delta -> step(lower, delta));
    }

    private void step(boolean lower, float delta) {
        Slider slider = lower ? low : high;
        slider.setValue(slider.getValue() - Math.signum(delta));
    }

    private void slide(boolean lower, int value) {
        if (syncing) return;
        change(lower ? new Range(value, Math.max(value, proposed.max())) : new Range(Math.min(value, proposed.min()), value));
    }

    private void change(Range next) {
        proposed = next;
        syncing = true;
        int end = next.max() == Range.unlimited ? next.min() : next.max();
        if (end > low.getMaxValue()) {
            low.setRange(0, end);
            high.setRange(0, end + 1);
        }
        low.setValue(next.min());
        high.setValue(next.max() == Range.unlimited ? high.getMaxValue() : next.max());
        syncText(min, String.valueOf(next.min()));
        syncText(max, next.max() == Range.unlimited ? "" : String.valueOf(next.max()));
        count.setText(next.label() + "   " + query.count(rows, block, next) + " / " + rows.size());
        syncing = false;
        if (!next.equals(query.blocks.getOrDefault(block, Range.any))) {
            query.block(block, next);
            changed.run();
        }
    }

    private static void syncText(TextField field, String text) {
        if (!field.getText().equals(text)) field.setText(text);
    }
}
