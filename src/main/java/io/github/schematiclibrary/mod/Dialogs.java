package io.github.schematiclibrary.mod;

import arc.Core;
import arc.func.Boolf;
import arc.func.Prov;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Dialog;
import arc.scene.ui.Label;
import arc.scene.ui.Tooltip;
import mindustry.ui.Styles;

/** Scene.getDialog() only checks direct keyboard/scroll focus, which can be a child control. */
public final class Dialogs {
    private Dialogs() {}

    /** Arc rounds cell widths to pixels. A fractional shortfall can replace the last glyph with "...". */
    public static Label fittedLabel(String text) {
        return new Label(text) {
            @Override public float getPrefWidth() {
                return (float)Math.ceil(super.getPrefWidth());
            }
        };
    }

    public static void showOverflow(Label label) {
        showOverflow(label, label::getText);
    }

    /** Check the current width on entry, including paths shortened before Arc applies ellipsis. */
    public static void showOverflow(Label label, Prov<CharSequence> fullText) {
        label.addListener(new Tooltip(t -> t.background(Styles.black9).margin(8f)) {
            @Override public void show(Element actor, float x, float y) {
                var text = fullText.get();
                if (!clipped(label, text)) return;
                container.clearChildren();
                container.add(text).width(380).wrap();
                super.show(actor, x, y);
            }
        });
    }

    static boolean clipped(Label label, CharSequence text) {
        return !text.isEmpty() && (!label.textEquals(text) || label.getPrefWidth() > label.getWidth());
    }

    public static Dialog top() {
        var elements = Core.scene.getElements();
        for (int i = elements.size - 1; i >= 0; i--) {
            if (elements.get(i) instanceof Dialog dialog && dialog.visible) return dialog;
        }
        return null;
    }

    public static void shortcuts(Dialog dialog, Runnable undo, Runnable paste) {
        shortcuts(dialog, undo, paste, key -> false);
    }

    public static void shortcuts(Dialog dialog, Runnable undo, Runnable paste, Boolf<KeyCode> navigation) {
        // A click on a preview can leave keyboard focus on the scene root.
        var listener = new InputListener() {
            @Override public boolean keyDown(InputEvent event, KeyCode key) {
                if (top() != dialog || Core.scene.hasField()) return false;
                if (!Core.input.ctrl()) {
                    if (!navigation.get(key)) return false;
                } else if (key == KeyCode.z && undo != null) undo.run();
                else if (key == KeyCode.v && paste != null) paste.run();
                else return false;
                event.stop();
                return true;
            }
        };
        dialog.shown(() -> Core.scene.addCaptureListener(listener));
        dialog.hidden(() -> Core.scene.removeCaptureListener(listener));
    }
}
