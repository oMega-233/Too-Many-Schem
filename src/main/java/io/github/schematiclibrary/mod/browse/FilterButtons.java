package io.github.schematiclibrary.mod.browse;

import arc.input.KeyCode;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextButton.TextButtonStyle;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.browse.BrowseQuery.Range;
import mindustry.gen.Tex;
import mindustry.ui.Styles;

/** Change only the native frame. Never recolor a block icon or rewrite a tag. */
final class FilterButtons {
    static final TextButtonStyle excluded = new TextButtonStyle(Styles.togglet);
    static {
        excluded.checked = excluded.checkedOver = excluded.down = Tex.buttonRed;
    }

    static TextButton tag(String label, BrowseQuery query, Runnable changed) {
        Boolean selection = query.tags.get(label);
        var button = new TextButton(label, Boolean.FALSE.equals(selection) ? excluded : Styles.togglet);
        button.setChecked(selection != null);
        button.clicked(() -> {
            query.tag(label, false);
            changed.run();
        });
        button.clicked(KeyCode.mouseRight, () -> {
            query.tag(label, true);
            changed.run();
        });
        return button;
    }

    static void blocks(Table strip, BrowseQuery query, Runnable changed) {
        query.blocks.forEach((key, range) -> {
            boolean absent = Range.absent.equals(range);
            String text = BlockPicker.name(key) + (absent ? "" : " " + range.label()) + " ×";
            strip.button(text, absent ? excluded : Styles.togglet, () -> {
                query.blocks.remove(key);
                changed.run();
            }).checked(true).name("filter-" + key);
        });
    }
}
