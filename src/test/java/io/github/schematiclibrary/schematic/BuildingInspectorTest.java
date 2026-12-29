package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class BuildingInspectorTest {
    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    BuildingInspectorTest() throws Exception { }

    @Test
    void picksEntireOddAndEvenFootprintsInEveryOrientationAndTranslation() throws Exception {
        for (String name : List.of("message", "logic-processor", "hyper-processor")) {
            var block = catalog.find(name).orElseThrow();
            var schematic = MschSchematic.create(20, 20, Map.of(), List.of(
                MschSchematic.tile(name, 10, 10, null, 0, 0)));
            for (int turn = 0; turn < 4; turn++) for (boolean mirror : List.of(false, true)) {
                Transform transform = new Transform(turn, mirror, 7, -11);
                var center = transform.applyHalf(20 + block.centerOffsetX2(), 20 + block.centerOffsetY2());
                double x = center.x() * .5, y = center.y() * .5, half = block.size() * .5;
                var picker = new SchematicHitTest(schematic, catalog);
                assertEquals(0, picker.pick(transform, x, y).orElseThrow().sourceIndex());
                assertEquals(0, picker.pick(transform, x + half - .01, y - half + .01).orElseThrow().sourceIndex());
                assertTrue(picker.pick(transform, x + half + .01, y).isEmpty());
            }
        }
    }

    @Test
    void preservesMessageTextAndRecognizesAllVanillaMessageVariants() throws Exception {
        String message = "[orange]煤炭[]\nsecond line \uF82C";
        for (String name : List.of("message", "reinforced-message", "world-message")) {
            var schematic = MschSchematic.create(3, 3, Map.of(), List.of(
                MschSchematic.tile(name, 1, 1, message, 4, 0)));
            var detail = BuildingInspector.inspect(schematic, catalog, 0).orElseThrow();
            assertEquals(BuildingInspector.Kind.MESSAGE, detail.kind());
            assertEquals(message, detail.content());
            assertTrue(detail.error().isEmpty());
        }
    }

    @Test
    void decodesCodeAndSavedLinksIncludingMultiTileAndMissingTargetsWithoutChangingBytes() throws Exception {
        String code = "print \"[orange]hello\\nworld\"\nprintflush message1\n";
        byte[] config = MschSchematic.writeLogicConfig(code, List.of(
            MschSchematic.logicLink("vault1", 7, 0), MschSchematic.logicLink("outside1", -8, 5)));
        byte[] original = config.clone();
        var schematic = MschSchematic.create(12, 12, Map.of(), List.of(
            MschSchematic.tile("logic-processor", 2, 2, config, 14, 0),
            MschSchematic.tile("vault", 8, 2, null, 0, 0)));
        var detail = BuildingInspector.inspect(schematic, catalog, 0).orElseThrow();
        assertEquals(code, detail.content());
        assertEquals(new BuildingInspector.Link("vault1", 7, 0, 9, 2, 1, "vault"), detail.links().getFirst());
        assertEquals(-1, detail.links().get(1).targetIndex());
        assertEquals(-6, detail.links().get(1).targetX());
        assertArrayEquals(original, config);
    }

    @Test
    void emptyProcessorsAndBadConfigurationsRemainReadableWhileOtherBlocksHaveNoContentView() throws Exception {
        var schematic = MschSchematic.create(8, 8, Map.of(), List.of(
            MschSchematic.tile("micro-processor", 1, 1, null, 0, 0),
            MschSchematic.tile("world-processor", 3, 3, new byte[]{1, 2}, 14, 0),
            MschSchematic.tile("router", 6, 6, null, 0, 0)));
        var empty = BuildingInspector.inspect(schematic, catalog, 0).orElseThrow();
        assertEquals("", empty.content());
        assertEquals("", empty.error());
        assertFalse(BuildingInspector.inspect(schematic, catalog, 1).orElseThrow().error().isBlank());
        assertTrue(BuildingInspector.inspect(schematic, catalog, 2).isEmpty());
        assertTrue(BuildingInspector.inspect(schematic, catalog, -1).isEmpty());
    }
}
