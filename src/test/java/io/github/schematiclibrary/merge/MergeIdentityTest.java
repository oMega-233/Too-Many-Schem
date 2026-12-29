package io.github.schematiclibrary.merge;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.Prepared;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.SearchOptions;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class MergeIdentityTest {
    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    @TempDir Path tempDir;

    @Test void presentationTagsAreIgnoredEvenWhenComparisonRulesKeepMetadata() throws Exception {
        var original = input(4, 3, tags(
            "name", "Old name", "description", "Old description", "labels", "old,label",
            "author", "Old author"), List.of(conveyor(1, 1, 0)));
        var renamed = input(4, 3, tags(
            "name", "New name", "description", "New description", "labels", "new,label",
            "author", "New author"), List.of(conveyor(1, 1, 0)));

        Rules metadataSensitive = rules(false, false);
        Prepared oldView = ProjectionBuilder.prepare(original, catalog, metadataSensitive).prepared();
        Prepared newView = ProjectionBuilder.prepare(renamed, catalog, metadataSensitive).prepared();
        assertNotNull(oldView);
        assertNotNull(newView);
        assertNotEquals(oldView.metadataKey(), newView.metadataKey());

        MergePlan plan = plan(original, renamed);
        assertEquals(List.of(renamed), plan.identical());
        assertTrue(plan.additions().isEmpty());
    }

    @Test void vanillaReferencesMatchWithOrWithoutPortableMappings() throws Exception {
        var body = List.of(MschSchematic.tile("sorter", 1, 1, MschSchematic.contentRef(0, 1), 5, 0));
        var bare = input(4, 3, Map.of("name", "10布 质驱"), body);
        var mapped = input(4, 3, Map.of("contentMap", "{0:{sand:4,lead:1}}"), body);
        var quoted = input(4, 3, Map.of("contentMap", "{\"0\":{\"lead\":1}}"), body);
        assertEquals(List.of(mapped), plan(bare, mapped).identical());
        assertEquals(List.of(bare), plan(quoted, bare).identical());
        assertEquals(List.of(quoted), plan(mapped, quoted).identical());
        for (String map : List.of("{0:{copper:1}}", "{0:{copper:0}}", "{0:{lead:1,copper:1}}",
            "{0:{lead:1,lead:2}}", "{10:{lead:1}}", "{0:{lead:1}", "null")) {
            var other = input(4, 3, Map.of("contentMap", map), body);
            assertAddition(bare, other);
            assertAddition(mapped, other);
        }
    }

    @Test void reviewAndAutomaticSkipResolveTheSameCompleteMapping() throws Exception {
        var body = List.of(MschSchematic.tile("sorter", 1, 1, MschSchematic.contentRef(0, 1), 5, 0));
        var bare = input(4, 3, Map.of(), body);
        var vanilla = ProjectionBuilder.prepare(bare, catalog, Rules.defaults()).prepared();
        var escaped = input(4, 3, Map.of("contentMap", "{\"\\u0030\":{\"l\\u0065ad\":1,\"模组物品\":2}}"), body);
        var view = ProjectionBuilder.prepare(escaped, catalog, Rules.defaults()).prepared();
        assertNotNull(view);
        assertEquals(1, MatchIndex.compareAll(List.of(vanilla, view), SearchOptions.defaults()).exactGroups().size());
        assertEquals(List.of(escaped), plan(bare, escaped).identical());

        for (String map : List.of("{0:{lead:1,\"模组物品\":1}}", "{\"0\":{\"lead\":1,\"copp\\u0065r\":1}}",
            "{0:{lead:1,\"le\\u0061d\":2}}", "{0:{lead:1},\"\\u0030\":{sand:4}}",
            "{0:{lead:1,broken}}", "{0:{lead:1}} garbage", "{0:{lead:1}")) {
            var other = input(4, 3, Map.of("contentMap", map), body);
            assertEquals(ProjectionBuilder.Status.UNSUPPORTED,
                ProjectionBuilder.prepare(other, catalog, Rules.defaults()).status(), map);
            assertAddition(bare, other);
        }
    }

    @Test void nestedAndIntegerConfigsMustAlsoResolveBeforeSkipping() throws Exception {
        var unknown = List.of(MschSchematic.tile("mod-block", 0, 0, 1, 1, 0));
        assertAddition(input(1, 1, Map.of(), unknown), input(1, 1, Map.of("contentMap", "{0:{lead:1}}"), unknown));
        var nested = new Object[]{MschSchematic.typedValue(5, MschSchematic.contentRef(4, 0))};
        for (var tile : List.of(MschSchematic.tile("sorter", 0, 0, 0, 1, 0),
                MschSchematic.tile("router", 0, 0, nested, 22, 0))) {
            var bare = input(1, 1, Map.of(), List.of(tile));
            var mapped = input(1, 1, Map.of("contentMap", "{0:{copper:0},4:{water:0}}"), List.of(tile));
            assertEquals(List.of(mapped), plan(bare, mapped).identical());
            assertAddition(bare, input(1, 1, Map.of("contentMap", "{0:{lead:0},4:{oil:0}}"), List.of(tile)));
        }
        var modded = List.of(MschSchematic.tile("sorter", 0, 0, MschSchematic.contentRef(0, 127), 5, 0));
        assertAddition(input(1, 1, Map.of(), modded), input(1, 1, Map.of("contentMap", "{0:{foo:127}}"), modded));
    }

    @Test void dimensionsPositionsConfigsAndRelativeFacingMatterButTileOrderDoesNot() throws Exception {
        var base = input(4, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("conveyor", 1, 1, Integer.valueOf(0), 1, 0),
            MschSchematic.tile("router", 2, 1, null, 0, 0)));

        assertAddition(base, input(5, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("conveyor", 1, 1, Integer.valueOf(0), 1, 0),
            MschSchematic.tile("router", 2, 1, null, 0, 0))));
        assertAddition(base, input(4, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("conveyor", 0, 1, Integer.valueOf(0), 1, 0),
            MschSchematic.tile("router", 2, 1, null, 0, 0))));
        assertAddition(base, input(4, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("conveyor", 1, 1, Integer.valueOf(1), 1, 0),
            MschSchematic.tile("router", 2, 1, null, 0, 0))));
        assertAddition(base, input(4, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("conveyor", 1, 1, Integer.valueOf(0), 1, 1),
            MschSchematic.tile("router", 2, 1, null, 0, 0))));
        // A transformed copy may enumerate the blocks in a different order.
        var reordered = input(4, 3, Map.of("name", "base"), List.of(
            MschSchematic.tile("router", 2, 1, null, 0, 0),
            MschSchematic.tile("conveyor", 1, 1, Integer.valueOf(0), 1, 0)));
        assertEquals(List.of(reordered), plan(base, reordered).identical());
    }

    @Test void fixedBlocksIgnoreFacingWithoutChangingSourceOrLosingConfigs() throws Exception {
        var display = MschSchematic.tile("large-logic-display", 2, 2, null, 0, 0);
        var turned = MschSchematic.tile("large-logic-display", 2, 2, null, 0, 2);
        var data = new byte[12000];
        var program = MschSchematic.tile("micro-processor", 6, 0, data, 14, 1);
        var original = input(7, 6, Map.of(), List.of(display, program));
        var rotated = input(7, 6, Map.of("labels", "[整活]"), List.of(turned,
            MschSchematic.tile("micro-processor", 6, 0, data, 14, 3)));
        var before = rotated.rawBytes();
        assertEquals(List.of(rotated), plan(original, rotated).identical());
        assertArrayEquals(before, rotated.rawBytes());
        assertEquals(2, rotated.schematic().orElseThrow().tiles.getFirst().rotation);
        data[data.length - 1] = 1;
        assertAddition(original, input(7, 6, Map.of(), List.of(turned, program)));
    }

    @Test void unknownBlockFacingIsNotAssumedMeaningless() throws Exception {
        assertAddition(input(1, 1, Map.of(), List.of(MschSchematic.tile("mod-block", 0, 0, null, 0, 0))),
            input(1, 1, Map.of(), List.of(MschSchematic.tile("mod-block", 0, 0, null, 0, 2))));
    }

    @Test void configuredOrientationIgnoreDoesNotMakeRotatedRawInputsIdentical() throws Exception {
        var original = input(4, 3, Map.of("name", "same"), List.of(conveyor(1, 1, 0)));
        var rotated = input(4, 3, Map.of("name", "same"), List.of(conveyor(1, 1, 1)));
        Rules orientationIgnored = rules(true, true);
        Prepared oldView = ProjectionBuilder.prepare(original, catalog, orientationIgnored).prepared();
        Prepared newView = ProjectionBuilder.prepare(rotated, catalog, orientationIgnored).prepared();
        var comparison = MatchIndex.compareAcross(List.of(oldView), List.of(newView), new SearchOptions(0), () -> false);
        assertFalse(comparison.exactGroups().isEmpty(), "the configured rule treats these orientations as equivalent");

        assertAddition(original, rotated);
    }

    @Test void versionByteRemainsPartOfIdentity() throws Exception {
        var versionOne = input(2, 2, Map.of(), List.of(
            MschSchematic.tile("router", 0, 0, Integer.valueOf(0), 1, 0)));
        byte[] legacyBytes = versionOne.rawBytes();
        legacyBytes[4] = 0;
        var versionZero = SchematicInput.read(legacyBytes, null);
        assertTrue(versionZero.structurallyReadable());
        assertEquals(0, versionZero.formatVersion());
        assertAddition(versionOne, versionZero);
    }

    @Test void tagReplacementKeepsTheExactPayloadAndUnrelatedMetadata() throws Exception {
        var tags = tags("name", "示例（甲）", "author", "A", "extra", "keep", "contentMap", "{0:{lead:3}}");
        var original = input(4, 3, tags, List.of(
            MschSchematic.tile("unknown", 0, 1, new byte[]{1, 2, 3}, 14, 0), conveyor(1, 2, 3)));
        for (int version : List.of(1, 0)) {
            byte[] raw = version == 1 ? original.rawBytes()
                : input(1, 1, tags, List.of(MschSchematic.tile("router", 0, 0, 1, 1, 0))).rawBytes();
            raw[4] = (byte)version;
            var before = SchematicInput.read(raw, null);
            var after = SchematicInput.read(SchematicPayload.withLabels(before, "[甲,乙]"), null);
            var expected = new LinkedHashMap<>(tags);
            expected.put("labels", "[甲,乙]");
            assertEquals(expected, after.schematic().orElseThrow().tags);
            assertEquals(MergeIdentity.digest(before), MergeIdentity.digest(after));
            assertEquals(version, after.formatVersion());
        }
    }

    @Test void txtAndMschInputsCrossMatchWithoutChangingSourceOrDecodedBytes() throws Exception {
        byte[] raw = MschSchematic.write(MschSchematic.create(4, 3,
            Map.of("name", "original", "description", "kept in source"), List.of(conveyor(1, 1, 0))));
        Path mschPath = tempDir.resolve("original.msch");
        Path txtPath = tempDir.resolve("copy.txt");
        byte[] txtSource = ("\n" + Base64.getEncoder().encodeToString(raw) + "\n")
            .getBytes(StandardCharsets.UTF_8);
        Files.write(mschPath, raw);
        Files.write(txtPath, txtSource);
        var msch = SchematicInput.read(mschPath);
        var txt = SchematicInput.read(txtPath);
        byte[] mschBefore = Files.readAllBytes(mschPath);
        byte[] txtBefore = Files.readAllBytes(txtPath);

        assertArrayEquals(raw, msch.rawBytes());
        assertArrayEquals(raw, txt.rawBytes());
        assertArrayEquals(mschBefore, msch.sourceBytes());
        assertArrayEquals(txtSource, txt.sourceBytes());
        assertEquals(List.of(txt), plan(msch, txt).identical());

        assertArrayEquals(mschBefore, Files.readAllBytes(mschPath));
        assertArrayEquals(txtBefore, Files.readAllBytes(txtPath));
        assertArrayEquals(raw, msch.rawBytes());
        assertArrayEquals(raw, txt.rawBytes());
    }

    @Test void largePresentationMetadataIsSkippedWithoutLimitingTheDecodedSchematicSize() throws Exception {
        Map<String, String> largeTags = new LinkedHashMap<>();
        String value = "x".repeat(20_000);
        for (int i = 0; i < 255; i++) largeTags.put("meta" + i, value);
        var original = input(1, 1, largeTags, List.of(conveyor(0, 0, 0)));
        var copy = SchematicInput.readBase64(Base64.getEncoder().encodeToString(original.rawBytes()));
        assertTrue(original.structurallyReadable()); assertTrue(copy.structurallyReadable());
        assertTrue(MergeIdentity.digest(original).orElseThrow().startsWith("layout:"));
        assertEquals(List.of(copy), plan(original, copy).identical());
        largeTags.put("meta0", "y".repeat(20_000));
        var changed = input(1, 1, largeTags, List.of(conveyor(0, 0, 0)));
        assertEquals(List.of(changed), plan(original, changed).identical());
    }

    private static Rules rules(boolean ignoreOrientation, boolean ignoreMetadata) {
        return new Rules(false, false, false, false, false, false,
            Rules.InformationMode.KEEP, ignoreOrientation, ignoreMetadata, false);
    }

    private static void assertAddition(SchematicInput original, SchematicInput incoming) {
        MergePlan plan = plan(original, incoming);
        assertTrue(plan.identical().isEmpty());
        assertEquals(List.of(incoming), plan.additions());
    }

    private static MergePlan plan(SchematicInput original, SchematicInput incoming) {
        return new MergePlan(Path.of("external"), List.of(original), List.of(incoming));
    }

    private static SchematicInput input(int width, int height, Map<String, String> tags,
                                        List<MschSchematic.Tile> tiles) throws IOException {
        return SchematicInput.read(MschSchematic.write(MschSchematic.create(width, height, tags, tiles)), null);
    }

    private static MschSchematic.Tile conveyor(int x, int y, int rotation) {
        return MschSchematic.tile("conveyor", x, y, null, 0, rotation);
    }

    private static Map<String, String> tags(String... pairs) {
        Map<String, String> tags = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) tags.put(pairs[i], pairs[i + 1]);
        return tags;
    }
}
