package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.layout.Scl;
import arc.util.Timer;

/** Let ScrollPane own ordinary swipes. Claim touch focus only after a stationary hold. */
abstract class HoldDrag extends InputListener {
    private float startX, startY;
    private Timer.Task timer;
    private boolean active;

    abstract boolean start(float x, float y);
    abstract void drag(float x, float y);
    void end(float x, float y, boolean cancel) {}

    @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode key) {
        if (pointer != 0 || key != KeyCode.mouseLeft) return false;
        Element owner = event.listenerActor;
        startX = x;
        startY = y;
        timer = Timer.schedule(() -> {
            if (owner.getScene() == null || !start(x, y)) return;
            active = true;
            Core.scene.cancelTouchFocusExcept(this, owner);
        }, .42f);
        return true;
    }

    @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
        if (active) drag(x, y);
        else if (Math.hypot(x - startX, y - startY) > Scl.scl(10)) timer.cancel();
    }

    @Override public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode key) {
        timer.cancel();
        if (active) end(x, y, event.isTouchFocusCancel());
        active = false;
    }
}
