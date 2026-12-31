package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.util.I18NBundle;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.Point;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.edit.DraftPlacement.Options;
import mindustry.Vars;
import mindustry.core.ContentLoader;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.LightBlock;
import mindustry.world.blocks.power.PowerNode;
import org.junit.jupiter.api.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the installed game's block classes without creating a World, Building or player. */
final class DraftPlacementTest {
    private final I18NBundle previousBundle = Core.bundle;
    private final ContentLoader previousContent = Vars.content;
    private final boolean previousHeadless = Vars.headless;
    private final SchematicDraft draft = new SchematicDraft(null, name -> fail(name));
    private static final Options straight = new Options(false, true, true, false, 0);
    private static final Options route = new Options(true, true, true, false, 0);
    private Conveyor belt;
    private ItemBridge bridge;
    private Block obstacle;

    @BeforeEach void load() {
        Core.bundle = I18NBundle.createEmptyBundle();
        Vars.headless = true;
        Vars.content = new ContentLoader();
        belt = new Conveyor("test-conveyor");
        belt.junctionReplacement = new Junction("test-junction");
        bridge = new ItemBridge("test-item-bridge");
        bridge.range = 2;
        belt.bridgeReplacement = bridge;
        obstacle = new Block("test-obstacle");
    }

    @AfterEach void restore() {
        Vars.content = previousContent;
        Vars.headless = previousHeadless;
        Core.bundle = previousBundle;
    }

    @Test void touchPlanIsDetachedAndUndoIsAtomic() {
        draft.place(List.of(at(obstacle, 0, 0, 0)));
        var base = draft.state();
        var queue = new MobilePlans(draft, new PlacementConfigs());
        assertTrue(queue.add(List.of(at(belt, 2, 0, 0), at(belt, 3, 0, 0))));
        assertFalse(queue.add(List.of(at(belt, 3, 0, 1))));
        assertTrue(queue.remove(3, 0, true));
        assertFalse(queue.move(-2, 0));
        assertTrue(queue.move(1, 0));
        assertFalse(queue.move(128, 0));
        assertSame(base, draft.state());
        queue.clear();
        assertFalse(queue.pending());
        assertSame(base, draft.state());
        queue.erase(Set.of(draft.at(0, 0).id()), p -> p.x() == 0);
        assertTrue(queue.add(List.of(at(belt, 2, 0, 0))));
        assertSame(base, draft.state());
        queue.commit();
        assertNull(draft.at(0, 0));
        assertNotNull(draft.at(2, 0));
        assertFalse(queue.pending());
        draft.undo();
        assertSame(base, draft.state());
    }

    @Test void touchRebuildUsesTheClearedCellsAndPreservesSampledSettings() {
        var configs = new PlacementConfigs();
        var sorter = new Sorter("touch-sorter");
        var item = new mindustry.type.Item("touch-copper");
        var copper = MschSchematic.contentRef(0, item.id);
        draft.place(List.of(at(obstacle, 0, 0, 0), at(sorter, 1, 0, 0).withConfig(5, copper)));
        configs.remember(draft.at(1, 0), draft.state());
        var base = draft.state();
        var queue = new MobilePlans(draft, configs);
        queue.erase(Set.of(draft.at(0, 0).id()), p -> p.x() == 0);
        assertNull(queue.surface().at(0, 0));
        assertSame(draft.at(1, 0), queue.surface().at(1, 0));
        assertTrue(queue.add(List.of(at(sorter, 0, 0, 0), at(belt, 2, 0, 0))));
        queue.erase(Set.of(), p -> p.x() == 2);
        assertSame(base, draft.state());
        draft.apply(base.pieces(), Map.of("name", "Updated"));
        var renamed = draft.state();
        queue.commit();
        assertEquals("Updated", draft.state().tags().get("name"));
        assertSame(copper, draft.at(0, 0).config());
        assertNull(draft.at(2, 0));
        draft.undo();
        assertSame(renamed, draft.state());
    }

    private Piece at(Block b, int x, int y, int rotation) {
        return new Piece(-1, NativeLayout.shape(b), x, y, rotation, 0, null);
    }

    private List<Piece> place(Block block, Options options, int x, int y, int ex, int ey) {
        var plan = new DraftPlacement(draft, block, options).plan(x, y, ex, ey);
        assertTrue(plan.valid());
        draft.place(plan.pieces());
        return plan.pieces();
    }

    private Set<Integer> all() {
        return draft.state().pieces().stream().map(Piece::id).collect(Collectors.toSet());
    }

    @Test void straightAxisTieAndExplicitFacingFollowDesktopInput() {
        var vertical = place(belt, straight, 0, 0, 3, -3);
        assertEquals(4, vertical.size());
        assertTrue(vertical.stream().allMatch(p -> p.x() == 0 && p.rotation() == 3));
        draft.undo();
        var forced = place(belt, new Options(false, true, true, true, 1), 2, 0, -2, 0);
        assertTrue(forced.stream().allMatch(p -> p.rotation() == 1));
    }

    @Test void lastFacingOfANonTransportBlockUsesTheActualCursorAngle() {
        var machine = new Block("test-machine");
        machine.rotate = true;
        var line = place(machine, straight, 0, 0, -3, 3);
        assertEquals(List.of(1, 1, 1, 2), line.stream().map(Piece::rotation).toList());
    }

    @Test void wideDiagonalFacesTheNextRawAnchorBeforeFootprintFiltering() {
        var machine = new Block("test-large-machine");
        machine.rotate = true;
        machine.size = 2;
        var diagonal = new Options(true, false, true, false, 3);
        var line = place(machine, diagonal, 0, 0, 5, 5);
        var points = mindustry.input.Placement.pathfindLine(false, 0, 0, 5, 5);
        for (Piece p : line) {
            int index = points.indexOf(point -> point.x == p.x() && point.y == p.y());
            assertTrue(index >= 0);
            if (index + 1 == points.size) continue;
            var next = points.get(index + 1);
            assertEquals(mindustry.world.Tile.relativeTo(p.x(), p.y(), next.x, next.y), p.rotation());
        }
    }

    @Test void reversedRectangleFollowsNativeOrderAndSurvivesPooledPointReuse() {
        var wall = new Block("test-large-wall");
        wall.size = 2;
        wall.allowRectanglePlacement = true;
        var expected = mindustry.input.Placement.normalizeRectangle(3, 2, -2, -1, wall.size)
            .map(p -> p.x + "," + p.y).list();
        var line = new DraftPlacement(draft, wall, straight).plan(3, 2, -2, -1);
        mindustry.input.Placement.normalizeLine(-60, -60, 60, -60);
        assertEquals(expected, line.pieces().stream().map(p -> p.x() + "," + p.y()).toList());
        assertTrue(line.valid());
    }

    @Test void draggedEndOnlyInheritsABeltFacingWhenTheCursorTouchesIt() {
        draft.place(List.of(at(belt, 4, 0, 1)));
        var offAxis = new DraftPlacement(draft, belt, straight).plan(0, 0, 4, 1);
        assertEquals(0, offAxis.facing());
        var onAxis = new DraftPlacement(draft, belt, straight).plan(0, 0, 4, 0);
        assertEquals(1, onAxis.facing());
    }

    @Test void nativeNodeSpacingUsesRelativeDeltasAcrossTheSignedTileBoundary() {
        var node = new PowerNode("test-power-node");
        node.laserRange = 6;
        int origin = Short.MAX_VALUE-2;
        var line = place(node, straight, origin, 0, origin+14, 0);
        assertEquals(List.of(0,6,12,14), line.stream().map(p -> p.x()-origin).toList());
    }

    @Test void automaticBridgeDoesNotResetTheNextPlacementDirection() {
        draft.place(List.of(at(obstacle, 0, 1, 0)));
        var line = new DraftPlacement(draft, belt, straight).plan(0, 0, 0, 2);
        assertTrue(line.valid());
        assertSame(bridge, NativeLayout.block(line.pieces().getLast()));
        assertEquals(1, line.facing());
    }

    @Test void diagonalWithoutPathfindingUsesContinuousStepsAndFacesTheNextStep() {
        var line = place(belt, new Options(true, false, true, false, 3), -3, 1, 2, -2);
        assertEquals(9, line.size());
        assertEquals(2, line.getLast().x());
        assertEquals(-2, line.getLast().y());
        checkFacing(line);
    }

    @Test void diagonalPathfindingGoesAroundEveryOccupiedCellAndIsOneUndo() {
        obstacle.size = 2;
        draft.place(List.of(at(obstacle, 1, 0, 0)));
        var before = draft.state();
        var line = place(belt, route, 0, 0, 4, 0);
        assertTrue(line.size() > 5);
        assertTrue(line.stream().allMatch(p -> p.shape().name().equals(belt.name)));
        assertSame(before.pieces().getFirst(), draft.at(2,1));
        assertEquals(4, line.getLast().x());
        assertEquals(0, line.getLast().y());
        checkFacing(line);
        draft.undo();
        assertSame(before, draft.state());
        draft.redo();
        assertEquals(1 + line.size(), draft.state().pieces().size());
    }

    private static void checkFacing(List<Piece> line) {
        for (int i = 0; i+1 < line.size(); i++) {
            Piece p = line.get(i), next = line.get(i+1);
            assertEquals(next.x(), p.x() + arc.math.geom.Geometry.d4x(p.rotation()));
            assertEquals(next.y(), p.y() + arc.math.geom.Geometry.d4y(p.rotation()));
        }
        assertEquals(line.get(line.size()-2).rotation(), line.getLast().rotation());
    }

    @Test void aCrossingBecomesAJunctionButJoiningAnExistingRunPreservesItsExit() {
        draft.place(List.of(at(belt, 1, 0, 1), at(belt, 3, 0, 1)));
        place(belt, straight, 0, 0, 3, 0);
        assertEquals(belt.junctionReplacement.name, draft.at(1, 0).shape().name());
        assertEquals(0, draft.at(1, 0).id());
        assertEquals(1, draft.at(3, 0).rotation());
        draft.undo();
        assertEquals(2, draft.state().pieces().size());
        assertSame(belt, NativeLayout.block(draft.at(1,0)));
    }

    @Test void upgradingAnExistingCornerFollowsItsChainAndKeepsAllFacings() {
        draft.place(List.of(at(belt, 0, 0, 1), at(belt, 0, 1, 0), at(belt, 1, 1, 3)));
        var better = new Conveyor("test-titanium-conveyor");
        var line = place(better, route, 0, 0, 1, 1);
        assertEquals(3, line.size());
        assertEquals(List.of(1,0,3), line.stream().map(Piece::rotation).toList());
        assertEquals(List.of(0,1,2), line.stream().map(Piece::id).toList());
    }

    @Test void ductPlacementDoesNotFollowExistingDuctCornersOrCarryTheirExitHeading() {
        var duct = new Duct("test-duct");
        draft.place(List.of(at(duct, 0, 0, 1), at(duct, 0, 1, 0), at(duct, 1, 1, 0),
            at(duct, 2, 1, 3), at(duct, 2, 0, 3)));
        var line = place(duct, route, 0, 0, 2, 0);
        assertEquals(3, line.size());
        assertTrue(line.stream().allMatch(p -> p.y() == 0 && p.rotation() == 0));
    }

    @Test void junctionsUseTheTransportFamilyAndBothNeighborsRegardlessOfStrokeDirection() {
        draft.place(List.of(at(belt, 1, 0, 1)));
        var reverse = new Options(false, true, true, true, 2);
        place(belt, reverse, 0, 0, 2, 0);
        assertSame(belt.junctionReplacement, NativeLayout.block(draft.at(1, 0)));
        draft.undo();
        var duct = new Duct("test-duct");
        duct.junctionReplacement = new DuctJunction("test-duct-junction");
        place(duct, straight, 0, 0, 2, 0);
        assertSame(duct, NativeLayout.block(draft.at(1, 0)));
    }

    @Test void illuminatorsUseLightRadiusAndSkipOccupiedIntermediateAnchors() {
        var light = new LightBlock("test-light");
        light.radius = 140f;
        draft.place(List.of(at(obstacle, 21, 0, 0)));
        var line = place(light, straight, 0, 0, 50, 0);
        assertEquals(List.of(0, 20, 41, 50), line.stream().map(Piece::x).toList());
    }

    @Test void onlySideFacingStrokesDisableAutomaticBridging() {
        draft.place(List.of(at(obstacle, 1, 0, 0)));
        var sideways = new Options(false, true, true, true, 1);
        assertFalse(new DraftPlacement(draft, belt, sideways).plan(0, 0, 2, 0).valid());
        var reverse = new Options(false, true, true, true, 2);
        var line = place(belt, reverse, 0, 0, 2, 0);
        assertEquals(2, line.size());
        assertSame(bridge, NativeLayout.block(line.getFirst()));
        assertEquals(2, ((Point)line.getFirst().config()).x);
    }

    @Test void nodeSpacingChecksEveryAnchorBeforeRejectingOverlappingFootprints() {
        var node = new PowerNode("test-power-node");
        node.size = 2;
        node.laserRange = 15;
        var line = place(node, straight, 0, 0, 32, 0);
        assertEquals(List.of(0, 15, 30, 32), line.stream().map(Piece::x).toList());
        draft.undo();
        var beam = new BeamNode("test-beam");
        beam.size = 3;
        beam.range = 4;
        assertEquals(List.of(0, 6, 9), place(beam, straight, 0, 0, 9, 0).stream().map(Piece::x).toList());
        draft.undo();
        assertEquals(List.of(0, 3, 6, 9), place(beam, route, 0, 0, 9, 0).stream().map(Piece::x).toList());
    }

    @Test void adjacentSpansShareOneEndpointAndTransformTheirExplicitLinksTogether() throws Exception {
        draft.place(List.of(at(obstacle, 1, 0, 0), at(obstacle, 3, 0, 0)));
        var before = draft.state();
        var line = place(belt, straight, 0, 0, 4, 0);
        assertEquals(3, line.size());
        assertTrue(line.stream().allMatch(p -> p.shape().name().equals(bridge.name)));
        assertSame(before.pieces().get(0), draft.at(1,0));
        assertEquals(2, ((Point)draft.at(0,0).config()).x);
        assertEquals(2, ((Point)draft.at(2,0).config()).x);
        assertNull(draft.at(4,0).config());
        draft.transform(all(), new Transform(1, true), 0, 0);
        assertEquals(-2, ((Point)draft.at(0,4).config()).y);
        assertEquals(-2, ((Point)draft.at(0,2).config()).y);
        assertTrue(new Connections(draft).links.stream().allMatch(Connections.Link::valid));
        draft.undo();
        draft.undo();
        assertSame(before, draft.state());
    }

    @Test void straightBridgeToolSpacesEndpointsAndHonorsTheAutomaticReplacementSetting() {
        var line = place(bridge, straight, 6, 1, 1, 1);
        assertEquals(List.of(6,4,2,1), line.stream().map(Piece::x).toList());
        assertEquals(-2, ((Point)draft.at(6,1).config()).x);
        assertEquals(-1, ((Point)draft.at(2,1).config()).x);
        draft.undo();
        var manual = place(bridge, new Options(false, true, false, false, 0), 6, 1, 1, 1);
        assertTrue(manual.stream().allMatch(p -> p.config() == null));
    }

    @Test void theHostRotationLockDoesNotFreezeBeltsOrDirectionalBridgeEnds() throws Exception {
        var duct = new Duct("test-duct");
        var crossing = new DuctBridge("test-duct-bridge");
        crossing.range = 3;
        duct.bridgeReplacement = crossing;
        draft.place(List.of(at(obstacle, 1, 0, 0)));
        var line = place(duct, straight, -1, 0, 3, 0);
        assertEquals(4, line.size());
        assertSame(crossing, NativeLayout.block(draft.at(0,0)));
        assertSame(crossing, NativeLayout.block(draft.at(2,0)));
        assertTrue(line.stream().allMatch(p -> p.type() == 0));
        draft.transform(all(), new Transform(1, false), 0, 0);
        assertEquals(1, draft.at(-1,0).rotation());
        assertEquals(1, draft.at(-1,1).rotation());
        draft.transform(all(), new Transform(2, true), 0, 0);
        assertEquals(3, draft.at(-1,4).rotation());
        var links = new Connections(draft).links;
        assertEquals(1, links.size());
        assertEquals(draft.at(-1,1), links.getFirst().to());
        draft.undo();
        draft.undo();
        assertEquals(0, draft.at(0,0).rotation());
    }

    @Test void aConfiguredCrossingIsBridgedInsteadOfDiscardingItsPayload() {
        var other = new Block("configured-sorter");
        other.group = belt.group;
        var item = MschSchematic.contentRef(0, 37);
        draft.place(List.of(at(other, 1, 0, 0).withConfig(5, item)));
        assertTrue(belt.canReplace(other));
        var line = place(belt, straight, 0, 0, 2, 0);
        assertEquals(2, line.size());
        assertSame(item, draft.at(1,0).config());
        assertSame(bridge, NativeLayout.block(draft.at(0,0)));
    }

    @Test void compatibleFluidReplacementsKeepPortableContentIdentity() {
        var first = new Conduit("test-conduit");
        var next = new Conduit("test-upgrade");
        next.config(mindustry.type.Liquid.class, (build, fluid) -> {});
        var ref = MschSchematic.contentRef(mindustry.ctype.ContentType.liquid.ordinal(), 42);
        draft.place(List.of(at(first, 0, 0, 3).withConfig(5, ref)));
        place(next, straight, 0, 0, 0, 0);
        assertSame(ref, draft.at(0,0).config());
        assertEquals(3, draft.at(0,0).rotation());
        assertEquals(0, draft.at(0,0).id());
    }

    @Test void invalidGesturesNeverConsumeFutureBuildingIds() {
        draft.place(List.of(at(belt, 0, 0, 0)));
        var overlap = List.of(at(belt, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> draft.place(overlap));
        assertThrows(IllegalArgumentException.class, () -> draft.paste(overlap, draft.state().tags(), 0, 0));
        draft.place(List.of(at(belt, 1, 0, 0)));
        assertEquals(1, draft.at(1,0).id());
    }

    @Test void eyedropperAndManualConfigsAreLocalAndNeverOverwriteExistingSettings() {
        var sorter = new Sorter("test-sorter");
        var configs = new PlacementConfigs();
        var copper = MschSchematic.contentRef(0, 1);
        var lead = MschSchematic.contentRef(0, 2);
        draft.place(List.of(at(sorter, 0, 0, 0).withConfig(5, copper)));
        configs.pick(draft.at(0, 0), draft.state());
        configs.place(draft, sorter, List.of(at(sorter, 1, 0, 0)));
        assertSame(copper, draft.at(1, 0).config());
        var edited = draft.at(0, 0).withConfig(5, lead);
        draft.edit(edited, draft.state().tags());
        configs.remember(edited, draft.state());
        configs.place(draft, sorter, List.of(draft.at(1, 0), at(sorter, 2, 0, 0), at(sorter, 3, 0, 0)));
        assertSame(copper, draft.at(1, 0).config());
        assertSame(lead, draft.at(2, 0).config());
        assertSame(lead, draft.at(3, 0).config());
        assertNull(sorter.lastConfig);
        new PlacementConfigs().place(draft, sorter, List.of(at(sorter, 4, 0, 0)));
        assertNull(draft.at(4, 0).config());
        configs.remember(edited.withConfig(0, null), draft.state());
        configs.place(draft, sorter, List.of(at(sorter, 5, 0, 0)));
        assertNull(draft.at(5, 0).config());
    }

    @Test void rememberedItemsSurviveUndoAndIdReuseAndUndoTogetherWithTheStroke() throws Exception {
        var sorter = new Sorter("test-sorter");
        var configs = new PlacementConfigs();
        var piece = at(sorter, 0, 0, 0).withConfig(5, MschSchematic.contentRef(0, 1));
        draft.place(List.of(piece), Map.of("contentMap", "{\"0\":{\"lead\":1}}"));
        configs.pick(draft.at(0, 0), draft.state());
        draft.undo();
        draft.place(List.of(piece), Map.of("contentMap", "{\"0\":{\"copper\":1}}"));
        var before = draft.state();
        configs.place(draft, sorter, List.of(at(sorter, 1, 0, 0)));
        var result = draft.document();
        assertEquals("copper", result.contentName((MschSchematic.ContentRef)draft.at(0, 0).config()));
        assertEquals("lead", result.contentName((MschSchematic.ContentRef)draft.at(1, 0).config()));
        draft.undo();
        assertSame(before, draft.state());
    }

    @Test void copyAndSaveFlagsAreIndependentAndPickedLinksNeverLeakIntoNewBridges() {
        var configs = new PlacementConfigs();
        var source = at(bridge, 0, 0, 0).withConfig(7, MschSchematic.point(2, 0));
        bridge.saveConfig = true;
        configs.remember(source, draft.state());
        configs.pick(source, draft.state());
        configs.place(draft, bridge, List.of(at(bridge, 1, 0, 0)));
        assertNull(draft.at(1, 0).config());
        configs.pick(at(obstacle, 2, 0, 0).withConfig(4, "text"), draft.state());
        configs.place(draft, obstacle, List.of(at(obstacle, 3, 0, 0)));
        assertNull(draft.at(3, 0).config());
    }

    @Test void previewUsesTheSampleContentMapWithoutChangingTheDraftOrTheGlobalBlock() {
        var item = new mindustry.type.Item("test-item");
        var sorter = new Sorter("test-sorter");
        var sample = at(sorter, 0, 0, 0).withConfig(5, MschSchematic.contentRef(0, 57));
        draft.place(List.of(sample), Map.of("contentMap", "{\"0\":{\"test-item\":57}}"));
        var original = draft.state();
        var configs = new PlacementConfigs();
        configs.pick(draft.at(0, 0), original);
        var prepared = configs.prepare(draft, sorter, List.of(at(sorter, 3, 0, 0)), new Connections(draft));
        var preview = new PlacementPreview(draft, prepared, 1, new java.util.BitSet(), PlacementPreview.Mode.SINGLE);
        var plan = preview.find(-PlacementPreview.margin, -PlacementPreview.margin, p -> true);
        assertSame(item, plan.config);
        assertSame(sorter, preview.find(plan.x-3, plan.y, p -> true).block);
        assertSame(original, draft.state());
        assertNull(sorter.lastConfig);
    }

    @Test void movingSelectionExcludesTheSourceAndRefreshesStationaryNeighbours() {
        draft.place(List.of(at(belt, 0, 0, 1)));
        var held = new SchematicDraft.State(List.of(at(belt, 0, 0, 0)), Map.of());
        var preview = new PlacementPreview(draft, held, 1, new java.util.BitSet(), PlacementPreview.Mode.CARRY);
        assertTrue(preview.carry(0, 1, Set.of()));
        var ghost = preview.find(-PlacementPreview.margin, -PlacementPreview.margin, p -> true);
        assertNotNull(preview.find(ghost.x, ghost.y-1, p -> true));
        assertTrue(preview.carry(0, 1, Set.of(draft.at(0, 0).id())));
        assertNull(preview.find(ghost.x, ghost.y-1, p -> true));
        assertTrue(preview.carry(-1, 0, Set.of()));
        assertSame(ghost, preview.find(ghost.x, ghost.y, p -> true));
        assertEquals(ghost.x+1, preview.find(ghost.x+1, ghost.y, p -> true).tile().x);
        assertFalse(preview.carry(0, 0, Set.of()));
        assertFalse(ghost.cachedValid);
    }

    @Test void anImpossibleGapDoesNotProposeAPartialStrokeOrOverwriteTheBlocker() {
        draft.place(List.of(at(obstacle, 1, 0, 0), at(obstacle, 2, 0, 0)));
        var before = draft.state();
        var line = new DraftPlacement(draft, belt, straight).plan(0, 0, 3, 0);
        assertFalse(line.valid());
        assertArrayEquals(new int[]{1, 2}, line.blocked().stream().toArray());
        assertSame(before, draft.state());
        bridge.range = 4;
        var manual = new DraftPlacement(draft, belt, new Options(false, true, false, false, 0));
        assertFalse(manual.plan(0, 0, 3, 0).valid());
        assertFalse(manual.plan(0, 0, 128, 0).valid());
    }
}
