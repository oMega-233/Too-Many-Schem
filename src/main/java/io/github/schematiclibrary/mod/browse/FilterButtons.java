package io.github.schematiclibrary.mod.browse;

import arc.func.Boolp;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.Touchable;
import mindustry.graphics.Pal;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextButton.TextButtonStyle;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import java.util.function.Consumer;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.ui.Styles;

/** Change only the native frame. Never recolor a block icon or rewrite a tag. */
final class FilterButtons {
    private static final TextButtonStyle excluded = new TextButtonStyle(Styles.togglet);
    static {
        excluded.checked = excluded.checkedOver = excluded.down = Tex.buttonRed;
    }

    static TextButton tag(String label, BrowseQuery query, Runnable changed, Runnable hide) {
        Boolean selection = query.tags.get(label);
        var button = new TextButton(label, Boolean.FALSE.equals(selection) ? excluded : Styles.togglet);
        button.setChecked(selection != null);
        button.clicked(() -> {
            query.tag(label, false);
            changed.run();
        });
        Runnable exclude = () -> {
            query.tag(label, true);
            changed.run();
        };
        if (hide == null) button.clicked(KeyCode.mouseRight, exclude);
        else new HoldClick(button, KeyCode.mouseRight, exclude, hide);
        return button;
    }

    /** Overlay the glyphs without affecting native button measurement or hit testing. */
    static void mark(Element label, Boolp hidden) {
        var slash = new Element() {
            @Override public void draw() {
                if (!hidden.get()) return;
                float dx = Math.min(label.getWidth() * .45f, Scl.scl(19f));
                float dy = Scl.scl(12f);
                // Arc folds non-transforming group offsets into the child being drawn.
                float cx = x + label.x + label.getWidth() / 2, cy = y + label.y + label.getHeight() / 2;
                Lines.stroke(Scl.scl(5));
                Draw.color(Color.black, .65f * parentAlpha);
                Lines.line(cx - dx, cy - dy, cx + dx, cy + dy);
                Lines.stroke(Scl.scl(2));
                Draw.color(Pal.remove, .92f * parentAlpha);
                Lines.line(cx - dx, cy - dy, cx + dx, cy + dy);
                Draw.reset();
            }
        };
        slash.touchable = Touchable.disabled;
        label.parent.addChild(slash);
    }

    static void blocks(Table strip, BrowseQuery query, Consumer<String> edit, Runnable changed) {
        query.blocks.forEach((key, range) -> {
            boolean absent = Range.absent.equals(range);
            String text = BlockPicker.name(key) + (absent ? "" : " " + range.label());
            strip.table(absent ? Tex.buttonRed : Tex.button, chip -> {
                chip.margin(0);
                chip.button(b -> b.add(text).padLeft(8), Styles.emptyi, () -> edit.accept(key)).height(36).name("filter-" + key);
                chip.button(Icon.cancelSmall, Styles.emptyi, () -> {
                    query.blocks.remove(key);
                    changed.run();
                }).size(32).padRight(4).name("remove-filter-" + key);
            });
        });
    }
}
