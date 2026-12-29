package io.github.schematiclibrary.mod.inspect;

import arc.Core;
import arc.math.geom.Point2;
import arc.struct.Seq;
import arc.struct.StringMap;
import arc.util.I18NBundle;
import java.util.Set;
import mindustry.Vars;
import mindustry.core.ContentLoader;
import mindustry.game.Schematic;
import mindustry.game.Schematic.Stile;
import mindustry.world.blocks.distribution.DuctBridge;
import mindustry.world.blocks.distribution.ItemBridge;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

class BridgeArcsTest {
    private final I18NBundle bundle = Core.bundle;
    private final ContentLoader content = Vars.content;
    private final boolean headless = Vars.headless;
    private ItemBridge bridge;

    @BeforeEach void setup() {
        Core.bundle = I18NBundle.createEmptyBundle();
        Vars.headless = true;
        Vars.content = new ContentLoader();
        bridge = new ItemBridge("test-bridge");
        bridge.range = 4;
    }

    @AfterEach void restore() {
        Core.bundle = bundle;
        Vars.content = content;
        Vars.headless = headless;
    }

    private Stile link(int x, int y, int dx, int dy) {
        return new Stile(bridge, x, y, new Point2(dx,dy), (byte)0);
    }

    private BridgeArcs arcs(Stile... tiles) {
        return new BridgeArcs(new Schematic(Seq.with(tiles), new StringMap(), 10, 10));
    }

    @Test void mergingChainsOnlyIlluminateTheHoveredBranchAndKeepTheirColors() {
        var arcs = arcs(link(0,3,3,0), link(3,0,0,3), link(3,3,3,0), link(6,3,-7,-4));
        var a = arcs.at(0,3);
        var b = arcs.at(3,0);
        var join = arcs.at(3,3);
        var end = arcs.at(6,3);
        assertNull(end.next);
        assertEquals(1, end.arms.size());
        assertNotEquals(a.color,b.color);
        var before = a.color;
        assertEquals(Set.of(a,join,end), arcs.focus(0,3));
        assertEquals(Set.of(a,b,join,end), arcs.focus(3,3));
        assertTrue(arcs.focus(-1,-1).isEmpty());
        assertSame(before,a.color);
    }

    @Test void reciprocalExplicitBridgesHaveNoValidArc() {
        var arcs = arcs(link(0,0,3,0), link(3,0,-3,0));
        assertNull(arcs.at(0,0).next);
        assertNull(arcs.at(3,0).next);
    }

    @Test void nearestDirectionalTerminalsAndCycles() {
        var duct = new DuctBridge("test-duct");
        var arcs = arcs(new Stile(duct, 0,0,null,(byte)0), link(1,0,-6,-5),
            new Stile(duct,2,0,null,(byte)2), new Stile(duct,4,0,null,(byte)0));
        assertSame(arcs.at(2,0), arcs.at(0,0).next);
        assertEquals(Set.of(arcs.at(0,0),arcs.at(2,0)), arcs.focus(0,0));
    }

    @Test void crossingChainsReceiveDifferentColorsAndInvalidTargetsHaveNoLine() {
        var arcs = arcs(link(0,2,4,0),link(4,2,-1,-1),link(2,0,0,4),link(2,4,0,-5),link(0,9,0,-7));
        assertNotEquals(arcs.at(0,2).color, arcs.at(2,0).color);
        assertNull(arcs.at(4,2).next);
        assertNull(arcs.at(0,9).next);
    }
}
