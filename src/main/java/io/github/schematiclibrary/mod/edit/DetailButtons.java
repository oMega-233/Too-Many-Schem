package io.github.schematiclibrary.mod.edit;

import arc.scene.ui.TextButton;
import mindustry.game.Schematic;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fired once per Details window. The same buttons survive layout changes.
 * <pre>{@code
 * Events.on(DetailButtons.class, e -> e.add(new TextButton("Inspect"), MyMod::inspect));
 * }</pre>
 */
public final class DetailButtons {
    final List<TextButton> extra = new ArrayList<>();
    private final Details view;

    DetailButtons(Details view) {
        this.view = view;
    }

    /** The callback borrows the current preview at click time. Do not mutate or retain it. */
    public void add(TextButton button, Consumer<Schematic> action) {
        button.getLabel().setWrap(false);
        button.setDisabled(() -> view.preview == null || view.preview.tiles.isEmpty() || !view.problem.isEmpty());
        button.clicked(() -> action.accept(view.preview));
        extra.add(button);
    }
}
