package io.github.schematiclibrary.merge;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.*;
import io.github.schematiclibrary.schematic.*;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class MergePlanTest {
    private final BlockCatalog catalog = BlockCatalog.loadDefault();

    @Test void binaryAndBase64CopiesAreSkippedBeforeSemanticComparison() throws Exception {
        var old = input("original", false, false);
        var txt = SchematicInput.readBase64(Base64.getEncoder().encodeToString(old.rawBytes()));
        var differentName = input("different metadata", false, false, "different message");
        var plan = compared(new MergePlan(Path.of("external"), List.of(old), List.of(txt, differentName)), 0);
        assertEquals(List.of(txt), plan.identical());
        assertEquals(List.of(differentName), plan.additions());
        assertEquals(1, plan.pending().size(), "Rule-equivalent but different bytes require review");
    }

    @Test void onlyCrossLibraryPairsAreShownAndIncomingInternalCopiesRemainSeparateFiles() throws Exception {
        var a = input("a", false, false); var b = input("b", false, false);
        var c = input("c", false, true); var d = input("d", false, true);
        var plan = compared(new MergePlan(Path.of("external"), List.of(a, b), List.of(c, d)), 0);
        assertTrue(plan.pending().isEmpty());
        assertEquals(2, plan.additions().size());
        plan = compared(plan, 1);
        assertEquals(4, plan.pending().size());
        assertTrue(plan.pending().stream().allMatch(p -> List.of(a, b).contains(p.original())
            && List.of(c, d).contains(p.incoming()) && p.extraBuildings() == 1));
    }

    @Test void perFileChoicesCanReplaceSeveralOldFilesAndRetainSeveralIncomingFiles() throws Exception {
        var a = input("a", false, false, "old a"); var b = input("b", false, false, "old b");
        var c = input("c", false, false, "new c"); var d = input("d", false, false, "new d");
        var initial = compared(new MergePlan(Path.of("external"), List.of(a, b), List.of(c, d)), 0);
        assertEquals(4, initial.pending().size());
        var selected = initial.choose(c.id(), true).choose(d.id(), true);
        assertEquals(2, selected.replacements().size()); assertEquals(2, selected.additions().size());
        assertEquals(2, selected.keptNewCount()); assertTrue(selected.pending().isEmpty());
        var excluded = selected.choose(c.id(), false);
        assertEquals(List.of(d), excluded.additions()); assertEquals(2, excluded.replacements().size());
        assertEquals(1, excluded.keptOldCount());
        assertEquals(4, initial.pending().size(), "Choice does not modify earlier snapshots");
    }

    @Test void unresolvedConflictsKeepBothAndRotatedPairAlignmentAgrees() throws Exception {
        var old = input("old", false, false); var rotated = input("rotated", true, false);
        var plan = compared(new MergePlan(Path.of("external"), List.of(old), List.of(rotated)), 0);
        assertEquals(List.of(rotated), plan.additions()); assertTrue(plan.replacements().isEmpty());
        var pair = plan.pending().getFirst();
        var oldTiles = old.schematic().orElseThrow().tiles;
        var newTiles = rotated.schematic().orElseThrow().tiles;
        for (int i = 0; i < oldTiles.size(); i++)
            assertEquals(pair.originalTransform().applyHalf(oldTiles.get(i).x * 2, oldTiles.get(i).y * 2),
                pair.incomingTransform().applyHalf(newTiles.get(i).x * 2, newTiles.get(i).y * 2));
    }

    @Test void unreadableInputsAreExplicitlyExcludedFromTheCommitSet() throws Exception {
        var invalid = SchematicInput.readBase64("invalid");
        var plan = new MergePlan(Path.of("external"), List.of(), List.of(invalid, input("good", false, false)));
        assertEquals(List.of(invalid), plan.unreadable());
        assertTrue(plan.excluded().isEmpty());
        assertEquals(1, plan.additions().size());
    }

    private MergePlan compared(MergePlan plan, int extra) {
        return plan.compared(MatchIndex.compareAcross(prepared(plan.original()), prepared(plan.incoming()),
            new SearchOptions(extra), () -> false));
    }
    private List<Prepared> prepared(List<SchematicInput> inputs) {
        return inputs.stream().map(i -> ProjectionBuilder.prepare(i, catalog, Rules.defaults()).prepared())
            .filter(Objects::nonNull).toList();
    }
    private static SchematicInput input(String name, boolean rotated, boolean extra) throws Exception {
        return input(name, rotated, extra, "message");
    }
    private static SchematicInput input(String name, boolean rotated, boolean extra, String messageText) throws Exception {
        var tiles = new ArrayList<MschSchematic.Tile>();
        tiles.add(MschSchematic.tile("router", 0, rotated ? 1 : 0, null, 0, 0));
        tiles.add(MschSchematic.tile("message", rotated ? 0 : 1, 0, messageText, 4, 1));
        // Keep the message optional under the normal review rules, even for this tiny fixture.
        for (int i = 2; i <= 4; i++)
            tiles.add(MschSchematic.tile("battery", rotated ? i : 0, rotated ? 1 : i, null, 0, 0));
        if (extra) tiles.add(MschSchematic.tile("router", 4, 4, null, 0, 2));
        return SchematicInput.read(MschSchematic.write(MschSchematic.create(5, 5, Map.of("name", name), tiles)), null);
    }
}
