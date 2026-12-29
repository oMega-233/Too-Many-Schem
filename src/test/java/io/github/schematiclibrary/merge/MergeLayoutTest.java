package io.github.schematiclibrary.merge;

import io.github.mindustrysim.MschSchematic.Tile;
import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static io.github.mindustrysim.MschSchematic.*;
import static org.junit.jupiter.api.Assertions.*;

class MergeLayoutTest {
    private static SchematicInput doc(int w, int h, Tile... tiles) throws IOException {
        return SchematicInput.read(write(create(w, h, Map.of(), List.of(tiles))), null);
    }

    private static Tile block(String name, int x, int y) {
        return tile(name, x, y, null, 0, 0);
    }

    private static boolean skipped(SchematicInput left, SchematicInput right) {
        var plan = new MergePlan(Path.of("incoming"), List.of(left), List.of(right));
        return !plan.identical().isEmpty();
    }

    @Test void wholeTurnSwapsDimensionsAndReordersTilesButKeepsLocalFacingAndBounds() throws Exception {
        var original = doc(6, 3, block("silicon-smelter", 0, 0), block("conveyor", 4, 0));
        var furnace = block("silicon-smelter", 1, 0);
        var belt = tile("conveyor", 2, 4, null, 0, 1);
        assertTrue(skipped(original, doc(3, 6, belt, furnace)));
        assertFalse(skipped(original, doc(3, 6, block("conveyor", 2, 4), furnace)));
        assertFalse(skipped(original, doc(3, 7, belt, furnace)));
    }

    @Test void mirroredBridgesCompareActualValidDestinations() throws Exception {
        var left = block("bridge-conveyor", 0, 0);
        var right = block("bridge-conveyor", 5, 0);
        var marker = block("router", 0, 1);
        var source = tile("bridge-conveyor", 2, 0, point(-2, 0), 7, 0);
        var original = doc(6, 2, left, source, right, marker);
        assertTrue(skipped(original, doc(6, 2, left, tile("bridge-conveyor", 3, 0, point(2, 0), 7, 0),
            right, block("router", 5, 1))));
        assertFalse(skipped(original, doc(6, 2, left, tile("bridge-conveyor", 2, 0, point(3, 0), 7, 0), right, marker)));
        assertTrue(skipped(doc(6, 2, left, right), doc(6, 2, tile("bridge-conveyor", 0, 0, point(5, 0), 7, 0), right)));
    }

    private static String reviewKey(SchematicInput input) {
        var rules = new Rules(false, false, false, false, false, false, Rules.InformationMode.KEEP, false, true, false);
        var layout = ProjectionBuilder.prepare(input, BlockCatalog.loadDefault(), rules);
        return MatchIndex.canonical(layout.prepared()).key();
    }

    private static void checkLinks(String name, Object first, Object second, int type) throws IOException {
        var target = block(name, 3, 3);
        var other = block(name, 15, 3);
        var marker = block("router", 0, 0);
        var original = doc(21, 7, tile(name, 9, 3, first, type, 0), target, other, marker);
        for (var source : List.of(block(name, 9, 3), tile(name, 9, 3, second, type, 0))) {
            var changed = doc(21, 7, source, target, other, marker);
            assertEquals(reviewKey(original), reviewKey(changed), name);
            assertTrue(skipped(original, changed), name);
        }
        var missing = doc(21, 7, block(name, 9, 3), target, marker);
        assertNotEquals(reviewKey(original), reviewKey(missing), name);
        assertFalse(skipped(original, missing), name);
    }

    @Test void powerLinksNeverAffectReviewOrSkippingEvenWhenPowerBlocksAreKept() throws Exception {
        for (String name : List.of("power-node", "power-node-large", "power-source", "surge-tower", "beam-link")) {
            checkLinks(name, new Point[]{point(-6, 0)}, new Point[]{point(6, 0), point(-21, 0)}, 8);
        }
    }

    @Test void driverLinksNeverAffectReviewOrSkipping() throws Exception {
        for (String name : List.of("mass-driver", "payload-mass-driver", "large-payload-mass-driver")) {
            checkLinks(name, point(-6, 0), point(6, 0), 7);
        }
    }

    private static SchematicInput logic(String text, LogicLink... links) throws IOException {
        return doc(10, 5, tile("micro-processor", 0, 0, writeLogicConfig(text, List.of(links)), 14, 0),
            block("silicon-smelter", 2, 1), block("switch", 6, 1));
    }

    @Test void processorRetainsProgramLinkNamesOrderAndTargets() throws Exception {
        var a = logicLink("smelter1", 2, 1);
        var b = logicLink("switch1", 6, 1);
        var original = logic("end", a, b);
        assertTrue(skipped(original, logic("end", logicLink("smelter1", 3, 2), logicLink("gone", 9, 0), b)));
        assertFalse(skipped(original, logic("stop", a, b)));
        assertFalse(skipped(original, logic("end", b, a)));
        assertFalse(skipped(original, logic("end", logicLink("smelter2", 2, 1), b)));
        assertFalse(skipped(logic("end", a), logic("end", logicLink("smelter1", 6, 1))));
    }

    @Test void candidateFilterRechecksPreviouslyUnmatchedLayoutsAcrossFolderChanges() throws Exception {
        var cache = new MergePlan.Identities();
        var first = doc(4, 3, block("router", 0, 0));
        var unrelated = doc(4, 3, block("battery", 0, 0));
        var turned = doc(3, 4, block("router", 2, 0));
        for (var other : List.of(unrelated, turned, unrelated, turned)) {
            var plan = cache.plan(Path.of("incoming"), List.of(first), List.of(other),
                OrderedWork.SERIAL, () -> false, n -> {});
            assertEquals(other == turned, !plan.identical().isEmpty());
        }
    }

    @Test void unknownTargetsCannotBeDroppedAsBrokenLinks() throws Exception {
        var custom = block("mod-machine", 2, 0);
        var linked = tile("power-node", 0, 0, new Point[]{point(2, 0)}, 8, 0);
        var original = doc(3, 1, linked, custom);
        assertFalse(skipped(original, doc(3, 1, block("power-node", 0, 0), custom)));
        assertTrue(skipped(original, doc(3, 1, linked, custom)));
    }

    @Test void processorTargetsTransformWithEvenSizedBuildings() throws Exception {
        var a = doc(7, 4, block("silicon-smelter", 0, 0),
            tile("power-node", 4, 1, new Point[]{point(-4, -1)}, 8, 0),
            tile("logic-processor", 5, 2, writeLogicConfig("end", List.of(logicLink("smelter1", -4, -1))), 14, 0));
        var b = doc(4, 7, block("silicon-smelter", 2, 0),
            tile("power-node", 2, 4, new Point[]{point(0, -3)}, 8, 0),
            tile("logic-processor", 0, 5, writeLogicConfig("end", List.of(logicLink("smelter1", 3, -5))), 14, 0));
        assertTrue(skipped(a, b));
    }
}
