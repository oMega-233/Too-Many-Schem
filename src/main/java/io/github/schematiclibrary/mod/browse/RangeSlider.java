package io.github.schematiclibrary.mod.browse;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.layout.Scl;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import java.util.function.Consumer;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/** One scale for both limits. Only the upper handle can reach the final infinity stop. */
final class RangeSlider extends Element {
    private int end, pointer = -1;
    private Range range = Range.any;
    private boolean lower, together;
    private float start;
    private final Consumer<Range> changed;

    RangeSlider(Consumer<Range> changed) {
        this.changed = changed;
        addListener(new InputListener() {
            @Override public boolean touchDown(InputEvent e, float x, float y, int id, KeyCode key) {
                if (key != KeyCode.mouseLeft || dragging()) return false;
                pointer = id;
                start = x;
                lower = nearer(x);
                together = range.min() == range.max() && Math.abs(x - center(range.min())) < radius();
                if (!together) drag(x);
                return true;
            }

            @Override public void touchDragged(InputEvent e, float x, float y, int id) {
                if (id != pointer) return;
                if (together) {
                    if (Math.abs(x - start) < Scl.scl(2)) return;
                    lower = x < start;
                    together = false;
                }
                drag(x);
            }

            @Override public void touchUp(InputEvent e, float x, float y, int id, KeyCode key) {
                if (id == pointer) pointer = -1;
            }

            @Override public boolean scrolled(InputEvent e, float x, float y, float dx, float dy) {
                step(nearer(x), dy);
                return true;
            }
        });
    }

    void bind(Range value, int last) {
        range = value;
        end = last + 1;
    }

    boolean dragging() { return pointer >= 0; }
    private float radius() { return Scl.scl(10); }
    private float span() { return Math.max(1, width - 2 * radius()); }
    private float center(int n) { return radius() + span() * Math.min(n, end) / end; }
    private boolean nearer(float x) { return x <= (center(range.min()) + center(range.max())) / 2; }

    private void drag(float x) {
        int stop = Math.round((x - radius()) / span() * end);
        changed.accept(move(range, lower, stop, end));
    }

    void step(boolean low, float delta) {
        int current = low ? range.min() : Math.min(end, range.max());
        changed.accept(move(range, low, current - (int)Math.signum(delta), end));
    }

    static Range move(Range value, boolean low, int stop, int end) {
        if (low) return new Range(Mathf.clamp(stop, 0, Math.min(value.max(), end - 1)), value.max());
        return new Range(value.min(), stop >= end ? Range.unlimited : Math.max(value.min(), stop));
    }

    @Override public void draw() {
        float left = x + center(range.min()), right = x + center(range.max()), mid = y + height / 2;
        float size = radius() * 2;
        var style = Styles.defaultSlider;
        Draw.color(Color.white, parentAlpha);
        style.background.draw(x, mid - size / 2, width, size);
        Draw.color(Pal.accent, parentAlpha);
        Fill.crect(left, mid - Scl.scl(2), right - left, Scl.scl(4));
        for (int i = 0; i < 2; i++) {
            boolean active = dragging() && (i == 0) == lower;
            Draw.color(active ? Pal.accent : Color.white, parentAlpha);
            var knob = active && style.knobDown != null ? style.knobDown : style.knob;
            knob.draw((i == 0 ? left : right) - radius(), mid - size * .7f, size, size * 1.4f);
        }
        Draw.reset();
    }
}
