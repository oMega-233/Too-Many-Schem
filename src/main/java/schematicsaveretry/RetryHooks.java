package schematicsaveretry;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.scene.event.VisibilityListener;
import arc.scene.ui.Dialog;
import arc.scene.ui.Label;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import mindustry.game.EventType.Trigger;

/** Adds a return action to existing dialogs without replacing UI or input controllers. */
public final class RetryHooks{
    private Dialog previous;

    private RetryHooks(){}

    public static void install(boolean retry, boolean clipboard){
        if(retry) Events.run(Trigger.update, new RetryHooks()::watchDialog);
        if(clipboard) Events.run(Trigger.update, new ClipboardButtons()::update);
    }

    void watchDialog(){
        Dialog dialog = Core.scene.getDialog();
        if(dialog == previous) return;
        previous = dialog;
        if(dialog == null || !dialog.title.getText().toString().equals(Core.bundle.get("schematic.add"))) return;
        TextField field = dialog.cont.find(element -> element instanceof TextField);
        if(field == null || dialog.getListeners().find(listener -> listener instanceof NameListener) != null) return;
        dialog.addListener(new NameListener(dialog, field));
    }

    private static class NameListener extends VisibilityListener{
        private final Dialog nameDialog;
        private final TextField field;

        NameListener(Dialog nameDialog, TextField field){
            this.nameDialog = nameDialog;
            this.field = field;
        }

        @Override
        public boolean hidden(){
            // The native submit callback creates the confirmation before hiding the name dialog.
            Dialog confirmation = Core.scene.getDialog();
            if(confirmation == null || confirmation == nameDialog) return false;
            Label message = confirmation.cont.find(element -> element instanceof Label &&
                ((Label)element).getText().toString().equals(Core.bundle.get("schematic.replace")));
            if(message == null) return false;
            TextButton cancel = confirmation.buttons.find(element -> element instanceof TextButton &&
                ((TextButton)element).getText().toString().equals(Core.bundle.get("cancel")));
            if(cancel == null) return false;

            Runnable retry = () -> Core.app.post(() -> {
                nameDialog.show();
                Core.scene.setKeyboardFocus(field);
                field.setCursorPosition(field.getText().length());
            });
            cancel.clicked(retry);
            confirmation.keyDown(KeyCode.escape, retry);
            confirmation.keyDown(KeyCode.back, retry);
            return false;
        }
    }
}
