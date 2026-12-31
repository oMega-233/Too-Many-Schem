package io.github.schematiclibrary.mod.browse;

import arc.scene.event.VisibilityListener;
import arc.scene.ui.Dialog;
import arc.util.Log;
import mindustry.ui.dialogs.SchematicsDialog;

/** Keep the game's dialog and its other listeners. Only replace the eager list built on show. */
final class StockBrowser {
    private StockBrowser() {}

    static void install(SchematicsDialog dialog, Runnable shell) {
        if (mindustry.Vars.mobile) return; // ART has no JVM nest host. Use the ordinary mount.
        var listeners = dialog.getListeners();
        for (int i = 0; i < listeners.size; i++) {
            var listener = listeners.get(i);
            if (!(listener instanceof VisibilityListener) || !isStockShow(listener)) continue;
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

    private static boolean isStockShow(Object listener) {
        // Dialog.shown wraps a Runnable. Match the lambda owner, never a position,
        // compiler-generated name, or a callback installed by another mod.
        var type = listener.getClass();
        if (type.getEnclosingClass() != Dialog.class) return false;
        try {
            type.getDeclaredMethod("shown");
            for (var field : type.getDeclaredFields()) {
                if (field.getType() != Runnable.class) continue;
                field.setAccessible(true);
                return Class.class.getMethod("getNestHost").invoke(field.get(listener).getClass()) == SchematicsDialog.class;
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // Hidden and unrelated visibility listeners do not define shown().
        }
        return false;
    }
}
