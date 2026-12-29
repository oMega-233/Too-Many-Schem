package io.github.schematiclibrary.mod;

import arc.files.Fi;
import arc.graphics.gl.FrameBuffer;
import arc.struct.ObjectSet;
import arc.struct.OrderedMap;
import arc.util.Log;
import arc.util.Reflect;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.game.Schematics;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The only adapter allowed to mutate the host registry. All calls run on the app thread. */
final class GameSchematics {
    private final Path root;
    private final Map<Path, Schematic> local = new HashMap<>();

    GameSchematics(Path root) { this.root = root; }

    static boolean binary(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".msch");
    }

    Path path(Schematic schematic) {
        if (schematic == null || schematic.mod != null || schematic.file == null) return null;
        Path path = schematic.file.file().toPath().toAbsolutePath().normalize();
        return LibraryFiles.contains(root, path) && binary(path) ? path : null;
    }

    Schematic registered(SchematicInput input) {
        return input.source().map(local::get).orElse(null);
    }

    Schematic decode(SchematicInput input) {
        if (!input.structurallyReadable()) return null;
        try {
            Schematic result = Schematics.read(new ByteArrayInputStream(input.rawBytes()));
            if (!result.tags.containsKey("name")) input.source().ifPresent(path ->
                result.tags.put("name", new Fi(path.toFile()).nameWithoutExtension()));
            return result;
        } catch (IOException | RuntimeException e) {
            Log.debug("Unable to create native preview: @", e.toString());
            return null;
        }
    }

    // Schematics.add/remove perform real writes/deletes. Only update their in-memory counterparts.
    void reconcile(FileIndex.Snapshot before, FileIndex.Snapshot now, Set<Path> touched) {
        local.clear();
        boolean changed = false;
        for (Schematic item : Vars.schematics.all().copy()) {
            Path path = path(item);
            if (path == null) continue;
            SchematicInput old = before.files().get(path);
            if (touched.contains(path) || old != null && old != now.files().get(path)) {
                Vars.schematics.all().remove(item, true);
                Vars.schematics.getLoadouts().each((core, list) -> list.remove(item, true));
                disposePreview(item);
                changed = true;
            } else {
                local.put(path, item);
            }
        }
        for (SchematicInput input : now.ordered()) {
            Path path = input.source().orElseThrow();
            if (local.containsKey(path) || !binary(path)) continue;
            Schematic item = decode(input);
            if (item == null) continue;
            item.file = new Fi(path.toFile());
            Vars.schematics.all().add(item);
            local.put(path, item);
            if (item.hasCore()) Reflect.invoke(Schematics.class, Vars.schematics, "checkLoadout",
                new Object[]{item, true}, Schematic.class, boolean.class);
            changed = true;
        }
        if (changed) Vars.schematics.all().sort();
    }

    void disposePreview(Schematic item) {
        OrderedMap<Schematic, FrameBuffer> previews = Reflect.get(Schematics.class, Vars.schematics, "previews");
        ObjectSet<Schematic> errored = Reflect.get(Schematics.class, Vars.schematics, "errored");
        FrameBuffer buffer = previews.remove(item);
        if (buffer != null) buffer.dispose();
        errored.remove(item);
    }
}
