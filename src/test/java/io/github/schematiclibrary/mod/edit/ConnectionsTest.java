package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.util.I18NBundle;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import mindustry.Vars;
import mindustry.core.ContentLoader;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.DuctBridge;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.defense.Door;
import mindustry.world.blocks.units.UnitFactory;
import org.junit.jupiter.api.*;

import java.util.List;
import java.util.Set;

import static io.github.schematiclibrary.mod.edit.Connections.Tap.*;
import static org.junit.jupiter.api.Assertions.*;

final class ConnectionsTest {
    private final I18NBundle previousBundle = Core.bundle;
    private final ContentLoader previousContent = Vars.content;
    private final boolean previousHeadless = Vars.headless;
    private final SchematicDraft draft = new SchematicDraft(null, name -> fail(name));

    @BeforeEach void load() {
        Core.bundle = I18NBundle.createEmptyBundle();
        Vars.headless = true;
        Vars.content = new ContentLoader();
    }

    @AfterEach void restore() {
        Vars.content = previousContent;
        Vars.headless = previousHeadless;
        Core.bundle = previousBundle;
    }

    private Piece piece(Block b, int x, int y) {
        return new Piece(-1, NativeLayout.shape(b), x, y, 0, 0, null);
    }

    private Connections.Tap tap(int x1, int y1, int x2, int y2) throws Exception {
        return new Connections(draft).tap(draft.at(x1, y1), draft.at(x2, y2));
    }

    @Test void nearestFacingDuctBridgeWinsAndTracingStopsOnCycles() {
        var b = new DuctBridge("test-duct-bridge");
        var target = piece(b, 2, 0).at(-1, 2, 0, 2);
        draft.place(List.of(piece(b,0,0), piece(new Block("obstacle"),1,0), target, piece(b,3,0)));
        var links = new Connections(draft);
        assertSame(draft.at(2,0), links.out(draft.at(0,0)).getFirst().to());
        assertSame(draft.at(0,0), links.out(draft.at(2,0)).getFirst().to());
        assertEquals(2, links.trace(draft.at(0,0), false).size());
    }

    @Test void losingAndRestoringTheOnlyAutomaticReceiverBothNotify() {
        var b = new DuctBridge("test-duct");
        draft.place(List.of(piece(b,0,0), piece(b,2,0)));
        var before = new Connections(draft);
        var target = draft.at(2,0);
        draft.erase(Set.of(target.id()));
        var after = new Connections(draft);
        assertEquals(List.of(target), after.changedTargets(before).stream().map(Connections.Link::to).toList());
        draft.undo();
        assertEquals(List.of(target), new Connections(draft).changedTargets(after).stream().map(Connections.Link::to).toList());
    }

    @Test void beamChangesAreMatchedByDirectionAcrossRotations() throws Exception {
        var beam = new BeamNode("test-beam");
        beam.range = 4;
        var b = new Block("test-battery");
        b.hasPower = b.connectedPower = true;
        draft.place(List.of(piece(beam,0,0), piece(b,2,0), piece(b,0,2)));
        var before = new Connections(draft);
        draft.transform(Set.of(0,1,2), new Transform(1, false), 0, 0);
        var turned = new Connections(draft);
        assertTrue(turned.changedTargets(before).isEmpty());
        draft.erase(Set.of(1));
        var changes = new Connections(draft).changedTargets(turned);
        assertEquals(1, changes.size());
        assertEquals(1, changes.getFirst().to().id());
    }

    @Test void beamScansFromItsEdgePastPowerNodesAndStopsAtInsulation() {
        var beam = new BeamNode("test-beam");
        beam.size = 3;
        beam.range = 3;
        var node = new PowerNode("test-node");
        var battery = new Block("test-battery");
        battery.hasPower = battery.connectedPower = true;
        var wall = new Block("test-wall");
        wall.insulated = true;
        draft.place(List.of(piece(beam, 0, 0), piece(node, 2, 0), piece(battery, 4, 0),
            piece(wall, 0, 2), piece(battery, 0, 3), piece(battery, -5, 0)));
        var links = new Connections(draft).out(draft.at(0, 0));
        assertEquals(1, links.size());
        assertSame(draft.at(4, 0), links.getFirst().to());
    }

    @Test void nativeDoorEdgesIncludeLargeContactsAndExcludeDiagonals() {
        var large = new Door("test-large-door");
        large.size = 2;
        var small = new Door("test-small-door");
        draft.place(List.of(piece(large, 0, 0), piece(small, 2, 1), piece(small, -1, -1)));
        DraftBlockControls.toggleDoors(draft, draft.at(0, 0));
        assertEquals(true, draft.at(0, 0).config());
        assertEquals(true, draft.at(2, 1).config());
        assertNull(draft.at(-1, -1).config());
    }

    @Test void processorUsesStrictWithinButDriverAllowsTheExactTapRange() {
        var processor = new LogicBlock("test-processor");
        processor.range = 3.5f * Vars.tilesize;
        var target = new Block("test-router");
        var driver = new MassDriver("test-driver");
        driver.range = 4 * Vars.tilesize;
        assertFalse(Connections.eligible(piece(processor, 0, 0), piece(target, 4, 0)));
        assertTrue(Connections.eligible(piece(processor, 0, 0), piece(target, 3, 0)));
        assertTrue(Connections.eligible(piece(driver, 0, 0), piece(driver, 4, 0)));
    }

    @Test void processorEditUsesNativeCompressionAndRejectsLossyLinks() throws Exception {
        var processor = piece(new LogicBlock("test-processor"), 0, 0);
        String code = "print \"中文🚀\"\nend\n";
        var links = List.of(MschSchematic.logicLink("display1", 32767, -32768));
        var edited = processor.program(code, links);
        assertArrayEquals(MschSchematic.writeLogicConfig(code, links), (byte[])edited.config());
        assertEquals(code, edited.logic().code);
        assertThrows(java.io.IOException.class, () -> processor.program("\ud800", links));
        assertThrows(java.io.IOException.class, () -> processor.program(code,
            List.of(MschSchematic.logicLink("a".repeat(65), 0, 1))));
        assertThrows(java.io.IOException.class, () -> processor.program(code,
            List.of(MschSchematic.logicLink("router🚀", 0, 1))));
    }

    @Test void bridgeReversalSwitchesToTheOtherEndInOneRevision() throws Exception {
        ItemBridge b = new ItemBridge("test-bridge");
        b.range = 4;
        draft.place(List.of(piece(b,0,0), piece(b,3,0), piece(b,1,1)));
        assertEquals(SWITCH, tap(0,0,1,1));
        assertNull(draft.at(0,0).config());
        assertEquals(KEEP, tap(0,0,3,0));
        var before = draft.state();
        assertEquals(SWITCH, tap(3,0,0,0));
        assertNull(draft.at(0,0).config());
        assertEquals(-3, ((MschSchematic.Point)draft.at(3,0).config()).x);
        draft.undo();
        assertSame(before, draft.state());
        assertEquals(KEEP, tap(0,0,3,0));
        assertNull(draft.at(0,0).config());
    }

    @Test void powerPairsRespectBothCapacitiesAndRetainExternalOffsets() throws Exception {
        PowerNode b = new PowerNode("test-node");
        b.maxNodes = 1;
        b.laserRange = 6;
        var external = MschSchematic.point(4, -1);
        draft.place(List.of(piece(b,0,0).withConfig(8, new MschSchematic.Point[]{external}), piece(b,3,0), piece(b,5,0)));
        var before = draft.state();
        assertTrue(new Connections(draft).candidate(draft.at(0,0), draft.at(3,0)));
        assertEquals(KEEP, tap(0,0,3,0));
        var linked = new Connections(draft);
        assertFalse(linked.candidate(draft.at(0,0), draft.at(3,0)));
        assertFalse(linked.candidate(draft.at(5,0), draft.at(3,0)));
        assertFalse(linked.candidate(draft.at(0,0), draft.at(5,0)));
        assertEquals(SWITCH, tap(5,0,3,0));
        assertEquals(KEEP, tap(0,0,5,0));
        var network = new Connections(draft);
        assertEquals(1, network.powerLinks(draft.at(0,0)).size());
        assertTrue(network.linked(draft.at(3,0), draft.at(0,0)));
        assertNull(draft.at(5,0).config());
        draft.undo();
        assertSame(before, draft.state());
        draft.redo();
        assertEquals(CLOSE, tap(3,0,3,0));
        assertArrayEquals(new MschSchematic.Point[]{external}, (MschSchematic.Point[])draft.at(0,0).config());
        assertEquals(0, ((MschSchematic.Point[])draft.at(3,0).config()).length);
    }

    @Test void powerRangeExcludesCircleTangentToTargetEdge() {
        assertFalse(Connections.overlap(6, 0, 2, 5));
        assertTrue(Connections.overlap(5.5, 0, 2, 5));
    }

    @Test void powerSelfTapFindsOnlyOneNodePerGraphAndSkipsInsulation() throws Exception {
        PowerNode b = new PowerNode("test-node");
        Block wall = new Block("test-wall");
        wall.insulated = true;
        draft.place(List.of(piece(b,0,0), piece(b,3,0), piece(b,4,0),
            piece(b,-4,0), piece(wall,-2,0), piece(b,0,4)));
        assertEquals(CLOSE, tap(0,0,0,0));
        var network = new Connections(draft);
        assertEquals(2, network.powerLinks(draft.at(0,0)).size());
        assertTrue(network.linked(draft.at(3,0), draft.at(0,0)));
        assertTrue(network.linked(draft.at(0,4), draft.at(0,0)));
        assertNull(draft.at(-4,0).config());
        assertNull(draft.at(4,0).config());
    }

    @Test void processorUsesTheAnchorAndLowestFreeNameWithoutRewritingCode() throws Exception {
        LogicBlock processor = new LogicBlock("test-processor");
        processor.range = 8 * Vars.tilesize;
        Block target = new Block("test-router");
        target.size = 2;
        String code = "print 1\nend\n";
        draft.place(List.of(piece(processor,0,0).program(code, List.of(MschSchematic.logicLink("router01",-4,2))),
            piece(target,4,0), piece(target,12,0)));
        assertEquals(KEEP, tap(0,0,5,1));
        var logic = draft.at(0,0).logic();
        assertEquals(code, logic.code);
        assertEquals("router2", logic.links.getLast().name);
        assertEquals(4, logic.links.getLast().relativeX);
        assertEquals(SWITCH, tap(0,0,12,0));
        assertEquals(KEEP, tap(0,0,4,1));
        assertEquals(1, draft.at(0,0).logic().links.size());
        assertEquals(CLOSE, tap(0,0,0,0));
    }

    @Test void placingSuccessiveBridgesConnectsOnlyThisWindowsPreviousUnlinkedEndpoint() {
        ItemBridge b = new ItemBridge("test-bridge");
        b.range = 4;
        PlacementConfigs configs = new PlacementConfigs();
        configs.place(draft, b, List.of(piece(b, 1, 0)));
        var before = draft.state();
        configs.place(draft, b, List.of(piece(b, 4, 0)));
        assertEquals(3, ((MschSchematic.Point)draft.at(1,0).config()).x);
        draft.undo();
        assertSame(before, draft.state());
        assertNull(draft.at(1,0).config());
        configs.place(draft, b, List.of(piece(b, 4, 0), piece(b, 3, 0)));
        assertNull(draft.at(4,0).config());
        assertNull(draft.at(1,0).config());
    }

    @Test void bridgeQueueOrderAndReverseExplicitLineDoNotCreateReciprocalLinks() {
        ItemBridge b = new ItemBridge("test-bridge");
        b.range = 4;
        PlacementConfigs configs = new PlacementConfigs();
        configs.place(draft, b, List.of(piece(b, 4, 0), piece(b, 0, 0)));
        assertEquals(-4, ((MschSchematic.Point)draft.at(4,0).config()).x);
        draft.undo();
        configs.place(draft, b, List.of(piece(b, 4, 0), piece(b, 0, 0).withConfig(7, MschSchematic.point(4,0))));
        assertNull(draft.at(4,0).config());
        assertEquals(4, ((MschSchematic.Point)draft.at(0,0).config()).x);
    }

    @Test void placingNodesLinksEarlierOnesAndNewConsumersWithOneUndoPerStroke() {
        PowerNode b = new PowerNode("test-node");
        Block machine = new Block("test-machine");
        machine.consumesPower = machine.hasPower = true;
        PlacementConfigs configs = new PlacementConfigs();
        configs.place(draft, b, List.of(piece(b, 0, 0), piece(b, 5, 0), piece(b, 10, 0)));
        var before = draft.state();
        var grid = new Connections(draft);
        assertEquals(2, grid.powerLinks(draft.at(5,0)).size());
        assertTrue(grid.linked(draft.at(0,0), draft.at(5,0)));
        configs.place(draft, machine, List.of(piece(machine, 4, 3)));
        grid = new Connections(draft);
        assertTrue(grid.linked(draft.at(5,0), draft.at(4,3)));
        assertFalse(grid.linked(draft.at(0,0), draft.at(4,3)));
        assertNull(draft.at(4,3).config());
        draft.undo();
        assertSame(before, draft.state());
        draft.undo();
        assertTrue(draft.state().pieces().isEmpty());
    }

    @Test void doubleTapLeavesTheFactoryProductionPlanIntact() throws Exception {
        var factory = new UnitFactory("test-factory");
        draft.place(List.of(piece(factory,0,0).withConfig(1, 1)));
        var before = draft.state();
        assertEquals(CLOSE, tap(0,0,0,0));
        assertSame(before, draft.state());
    }

    @Test void driverCanDisconnectAfterTheTargetHasBeenReplaced() throws Exception {
        var driver = new MassDriver("test-driver");
        draft.place(List.of(piece(driver,0,0).withConfig(7, MschSchematic.point(4,0)), piece(new Block("wall"),4,0)));
        assertEquals(KEEP, tap(0,0,4,0));
        assertNull(draft.at(0,0).config());
    }

    @Test void driverSelfTapClearsBeforeClosing() throws Exception {
        MassDriver b = new MassDriver("test-driver");
        b.range = 6 * Vars.tilesize;
        draft.place(List.of(piece(b,0,0), piece(b,4,0)));
        assertEquals(KEEP, tap(0,0,4,0));
        assertEquals(KEEP, tap(0,0,0,0));
        assertNull(draft.at(0,0).config());
        assertEquals(CLOSE, tap(0,0,0,0));
    }
}
