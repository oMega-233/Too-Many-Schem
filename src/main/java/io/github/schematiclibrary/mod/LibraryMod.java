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
            library = new Library(features);
            SchematicAbacus.install(library);
            Browser.install(library);
            Management.install(library);
            Events.on(DisposeEvent.class, ignored -> {
                library.close();
                if (library.displays()) DisplayOverlay.disposeAll();
            });
            library.start();
        });
    }
}
