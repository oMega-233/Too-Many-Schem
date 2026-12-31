package io.github.schematiclibrary.mod.browse;

import arc.scene.event.VisibilityListener;
import arc.scene.ui.Dialog;
import arc.util.Log;
import mindustry.ui.dialogs.SchematicsDialog;

/** Keep the game's dialog and its other listeners. Only replace the eager list built on show. */
final class StockBrowser {
    private StockBrowser() {}

    static void install(SchematicsDialog dialog, Runnable shell) {
        var listeners = dialog.getListeners();
        for (int i = 0; i < listeners.size; i++) {
            var listener = listeners.get(i);
            if (!(listener instanceof VisibilityListener) || !isStockShow(listener, dialog)) continue;
            listeners.set(i, new VisibilityListener() {
                @Override public boolean shown() {
                    shell.run();
                    return false;
                }
            });
            return;
        }
        // On an unfamiliar client the ordinary mount can still adopt the native controls.
        Log.debug("Too Many Schem: using the client's default schematic list setup.");
    }

    private static boolean isStockShow(Object listener, SchematicsDialog dialog) {
        // Dialog.shown wraps a Runnable. Match the lambda owner, never a position,
        // a lambda index, or a callback installed by another mod.
        var type = listener.getClass();
        if (type.getEnclosingClass() != Dialog.class) return false;
        try {
            type.getDeclaredMethod("shown");
            for (var field : type.getDeclaredFields()) {
                if (field.getType() != Runnable.class) continue;
                field.setAccessible(true);
                var callback = field.get(listener);
                var owner = callback.getClass();
                if (!mindustry.Vars.mobile) {
                    return Class.class.getMethod("getNestHost").invoke(owner) == SchematicsDialog.class;
                }
                // D8 emits a synthetic class instead of a JVM nestmate. Require the
                // game's class loader, owner and captured dialog, independent of numbering.
                if (!owner.isSynthetic() || owner.getClassLoader() != SchematicsDialog.class.getClassLoader()
                    || !owner.getName().startsWith(SchematicsDialog.class.getName() + "$$")) return false;
                for (var capture : owner.getDeclaredFields()) {
                    if (capture.getType() != SchematicsDialog.class) continue;
                    capture.setAccessible(true);
                    if (capture.get(callback) == dialog) return true;
                }
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // Hidden and unrelated visibility listeners do not define shown().
        }
        return false;
    }
}
