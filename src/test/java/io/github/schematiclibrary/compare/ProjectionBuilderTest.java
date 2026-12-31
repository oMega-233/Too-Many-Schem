package io.github.schematiclibrary.compare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;

final class ProjectionBuilderTest {
    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    @Test
    void longProgramsAreSharedAcrossOrientationsAndRemainDistinctInExactAndNearMatching() throws Exception {
        String text = "print \"数据\"\n".repeat(650);
        var original = MschSchematic.writeLogicConfig(text + "end", List.of());
        var changed = MschSchematic.writeLogicConfig(text + "stop", List.of());
        var keep = new Rules(true, false, false, false, false, false, Rules.InformationMode.KEEP, false, true, false);
        var a = prepared("a", schematic(4, 4, tile("micro-processor", 0, 0, original, 14, 0)), keep);
        var b = prepared("b", schematic(4, 4, tile("micro-processor", 0, 0, changed, 14, 0)), keep);
        var c = prepared("c", schematic(4, 4, tile("micro-processor", 1, 0, original, 14, 0),
            tile("copper-wall", 2, 0, null, 0, 0)), keep);
        String program = a.variants().getFirst().buildings().getFirst().program();
        assertTrue(program != null && a.variants().stream().allMatch(v -> v.buildings().getFirst().program() == program));
        var result = MatchIndex.compareAll(List.of(a, b, c), new SearchOptions(1));
        assertTrue(result.exactGroups().isEmpty());
        assertEquals(1, result.near().size());
        assertEquals("a", result.near().getFirst().smaller().representative().input().id());
    }

    @Test
    void processorKeysStayBoundedForIncompressibleCode() throws Exception {
        var random = new java.util.Random(90210);
        var code = new StringBuilder();
        for (int i = 0; i < 6500; i++) code.append((char)random.nextInt(32, 127));
        var saved = MschSchematic.writeLogicConfig(code.toString(), List.of());
        var processor = tile("micro-processor", 0, 0, saved, 14, 0);
        var large = prepared("large", schematic(2, 2, processor), Rules.defaults());
        var same = prepared("same", schematic(2, 2, processor), Rules.defaults());
        assertTrue(MatchIndex.canonical(large).key().length() < 256);
        assertEquals(1, MatchIndex.compareAll(List.of(large, same), new SearchOptions(0)).exactGroups().size());
    }

    @Test
    void evenSizeAndDirectionRotateTogetherForExactMatching() throws Exception {
        MschSchematic source = schematic(8, 8,
            tile("silicon-smelter", 1, 1, null, 0, 0),
            tile("conveyor", 4, 1, null, 0, 0));
        MschSchematic quarterTurned = schematic(8, 8,
            tile("silicon-smelter", 3, 1, null, 0, 0),
            tile("conveyor", 4, 4, null, 0, 1));
        var strict = new Rules(false, false, false, false, false, false,
            Rules.InformationMode.KEEP, false, true, false);
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("source", source, strict),
            prepared("rotated", quarterTurned, strict)), SearchOptions.defaults())
            .exactGroups().size());
    }

    @Test
    void bridgeValidityChangesOnlyWhenTheRealTargetIsAbsent() throws Exception {
        MschSchematic connected = schematic(9, 4,
            tile("silicon-smelter", 0, 0, null, 0, 0),
            tile("bridge-conveyor", 3, 1, MschSchematic.point(2, 0), 7, 0),
            tile("bridge-conveyor", 5, 1, null, 0, 0));
        MschSchematic missingTarget = schematic(9, 4,
            tile("silicon-smelter", 0, 0, null, 0, 0),
            tile("bridge-conveyor", 3, 1, MschSchematic.point(2, 0), 7, 0));
        SearchOptions oneAdded = new SearchOptions(1);
        assertTrue(MatchIndex.compareAll(List.of(prepared("connected", connected, Rules.defaults()),
            prepared("missing", missingTarget, Rules.defaults())), oneAdded).near().isEmpty());
        Rules ignoreBridge = new Rules(true, false, false, false, false, false,
            Rules.InformationMode.IGNORE_CONTENT, false, true, true);
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("connected", connected, ignoreBridge),
            prepared("missing", missingTarget, ignoreBridge)), oneAdded).near().size());
    }

    @Test
    void anIsolatedBridgeCanAlignToTheFormerEndpoint() throws Exception {
        MschSchematic connected = schematic(6, 3,
            tile("bridge-conveyor", 1, 1, MschSchematic.point(2, 0), 7, 0),
            tile("bridge-conveyor", 3, 1, null, 0, 0));
        MschSchematic isolated = schematic(6, 3,
            tile("bridge-conveyor", 1, 1, MschSchematic.point(2, 0), 7, 0));
        MatchIndex.Result result = MatchIndex.compareAll(
            List.of(prepared("connected", connected, Rules.defaults()),
                prepared("isolated", isolated, Rules.defaults())),
            new SearchOptions(1));
        assertEquals(1, result.near().size());
        assertEquals(List.of(0), result.near().get(0).addedSourceIndices());
    }

    @Test
    void informationThresholdUsesTheOriginalBuildingCountBeforeAnyFilters() throws Exception {
        var code = MschSchematic.writeLogicConfig("end", List.of(MschSchematic.logicLink("message1", 1, 0)));
        for (var mode : List.of(Rules.InformationMode.IGNORE_ALL, Rules.InformationMode.IGNORE_CONTENT)) {
            var rules = new Rules(true, true, true, true, true, true, mode, true, true, true);
            for (var counts : List.of(new int[]{2, 3}, new int[]{5, 4}, new int[]{4, 4}, new int[]{2, 4})) {
                int info = counts[0], other = counts[1];
                var tiles = new java.util.ArrayList<MschSchematic.Tile>();
                tiles.add(tile("micro-processor", 0, 0, code, 14, 0));
                tiles.add(tile("message", 1, 0, "test", 4, 0));
                for (int i = 2; i < info; i++) tiles.add(tile("switch", i, 0, true, 10, 0));
                tiles.add(tile("copper-wall", 0, 1, null, 0, 0));
                for (int i = 1; i < other; i++) tiles.add(tile("battery", i, 1, null, 0, 0));
                var layout = MschSchematic.create(8, 2, Map.of(), tiles);
                var blocks = prepared("case", layout, rules).variants().getFirst().buildings();
                boolean protect = other == 3 || info == 5;
                boolean present = protect || mode == Rules.InformationMode.IGNORE_CONTENT;
                assertEquals(present, blocks.getFirst().block().equals("micro-processor"));
                if (present) {
                    assertEquals(protect, blocks.getFirst().program() != null);
                    assertEquals(protect, blocks.getFirst().configKey().contains("message1"));
                    assertEquals(protect, blocks.get(1).configKey().contains("test"));
                }
            }
        }
    }

    @Test
    void differentSingleProcessorProgramsNeverMatchEvenInSkipMode() throws Exception {
        for (var mode : Rules.InformationMode.values()) {
            var rules = new Rules(true, true, true, true, true, true, mode, true, true, true);
            var a = prepared("a", schematic(1, 1, tile("micro-processor", 0, 0,
                MschSchematic.writeLogicConfig("end", List.of()), 14, 0)), rules);
            var b = prepared("b", schematic(1, 1, tile("micro-processor", 0, 0,
                MschSchematic.writeLogicConfig("stop", List.of()), 14, 0)), rules);
            var found = MatchIndex.compareAcross(List.of(a), List.of(b), new SearchOptions(5), () -> false);
            assertTrue(found.exactGroups().isEmpty());
            assertTrue(found.near().isEmpty());
        }
    }

    @Test
    void defaultInformationModeIgnoresSavedMessageTextInLargerLayouts() throws Exception {
        MschSchematic first = schematic(6, 3,
            tile("message", 1, 1, "hello", 4, 0),
            tile("silicon-smelter", 2, 1, null, 0, 0),
            tile("battery", 0, 0, null, 0, 0), tile("battery", 1, 0, null, 0, 0),
            tile("battery", 2, 0, null, 0, 0));
        MschSchematic second = schematic(6, 3,
            tile("message", 1, 1, "different", 4, 0),
            tile("silicon-smelter", 2, 1, null, 0, 0),
            tile("battery", 0, 0, null, 0, 0), tile("battery", 1, 0, null, 0, 0),
            tile("battery", 2, 0, null, 0, 0));
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("first", first, Rules.defaults()),
            prepared("second", second, Rules.defaults())), SearchOptions.defaults()).exactGroups().size());
        Rules keepInfo = new Rules(true, false, false, false, false, false,
            Rules.InformationMode.KEEP, false, true, false);
        assertTrue(MatchIndex.compareAll(List.of(prepared("first", first, keepInfo),
            prepared("second", second, keepInfo)), SearchOptions.defaults()).exactGroups().isEmpty());
    }

    @Test
    void powerLinksAreIgnoredEvenWhenPowerBlocksAreKept() throws Exception {
        MschSchematic first = schematic(8, 5,
            tile("power-node", 1, 1, new MschSchematic.Point[]{MschSchematic.point(3, 0)}, 8, 0),
            tile("power-node", 4, 1, null, 0, 0),
            tile("silicon-smelter", 2, 3, null, 0, 0));
        MschSchematic second = schematic(8, 5,
            tile("power-node", 1, 1, new MschSchematic.Point[0], 8, 0),
            tile("power-node", 4, 1, null, 0, 0),
            tile("silicon-smelter", 2, 3, null, 0, 0));
        Rules keepPower = new Rules(false, false, false, false, false, false,
            Rules.InformationMode.IGNORE_CONTENT, false, true, false);
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("first", first, keepPower),
            prepared("second", second, keepPower)), SearchOptions.defaults()).exactGroups().size());
    }

    @Test
    void pumpsStayVisibleWhenFluidTransportIsIgnored() throws Exception {
        MschSchematic base = schematic(9, 5,
            tile("silicon-smelter", 1, 1, null, 0, 0));
        MschSchematic withPump = schematic(9, 5,
            tile("silicon-smelter", 1, 1, null, 0, 0),
            tile("water-extractor", 5, 1, null, 0, 0));
        Rules ignoreFluids = new Rules(true, false, false, true, false, false,
            Rules.InformationMode.IGNORE_CONTENT, false, true, false);
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("base", base, ignoreFluids),
            prepared("pump", withPump, ignoreFluids)),
            new SearchOptions(1)).near().size());
        Rules ignorePumpsToo = new Rules(true, false, false, true, true, false,
            Rules.InformationMode.IGNORE_CONTENT, false, true, false);
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("base", base, ignorePumpsToo),
            prepared("pump", withPump, ignorePumpsToo)), SearchOptions.defaults()).exactGroups().size());
    }

    @Test
    void factorylessSchematicKeepsLogisticsWithEitherCheckboxValue() throws Exception {
        MschSchematic onlyLogistics = schematic(5, 5,
            tile("conveyor", 1, 1, null, 0, 0));

        assertEquals(1, prepared("kept", onlyLogistics, rules(false, false)).size());
        assertEquals(1, prepared("also-kept", onlyLogistics, rules(true, false)).size());
    }

    @Test
    void materialFactoryMakesIgnoreLogisticsApplyNormally() throws Exception {
        assertEquals(BlockCatalog.Category.FACTORY, catalog.require("silicon-smelter").category());
        MschSchematic withFactory = schematic(8, 6,
            tile("conveyor", 1, 1, null, 0, 0),
            tile("silicon-smelter", 5, 3, null, 0, 0));

        assertEquals(2, prepared("keep-logistics", withFactory, rules(false, false)).size());
        Prepared ignored = prepared("ignore-logistics", withFactory, rules(true, false));
        assertEquals(1, ignored.size());
        assertEquals("silicon-smelter", ignored.variants().get(0).buildings().get(0).block());
    }

    @Test
    void generatorUnitFactoryAndDrillDoNotCountAsMaterialFactories() throws Exception {
        for (String block : List.of("combustion-generator", "air-factory", "mechanical-drill")) {
            assertTrue(catalog.require(block).category() != BlockCatalog.Category.FACTORY, block);
            MschSchematic schematic = schematic(10, 7,
                tile("conveyor", 1, 1, null, 0, 0),
                tile(block, 6, 4, null, 0, 0));
            Prepared result = prepared("without-material-factory-" + block, schematic, rules(true, false));
            assertTrue(result.variants().get(0).buildings().stream()
                .anyMatch(building -> building.block().equals("conveyor")), block);
        }
    }

    @Test
    void unloaderRuleStillAppliesWhenFactorylessLogisticsAreKept() throws Exception {
        MschSchematic schematic = schematic(7, 4,
            tile("conveyor", 1, 1, null, 0, 0),
            tile("unloader", 5, 1, null, 0, 0));
        Prepared result = prepared("independent-unloader-rule", schematic, rules(true, true));

        assertEquals(1, result.size());
        assertEquals("conveyor", result.variants().get(0).buildings().get(0).block());
    }

    @Test
    void unknownBlocksRemainUnsupported() throws Exception {
        MschSchematic schematic = schematic(5, 4,
            tile("unknown-test-block", 4, 3, null, 0, 0),
            tile("conveyor", 1, 1, null, 0, 0));

        ProjectionBuilder.Result result = ProjectionBuilder.prepare("unknown", schematic, catalog,
            rules(true, false));
        assertEquals(ProjectionBuilder.Status.UNSUPPORTED, result.status());
        assertEquals("UNKNOWN_BLOCK", result.issues().get(0).code());
    }

    @Test
    void unitFactoryIntegerConfigIsAPlanIndex() throws Exception {
        assertEquals(BlockCatalog.ConfigKind.INTEGER, catalog.require("air-factory").configKind());
        Prepared first = prepared("first", schematic(5, 5,
            tile("air-factory", 1, 1, 1, 1, 0)), Rules.defaults());
        Prepared samePlan = prepared("same", schematic(5, 5,
            tile("air-factory", 1, 1, 1, 1, 0)), Rules.defaults());
        Prepared anotherPlan = prepared("other", schematic(5, 5,
            tile("air-factory", 1, 1, 2, 1, 0)), Rules.defaults());
        assertEquals(1, MatchIndex.compareAll(List.of(first, samePlan),
            SearchOptions.defaults()).exactGroups().size());
        assertTrue(MatchIndex.compareAll(List.of(first, anotherPlan),
            SearchOptions.defaults()).exactGroups().isEmpty());
    }

    @Test
    void contentMapTypeSuffixCannotCreateAnExactMatch() throws Exception {
        var tiles = List.of(tile("sorter", 1, 1, MschSchematic.contentRef(0, 1), 5, 0));
        var mapped = MschSchematic.create(3, 3, Map.of("contentMap", "{10:{lead:1},0:{copper:1}}"), tiles);
        var lead = MschSchematic.create(3, 3, Map.of(), tiles);
        assertTrue(MatchIndex.compareAll(List.of(prepared("mapped", mapped, Rules.defaults()),
            prepared("lead", lead, Rules.defaults())), SearchOptions.defaults()).exactGroups().isEmpty());

        for (String map : List.of("{10:{lead:1}}", "{0:{lead:1},\"0\":{copper:1}}",
            "{0:{lead:1,copper:1}}", "{0:{lead:1,lead:2}}")) {
            var ambiguous = MschSchematic.create(3, 3, Map.of("contentMap", map), tiles);
            assertEquals(ProjectionBuilder.Status.UNSUPPORTED,
                ProjectionBuilder.prepare("ambiguous", ambiguous, catalog, Rules.defaults()).status(), map);
        }
    }

    @Test
    void contentIdsWithoutContentMapUsePinnedVanillaNames() throws Exception {
        MschSchematic noMap = schematic(3, 3,
            tile("sorter", 1, 1, MschSchematic.contentRef(0, 6), 5, 0));
        MschSchematic withMap = MschSchematic.create(3, 3,
            Map.of("contentMap", "{\"0\":{\"titanium\":6}}"),
            List.of(tile("sorter", 1, 1, MschSchematic.contentRef(0, 6), 5, 0)));
        assertEquals(1, MatchIndex.compareAll(List.of(
            prepared("no-map", noMap, Rules.defaults()),
            prepared("mapped", withMap, Rules.defaults())),
            SearchOptions.defaults()).exactGroups().size());

        MschSchematic badMap = MschSchematic.create(3, 3,
            Map.of("contentMap", "{\"0\":{\"copper\":0}}"),
            List.of(tile("sorter", 1, 1, MschSchematic.contentRef(0, 6), 5, 0)));
        assertEquals(ProjectionBuilder.Status.UNSUPPORTED,
            ProjectionBuilder.prepare("bad-map", badMap, catalog, Rules.defaults()).status());
    }

    @Test
    void onlyMessagesAndProcessorsRespondToTheTwoIndependentModes() throws Exception {
        var source = schematic(12, 5,
            tile("reinforced-message", 0, 0, "text", 4, 0),
            tile("micro-processor", 1, 0, MschSchematic.writeLogicConfig("end",
                List.of(MschSchematic.logicLink("message1", -1, 0))), 14, 0),
            tile("switch", 2, 0, true, 10, 0), tile("canvas", 3, 0, new byte[]{1, 2, 3}, 14, 0),
            tile("memory-cell", 5, 0, null, 0, 0), tile("logic-display", 7, 1, null, 0, 0),
            tile("battery", 0, 4, null, 0, 0), tile("battery", 1, 4, null, 0, 0),
            tile("battery", 2, 4, null, 0, 0), tile("battery", 3, 4, null, 0, 0),
            tile("battery", 4, 4, null, 0, 0), tile("battery", 5, 4, null, 0, 0));
        for (var messages : Rules.InformationMode.values()) for (var processors : Rules.InformationMode.values()) {
            var rules = new Rules(true, false, false, false, false, false, messages, processors, false, true, false);
            var buildings = prepared("sample", source, rules).variants().getFirst().buildings();
            var byIndex = new java.util.HashMap<Integer, Prepared.Building>();
            for (var building : buildings) byIndex.put(building.sourceIndex(), building);
            assertEquals(messages != Rules.InformationMode.IGNORE_ALL, byIndex.containsKey(0));
            if (byIndex.containsKey(0)) assertEquals(messages == Rules.InformationMode.KEEP,
                byIndex.get(0).configKey().contains("text"));
            assertEquals(processors != Rules.InformationMode.IGNORE_ALL, byIndex.containsKey(1));
            if (byIndex.containsKey(1)) {
                assertEquals(processors == Rules.InformationMode.KEEP, byIndex.get(1).program() != null);
                assertEquals(processors == Rules.InformationMode.KEEP, byIndex.get(1).configKey().contains("message1"));
            }
            assertTrue(byIndex.get(2).configKey().contains("true"));
            assertTrue(byIndex.get(3).configKey().startsWith("bytes:"));
            assertTrue(byIndex.keySet().containsAll(List.of(4, 5)));
        }
    }

    @Test
    void differentCanvasPixelsRemainDistinctByDefault() throws Exception {
        var first = schematic(4, 4, tile("canvas", 0, 0, new byte[]{1, 2, 3}, 14, 0));
        var second = schematic(4, 4, tile("canvas", 0, 0, new byte[]{4, 5, 6}, 14, 0));
        assertTrue(MatchIndex.compareAll(List.of(
            prepared("first", first, Rules.defaults()), prepared("second", second, Rules.defaults())),
            SearchOptions.defaults()).exactGroups().isEmpty());
    }

    @Test
    void processorLinksFollowEachOrientationAndBadProgramsStayUnsupported() throws Exception {
        byte[] east = MschSchematic.writeLogicConfig("end", List.of(MschSchematic.logicLink("message1", 2, 0)));
        byte[] north = MschSchematic.writeLogicConfig("end", List.of(MschSchematic.logicLink("message1", 0, 2)));
        byte[] west = MschSchematic.writeLogicConfig("end", List.of(MschSchematic.logicLink("message1", -2, 0)));
        Rules keep = new Rules(true, false, false, false, false, false,
            Rules.InformationMode.KEEP, false, true, false);
        MschSchematic source = schematic(6, 6,
            tile("micro-processor", 1, 1, east, 14, 0), tile("message", 3, 1, null, 0, 0));
        MschSchematic quarterTurned = schematic(6, 6,
            tile("micro-processor", 1, 1, north, 14, 0), tile("message", 1, 3, null, 0, 0));
        MschSchematic pointsAway = schematic(6, 6,
            tile("micro-processor", 1, 1, west, 14, 0), tile("message", 3, 1, null, 0, 0));
        assertEquals(1, MatchIndex.compareAll(List.of(prepared("source", source, keep),
            prepared("turned", quarterTurned, keep)), SearchOptions.defaults()).exactGroups().size());
        assertTrue(MatchIndex.compareAll(List.of(prepared("source", source, keep),
            prepared("away", pointsAway, keep)), SearchOptions.defaults()).exactGroups().isEmpty());
        ProjectionBuilder.Result bad = ProjectionBuilder.prepare("bad", schematic(2, 2,
            tile("micro-processor", 0, 0, new byte[]{1, 2, 3}, 14, 0)), catalog, keep);
        assertEquals(ProjectionBuilder.Status.UNSUPPORTED, bad.status());
        assertEquals("BAD_LOGIC_CONFIG", bad.issues().get(0).code());
    }

    @Test
    void supportedLegacyZeroConfigMatchesModernAbsentConfig() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[]{'m', 's', 'c', 'h', 0});
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            out.writeShort(1);
            out.writeShort(1);
            out.writeByte(0);
            out.writeByte(1);
            out.writeUTF("conveyor");
            out.writeInt(1);
            out.writeByte(0);
            out.writeInt(0);
            out.writeInt(0);
            out.writeByte(0);
        }
        SchematicInput old = SchematicInput.read(bytes.toByteArray(), null);
        SchematicInput modern = SchematicInput.read(MschSchematic.write(schematic(1, 1,
            tile("conveyor", 0, 0, null, 0, 0))), null);
        ProjectionBuilder.Result oldProjection = ProjectionBuilder.prepare(old, catalog, Rules.defaults());
        ProjectionBuilder.Result modernProjection = ProjectionBuilder.prepare(modern, catalog, Rules.defaults());
        assertEquals(ProjectionBuilder.Status.OK, oldProjection.status());
        assertEquals(1, MatchIndex.compareAll(List.of(oldProjection.prepared(), modernProjection.prepared()),
            SearchOptions.defaults()).exactGroups().size());
    }

    @Test
    void legacyItemIdsUseThePinnedVanillaContentTable() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[]{'m', 's', 'c', 'h', 0});
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            out.writeShort(1);
            out.writeShort(1);
            out.writeByte(0);
            out.writeByte(1);
            out.writeUTF("sorter");
            out.writeInt(1);
            out.writeByte(0);
            out.writeInt(0);
            out.writeInt(6);
            out.writeByte(0);
        }
        SchematicInput old = SchematicInput.read(bytes.toByteArray(), null);
        MschSchematic modern = schematic(1, 1,
            tile("sorter", 0, 0, MschSchematic.contentRef(0, 6), 5, 0));
        ProjectionBuilder.Result oldProjection = ProjectionBuilder.prepare(old, catalog, Rules.defaults());
        assertEquals(ProjectionBuilder.Status.OK, oldProjection.status(), oldProjection.issues().toString());
        assertEquals(1, MatchIndex.compareAll(List.of(oldProjection.prepared(),
            prepared("modern", modern, Rules.defaults())), SearchOptions.defaults())
            .exactGroups().size());
    }

    private Prepared prepared(String id, MschSchematic schematic, Rules rules) {
        ProjectionBuilder.Result result = ProjectionBuilder.prepare(id, schematic, catalog, rules);
        assertEquals(ProjectionBuilder.Status.OK, result.status(), result.issues().toString());
        return result.prepared();
    }

    private static Rules rules(boolean ignoreLogistics, boolean ignoreUnloaders) {
        return new Rules(false, ignoreLogistics, ignoreUnloaders, false, false, false,
            Rules.InformationMode.IGNORE_CONTENT, false, true, false);
    }

    private static MschSchematic.Tile tile(String name, int x, int y, Object config, int type, int rotation) {
        return MschSchematic.tile(name, x, y, config, type, rotation);
    }

    private static MschSchematic schematic(int width, int height, MschSchematic.Tile... tiles) throws Exception {
        return MschSchematic.create(width, height, Map.of(), List.of(tiles));
    }
}
