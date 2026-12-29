package io.github.schematiclibrary.mod;

import arc.Events;
import io.github.schematiclibrary.mod.browse.Browser;
import io.github.schematiclibrary.mod.display.DisplayOverlay;
import io.github.schematiclibrary.mod.manage.Management;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.DisposeEvent;
import mindustry.mod.Mod;
import schematicsaveretry.RetryHooks;

import static io.github.schematiclibrary.mod.Features.Feature.*;

/** Client-only entry point. The original retry mod, when present, owns both of its hooks. */
public final class LibraryMod extends Mod {
    private Library library;

    public LibraryMod() {
        Events.on(ClientLoadEvent.class, event -> {
            if (Vars.headless || Vars.mobile) return;
            var features = new Features();
            var old = Vars.mods.getMod("schematic-save-retry");
            boolean standalone = old != null && old.enabled();
            features.installSettings(standalone);
            if (!standalone) RetryHooks.install(features.enabled(RETRY), features.enabled(CLIPBOARD));
            if (!features.enabled(BROWSER) && !features.enabled(MANAGEMENT) && !features.enabled(HISTORY)) return;
            library = new Library(features);
            if (library.browser() || library.history()) Browser.install(library);
            if (library.management() || library.history()) Management.install(library);
            Events.on(DisposeEvent.class, ignored -> {
                library.close();
                if (library.displays()) DisplayOverlay.disposeAll();
            });
            library.refresh();
        });
    }
}
