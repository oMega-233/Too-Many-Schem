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
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.util.function.Consumer;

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

    /** Snapshot the clipboard on the UI thread. Closing the loading dialog cancels navigation. */
    public static void readClipboard(Library lib, Consumer<SchematicInput> open) {
        String text = Core.app.getClipboardText();
        if (text == null || text.isBlank()) {
            Vars.ui.showInfo(lib.t("The clipboard is empty.", "剪贴板为空。"));
            return;
        }
        var pending = new BaseDialog(lib.t("Reading clipboard…", "正在读取剪贴板…"));
        pending.setFillParent(false);
        pending.addCloseButton();
        pending.show();
        lib.async(() -> SchematicInput.readBase64(text).assessLegacyConfigs(lib.catalog()), input -> {
            if (!pending.isShown()) return;
            pending.hide();
            if (input.structurallyReadable()) open.accept(input);
            else Vars.ui.showInfo(lib.t("Invalid schematic on clipboard", "剪贴板中的蓝图无效") + "\n" +
                input.issues().getFirst().detail().replace("[", "[["));
        }, error -> {
            if (pending.isShown()) {
                pending.hide();
                lib.error(error);
            }
        });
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
