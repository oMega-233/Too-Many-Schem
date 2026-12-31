package io.github.schematiclibrary.mod.browse;

import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.ClickListener;
import arc.scene.event.InputEvent;
import arc.util.Timer;
import io.github.schematiclibrary.mod.Dialogs;

/** A hold consumes its release, even if the action rebuilds the pressed control. */
final class HoldClick extends ClickListener {
    private final Element owner;
    private final Runnable tap, hold;
    private Timer.Task pending;

    HoldClick(Element owner, KeyCode key, Runnable tap, Runnable hold) {
        super(key);
        this.owner = owner;
        this.tap = tap;
        this.hold = hold;
        owner.addListener(this);
    }

    @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode key) {
        if (!super.touchDown(event, x, y, pointer, key)) return false;
        pending = Timer.schedule(() -> {
            var top = Dialogs.top();
            if (!isPressed() || top == null || !owner.isDescendantOf(top)) return;
            cancel();
            hold.run();
        }, .42f);
        return true;
    }

    @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
        super.touchDragged(event, x, y, pointer);
        if (!isPressed()) pending.cancel();
    }

    @Override public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode key) {
        pending.cancel();
        super.touchUp(event, x, y, pointer, key);
    }

    @Override public void clicked(InputEvent event, float x, float y) {
        tap.run();
    }
}
