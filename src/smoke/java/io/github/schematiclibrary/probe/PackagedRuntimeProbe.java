package io.github.schematiclibrary.probe;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.display.DisplayPreview;
import io.github.schematiclibrary.display.LogicDisplayPreview;
import io.github.schematiclibrary.files.ArchiveMode;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.mod.LibraryMod;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Runs against packaged classes with the game API, on the desktop VM or dexed for ART. */
public final class PackagedRuntimeProbe {
    public static void main(String[] args) throws Exception {
        System.out.println("Java " + System.getProperty("java.vm.version") + " / " + System.getProperty("os.name"));
        System.out.println(LibraryMod.class.getResource("/mod.hjson"));
        BlockCatalog.loadDefault().require("logic-display");
        byte[] first = document("显示屏");
        byte[] second = document("Edited");
        var preview = LogicDisplayPreview.evaluate(MschSchematic.read(first));
        require(preview.status() == DisplayPreview.Status.STATIC && preview.renderScreens().size() == 1,
            "catalog, icon, font and static display");
        var work = Files.createTempDirectory(Paths.get(args[0]), "schematic-runtime-");
        try {
            var game = Files.createDirectory(work.resolve("schematics"));
            var data = work.resolve("schematic-library");
            var store = new LibraryFilesStore(data, game);
            Path source = store.save(SchematicInput.read(first, null), game, "逻辑预览").changed().get(0);
            store.edit(SchematicInput.read(source), second);
            require(Arrays.equals(Files.readAllBytes(source), second), "atomic replacement");
            store = new LibraryFilesStore(data, game);
            store.reconcile();
            store.undo();
            require(Arrays.equals(Files.readAllBytes(source), first), "reopen and restore original bytes");
            Path other = Files.write(game.resolve("蓝图（副本）.msch"), second);
            store.editAll(Map.of(SchematicInput.read(source), second, SchematicInput.read(other), first));
            store = new LibraryFilesStore(data, game);
            store.reconcile();
            require(store.latest().paths().size() == 2 && Arrays.equals(Files.readAllBytes(source), second)
                && Arrays.equals(Files.readAllBytes(other), first), "one batch after restart");
            store.undo();
            require(Arrays.equals(Files.readAllBytes(source), first) && Arrays.equals(Files.readAllBytes(other), second),
                "one undo restores both original files");
            for (var method : ArchiveMode.values()) {
                store.archive(List.of(SchematicInput.read(source)), game, method);
                require(Files.notExists(source), "archive " + method);
                store = new LibraryFilesStore(data, game);
                require("显示屏".equals(store.latest().schematicName()), "recovery title after restart " + method);
                store.undo();
                require(Arrays.equals(Files.readAllBytes(source), first), "restore " + method);
            }
            store.undo();
            require(Files.notExists(source) && store.latest() == null, "saved copy undo order");
            var original = SchematicInput.read(other);
            store.updateLabels(original, "[test]");
            var tagged = MschSchematic.read(other);
            require("[test]".equals(tagged.tags.get("labels")) && tagged.width == 6 && tagged.height == 6
                && Arrays.equals((byte[])tagged.tiles.get(1).config, (byte[])MschSchematic.read(second).tiles.get(1).config)
                && store.latest() == null, "single label change keeps margins and processor bytes without undo");
            try {
                store.updateLabels(original, "[stale]");
                throw new AssertionError("stale label write");
            } catch (java.io.IOException expected) {
                require("[test]".equals(MschSchematic.read(other).tags.get("labels")), "reject stale label write");
            }
        } finally {
            try (var tree = Files.walk(work)) {
                for (Path path : tree.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) Files.delete(path);
            }
        }
    }

    private static byte[] document(String name) throws Exception {
        byte[] program = MschSchematic.writeLogicConfig("""
            draw clear 0 0 0 0 0 0
            draw image 40 40 @copper 32 0 0
            print "A"
            draw print 0 0 @bottomLeft
            drawflush display1
            end
            """, List.of(MschSchematic.logicLink("display1", 2, 2)));
        return MschSchematic.write(MschSchematic.create(6, 6, Map.of("name", name), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, program, 14, 0))));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        System.out.println("PASS " + message);
    }
}
