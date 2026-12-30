package io.github.schematiclibrary.mod;

import arc.Core;
import arc.Settings;
import arc.struct.Seq;
import arc.struct.StringMap;
import mindustry.game.Schematic;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.OrderedWork;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static io.github.schematiclibrary.mod.Features.Feature.*;
import static org.junit.jupiter.api.Assertions.*;

class LibraryTest {
    @Test void onlyMetadataMayChangeWithoutInvalidatingTheNativePlan() {
        var a = new Schematic(new Seq<>(), StringMap.of("name", "old"), 2, 3);
        var b = new Schematic(new Seq<>(), StringMap.of("name", "new"), 2, 3);
        b.labels.add("tag");
        a.tiles.add(new Schematic.Stile(null, 0, 0, new byte[]{1, 2}, (byte)0));
        b.tiles.add(new Schematic.Stile(null, 0, 0, new byte[]{1, 2}, (byte)0));
        assertTrue(GameSchematics.samePreview(a, b));
        b.tiles.first().rotation++;
        assertFalse(GameSchematics.samePreview(a, b));
        b.tiles.first().rotation--;
        b.tiles.first().config = new byte[]{1, 3};
        assertFalse(GameSchematics.samePreview(a, b));
        b.tiles.first().config = a.tiles.first().config;
        b.width++;
        assertFalse(GameSchematics.samePreview(a, b));
    }

    @Test void settingsAreIndependentAndChildrenFollowBrowser() {
        Settings previous = Core.settings;
        try {
            Core.settings = new Settings();
            var first = new Features();
            assertEquals(.8f, first.badgeAlpha());
            Core.settings.put("schematic-library-count-opacity", 60);
            assertEquals(.6f, new Features().badgeAlpha());
            for (var feature : Features.Feature.values()) assertTrue(first.enabled(feature));
            Core.settings.put(BROWSER.key, false);
            Core.settings.put(CLIPBOARD.key, false);
            var second = new Features();
            assertTrue(first.enabled(BROWSER));
            assertTrue(second.enabled(RETRY));
            assertFalse(second.enabled(CLIPBOARD));
            assertFalse(second.enabled(FILTERS));
            assertFalse(second.enabled(DISPLAYS));
            assertFalse(second.enabled(EDITOR));
            assertTrue(second.enabled(HISTORY));
            Core.settings.put(BROWSER.key, true);
            Core.settings.put(RETRY.key, false);
            Core.settings.put(CLIPBOARD.key, true);
            Core.settings.put(HISTORY.key, false);
            var third = new Features();
            assertFalse(third.enabled(HISTORY));
            assertTrue(third.enabled(CLIPBOARD));
            assertFalse(third.enabled(RETRY));
            assertTrue(third.enabled(DISPLAYS));
        } finally {
            Core.settings = previous;
        }
    }

    @Test void revisionsArePathSpecificAndReusedOnlyForExactFiles(@TempDir Path directory) throws IOException {
        var index = new FileIndex(directory, OrderedWork.SERIAL);
        var a = directory.resolve("a.msch");
        var b = directory.resolve("b.MSCH");
        var c = directory.resolve("界面.txt");
        var file = MschSchematic.write(MschSchematic.create(1, 1, Map.of("name", "test"),
            List.of(MschSchematic.tile("sorter", 0, 0, null, 0, 0))));
        Files.write(a, file);
        Files.write(b, file);
        String text = Base64.getEncoder().encodeToString(file);
        Files.writeString(c, text);
        Files.write(Files.createDirectory(directory.resolve("_archive")).resolve("ignored.msch"), file);
        var original = index.scan();
        assertEquals(3, original.files().size());
        assertNotSame(original.files().get(a), original.files().get(b));
        assertSame(original.files().get(c), index.scan().files().get(c));
        Files.writeString(c, "  " + text);
        Files.delete(b);
        var changed = index.changed(List.of(c, b));
        assertEquals(2, changed.files().size());
        assertSame(original.files().get(a), changed.files().get(a));
        assertNotSame(original.files().get(c), changed.files().get(c));
        assertArrayEquals(changed.files().get(c).rawBytes(), original.files().get(c).rawBytes());
        assertEquals(3, original.files().size());
        Files.write(a, new byte[]{0});
        var broken = index.scan();
        assertFalse(broken.files().get(a).structurallyReadable());
        assertSame(changed.files().get(c), broken.files().get(c));
    }

    @Test void reopeningReusesStableFilesButExplicitRefreshHonorsEqualTimestampRewrites(@TempDir Path dir)
            throws IOException {
        var index = new FileIndex(dir, OrderedWork.SERIAL);
        Path source = Files.write(dir.resolve("changed.msch"), new byte[]{1});
        var stamp = Files.getLastModifiedTime(source);
        var original = index.scan().files().get(source);
        Files.write(source, new byte[]{2});
        Files.setLastModifiedTime(source, stamp);
        assertSame(original, index.scan(true).files().get(source));
        assertArrayEquals(new byte[]{2}, index.scan().files().get(source).sourceBytes());
        Files.write(source, new byte[]{3, 4});
        assertArrayEquals(new byte[]{3, 4}, index.scan(true).files().get(source).sourceBytes());
        Files.delete(source);
        assertTrue(index.scan(true).files().isEmpty());
    }
}
