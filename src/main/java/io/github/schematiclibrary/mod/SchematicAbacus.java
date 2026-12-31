package io.github.schematiclibrary.mod;

import arc.Events;
import arc.scene.ui.Dialog;
import arc.scene.ui.TextButton;
import arc.struct.ObjectIntMap;
import arc.util.Log;
import io.github.schematiclibrary.mod.edit.DetailButtons;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.world.Block;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Schematic Parse 4.6 looks up the stock dialog title by name, which cannot identify a draft. */
final class SchematicAbacus {
    private ObjectIntMap<Block> imported;

    static void install(Library library) {
        var mod = Vars.mods.getMod("schematicparse");
        if (mod == null || !mod.enabled() || mod.loader == null) return;
        try {
            var type = mod.loader.loadClass("sp.Calculator");
            Method importShow = type.getMethod("importShow", ObjectIntMap.class);
            if (!(type.getField("ui").get(null) instanceof Dialog calculator)) return;
            Events.on(DetailButtons.class, buttons -> {
                var session = new SchematicAbacus();
                var button = new TextButton("@ui.calculator");
                button.name = "schematic-abacus";
                buttons.add(button, schematic -> session.open(schematic, calculator, importShow, library));
            });
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.warn("Schematic Parse integration unavailable: @", e);
        }
    }

    private void open(Schematic schematic, Dialog calculator, Method importShow, Library library) {
        var counts = new ObjectIntMap<Block>();
        for (var tile : schematic.tiles) counts.increment(tile.block);
        // Reopening an unchanged layout must preserve the player's balancing work.
        if (counts.equals(imported)) {
            calculator.show();
            return;
        }
        try {
            importShow.invoke(calculator, counts);
            imported = counts;
        } catch (InvocationTargetException e) {
            library.error(e.getCause());
        } catch (IllegalAccessException e) {
            library.error(e);
        }
    }
}
