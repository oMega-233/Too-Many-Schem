package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.graphics.Color;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.Slider;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.util.Scaling;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/** Live block filter with a separate, unbounded detent past the largest finite value. */
final class RangePanel extends Table {
    static final int panelHeight = 146;
    private final Slider low = new Slider(0, 1, 1, false), high = new Slider(0, 2, 1, false);
    private final TextField min, max;
    private final Image icon;
    private final Label title;
    private final BiConsumer<String, Range> changed;
    private String block;
    private Range proposed = Range.any;
    private int maximum;
    private boolean syncing;

    RangePanel(Library lib, BiConsumer<String, Range> changed, Consumer<String> clear) {
        this.changed = changed;
        min = field(true);
        max = field(false);
        var bar = table().growX().padBottom(3).get();
        icon = bar.image().scaling(Scaling.fit).size(32).padRight(5).get();
        title = bar.add("").name("range-block-name").growX().minWidth(0).ellipsis(true).left().get();
        bar.image(Icon.pencilSmall).size(20).color(Pal.accent).visible(this::typing);
        row();
        var bounds = table().growX().get();
        bounds.defaults().height(34).pad(2);
        bounds.add(lib.t("At least", "至少")).fontScale(.85f).left();
        bounds.add(low).name("range-low").growX().minWidth(0);
        bounds.add(min).name("range-min").width(72).row();
        bounds.add(lib.t("At most", "最多")).fontScale(.85f).left();
        bounds.add(high).name("range-high").growX().minWidth(0);
        max.name = "range-max";
        var hint = new Table();
        hint.touchable = Touchable.disabled;
        hint.left().add("∞").fontScale(1.35f).color(Color.lightGray).padLeft(8).padBottom(4);
        hint.visible(() -> max.getText().isEmpty() && !max.hasKeyboard());
        bounds.stack(max, hint).width(72);
        row();
        table(t -> {
            t.defaults().height(34).growX().uniformX().pad(1);
            t.button("≥", () -> change(new Range(proposed.min(), Range.unlimited)))
                .tooltip(lib.t("Keep the minimum and remove the maximum", "保留下限，取消上限"));
            t.button("≤", () -> change(new Range(0, proposed.max() == Range.unlimited ? proposed.min() : proposed.max())))
                .tooltip(lib.t("At most the upper value", "不超过上限"));
            t.button("=", () -> change(new Range(proposed.min(), proposed.min())))
                .name("range-exact").tooltip(lib.t("Exactly the lower value", "正好等于下限"));
            t.button(Icon.cancel, Styles.emptyi, () -> clear.accept(block))
                .name("clear-range").tooltip(lib.t("Clear this filter", "清除此条件"));
        }).growX();
        low.moved(n -> slide(true, (int)n));
        high.moved(n -> slide(false, n == high.getMaxValue() ? Range.unlimited : (int)n));
        wheel(low, true);
        wheel(high, false);
    }

    void focusLower() {
        min.requestKeyboard();
        min.selectAll();
    }

    boolean typing() { return min.hasKeyboard() || max.hasKeyboard(); }
    boolean dragging() { return low.isDragging() || high.isDragging(); }

    /** Binding a hover preview must never apply a filter or reset a drag in progress. */
    void bind(String key, int maximum, Range value) {
        if (key.equals(block) && maximum == this.maximum && value.equals(proposed)) return;
        block = key;
        this.maximum = maximum;
        var type = Vars.content.block(key);
        title.setText(type == null ? key : type.localizedName);
        if (type == null) icon.setDrawable(Icon.warning);
        else icon.setDrawable(type.uiIcon);
        int limit = Math.max(1, Math.max(maximum, value.max() == Range.unlimited ? value.min() : value.max()));
        syncing = true;
        low.setRange(0, limit);
        high.setRange(0, limit + 1);
        sync(value);
    }

    private TextField field(boolean lower) {
        var field = new TextField();
        field.setProgrammaticChangeEvents(false);
        field.setMaxLength(7);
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
        if (next.equals(proposed)) return;
        sync(next);
        changed.accept(block, next);
    }

    private void sync(Range next) {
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
        syncing = false;
    }

    private static void syncText(TextField field, String text) {
        if (!field.getText().equals(text)) field.setText(text);
    }
}
