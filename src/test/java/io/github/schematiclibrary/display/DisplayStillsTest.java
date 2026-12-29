package io.github.schematiclibrary.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DisplayStillsTest {
    @TempDir Path cache;

    private SchematicInput sample(int red, boolean moving) throws Exception {
        var code = "draw clear " + red + " 0 0\ndrawflush display2\ndraw clear 0 255 0\ndrawflush display1\n"
            + (moving ? "wait 0.1\ndraw clear 0 0 255\ndrawflush display2\nwait 0.1\n" : "") + "end";
        var config = MschSchematic.writeLogicConfig(code, List.of(
            MschSchematic.logicLink("display1", 2, 2), MschSchematic.logicLink("display2", 6, 2)));
        var schematic = MschSchematic.create(9, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, config, 14, 0),
            MschSchematic.tile("logic-display", 6, 2, null, 0, 0)));
        return SchematicInput.read(MschSchematic.write(schematic), cache.resolve("same.msch"));
    }

    @Test void restartReusesEveryScreenAndOnlyTheFirstFrameOfAnimations() throws Exception {
        for (boolean animated : List.of(false, true)) {
            var first = new DisplayStills(cache, "1").evaluate(sample(255, animated));
            var next = new DisplayStills(cache, "1");
            var second = next.evaluate(sample(255, animated));
            assertEquals(1, next.hits.get());
            assertEquals(first.status(), second.status());
            assertEquals(first.diagnostics(), second.diagnostics());
            assertEquals(animated, second.animated());
            assertEquals(1, second.frames().size());
            assertEquals(first.frames().getFirst().tick(), second.frames().getFirst().tick());
            assertEquals(2, second.renderScreens().size());
            first.renderScreens().forEach((id, pixels) -> assertArrayEquals(pixels.data, second.renderScreens().get(id).data));
        }
    }

    @Test void restartReusesDiagnosticsForAnUnsupportedSchematic() throws Exception {
        var layout = MschSchematic.create(5, 5, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0)));
        var input = SchematicInput.read(MschSchematic.write(layout), cache.resolve("empty.msch"));
        var first = new DisplayStills(cache, "1").evaluate(input);
        assertTrue(first.frames().isEmpty());
        var files = new DisplayStills(cache, "1");
        assertEquals(first, files.evaluate(input));
        assertEquals(1, files.hits.get());
    }

    @Test void changedInputVersionAndCorruptTrailerMissWithoutLosingTheArt() throws Exception {
        var source = sample(5, false);
        var old = new DisplayStills(cache, "1");
        old.evaluate(source);
        var files = new DisplayStills(cache, "2");
        files.evaluate(source);
        assertEquals(0, files.hits.get());
        Path file;
        try (var list = Files.list(cache)) { file = list.findFirst().orElseThrow(); }
        var bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 1;
        Files.write(file, bytes);
        assertEquals(0x050000ff, files.evaluate(source).renderScreens().get(2).rgba(0, 0));
        assertEquals(0, files.hits.get());
        files.evaluate(source);
        assertEquals(1, files.hits.get(), "a corrupt entry is replaced");
        assertEquals(0xff0000ff, files.evaluate(sample(255, false)).renderScreens().get(2).rgba(0, 0));
        assertEquals(1, files.hits.get(), "the same path with different bytes must miss");
        var noDirectory = new DisplayStills(file, "2");
        assertEquals(DisplayPreview.Status.STATIC, noDirectory.evaluate(source).status());
    }

    @Test void bothFileAndByteBoundsApplyAcrossRestarts() throws Exception {
        var a = sample(1, false);
        var b = sample(2, false);
        var c = sample(3, false);
        var files = new DisplayStills(cache, "1", 2, 1 << 20);
        files.evaluate(a);
        files.evaluate(b);
        files.evaluate(a);
        files.evaluate(c);
        files.evaluate(a);
        files.evaluate(b);
        assertEquals(2, files.hits.get(), "evict the idle frame");
        try (var list = Files.list(cache)) { assertEquals(2, list.count()); }
        new DisplayStills(cache, "1", 10, 1).evaluate(sample(4, false));
        try (var list = Files.list(cache)) { assertEquals(0, list.count()); }
    }
}
