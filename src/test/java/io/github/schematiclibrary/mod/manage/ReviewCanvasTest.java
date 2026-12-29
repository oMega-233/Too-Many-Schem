package io.github.schematiclibrary.mod.manage;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.mindustrysim.MschSchematic.tile;
import static org.junit.jupiter.api.Assertions.*;

final class ReviewCanvasTest {
    private static final BlockCatalog catalog = BlockCatalog.loadDefault();

    private static Side side(Transform orientation, MschSchematic.Tile... tiles) throws Exception {
        var source = MschSchematic.create(12, 12, Map.of(), List.of(tiles));
        return new Side(SchematicInput.read(MschSchematic.write(source), null), orientation, null);
    }

    @Test void rotateBothAlignedMembersTowardTheFirstStorageButNeverTurnSinglePreviews() throws Exception {
        var origin = new Transform(0, false);
        var plain = side(origin, tile("copper-wall", 0, 0, null, 0, 0));
        var upperRight = side(origin, tile("container", 8, 8, null, 0, 0), tile("vault", 1, 1, null, 0, 0));
        var upperLeft = side(new Transform(0, true, 5, -4), tile("container", 8, 8, null, 0, 0),
            tile("copper-wall", 2, 3, null, 0, 0));

        var pair = ReviewCanvas.align(upperLeft, upperRight, catalog);
        var quarter = new Transform(1, false);
        assertEquals(upperLeft.transform().then(quarter), pair.left().transform());
        assertEquals(quarter, pair.right().transform());
        var fallback = ReviewCanvas.align(plain, upperRight, catalog);
        assertEquals(new Transform(2, false), fallback.left().transform());
        assertEquals(fallback.left().transform(), fallback.right().transform());
        assertSame(upperRight, ReviewCanvas.align(upperRight, null, catalog).left());
        assertSame(plain, ReviewCanvas.align(plain, plain, catalog).left());
    }

    @Test void markersCompareBothFullLayoutsWithoutMarkingRotatedOrReorderedMatches() throws Exception {
        var original = side(new Transform(1, false, 10, 0),
            tile("micro-processor", 0, 0, MschSchematic.writeLogicConfig("end", List.of()), 14, 0),
            tile("conveyor", 1, 0, null, 0, 0),
            tile("message", 2, 0, "left", 4, 0),
            tile("power-node", 3, 0, new MschSchematic.Point[]{MschSchematic.point(0, 2)}, 8, 0),
            tile("battery", 4, 0, null, 0, 0));
        var incoming = side(new Transform(0, false),
            tile("power-node", 5, 3, new MschSchematic.Point[0], 8, 0),
            tile("conveyor", 5, 1, null, 0, 1),
            tile("message", 5, 2, "right", 4, 0),
            tile("micro-processor", 5, 0, MschSchematic.writeLogicConfig("stop", List.of()), 14, 0),
            tile("copper-wall", 5, 4, null, 0, 0),
            tile("power-node", 5, 5, null, 0, 0));
        var markers = new ReviewCanvas.Pair(original, incoming).differences(catalog);
        assertEquals(Set.of(0, 2, 4), markers.left());
        assertEquals(Set.of(2, 3, 4, 5), markers.right());
        assertTrue(new ReviewCanvas.Pair(original, null).differences(catalog).left().isEmpty());
    }

    @Test void markersRespectMirroredEvenSizeCentersAndShowChangedFacing() throws Exception {
        var left = side(new Transform(0, true, 14, 0),
            tile("container", 1, 2, null, 0, 0), tile("conveyor", 0, 0, null, 0, 0));
        var right = side(new Transform(0, false),
            tile("container", 5, 2, null, 0, 0), tile("conveyor", 7, 0, null, 0, 0));
        var markers = new ReviewCanvas.Pair(left, right).differences(catalog);
        assertEquals(Set.of(1), markers.left());
        assertEquals(Set.of(1), markers.right());
    }

    @Test void messageFollowsPointerAndFlipsInsideBothNarrowAndWideViews() {
        assertEquals(34f, ReviewCanvas.inset(20, 360, 800, 14, 8));
        assertEquals(416f, ReviewCanvas.inset(790, 360, 800, 14, 8));
        assertEquals(8f, ReviewCanvas.inset(70, 224, 240, 14, 8));
    }

    @Test void dividerClampsAndRestoresWithoutChangingScaleBetweenPreviews() {
        assertEquals(286f, ReviewPanel.splitPosition(true, 810, 120));
        assertEquals(420f, ReviewPanel.splitPosition(true, 960, 100));
        assertEquals(380f, ReviewPanel.splitPosition(true, 1800, 0));
        assertEquals(286f, ReviewPanel.splitPosition(true, 1000, -120));
        assertEquals(208f, ReviewPanel.splitPosition(false, 700, -512));
        assertEquals(492f, ReviewPanel.splitPosition(false, 700, 512));
        assertEquals(350f, ReviewPanel.splitPosition(false, 700, 0));

        var camera = new ReviewCanvas.Camera();
        camera.include(0, 0, 1);
        camera.include(38, 8, 1);
        camera.fitWidth = 208;
        camera.fitHeight = 250;
        assertEquals(7.92f, camera.viewport(0, 0, 492, 250).scale(), .001f);
        camera.scroll(-1, 492, 250);
        assertEquals(camera.viewport(0, 0, 492, 250).scale(), camera.viewport(0, 0, 208, 320).scale());
        camera.clear();
        camera.include(0, 0, 1);
        camera.include(38, 8, 1);
        assertEquals(23f, camera.viewport(0, 0, 492, 250).scale());
    }

    @Test void wheelPreservesTheSharedWorldCenterAndRespectsTheDesktopZoomLimits() {
        var camera = new ReviewCanvas.Camera();
        camera.include(0, 0, 1);
        camera.include(18, 18, 1);
        var fit = camera.viewport(-1, -1, 352, 352);
        assertEquals(32f, fit.scale());
        assertEquals(16f, fit.ox());
        camera.panX = 32;
        camera.panY = 64;
        camera.scroll(-1, 352, 352);
        var view = camera.viewport(-1, -1, 352, 352);
        assertEquals(1.12f * 32, view.scale(), .001f);
        assertEquals(4f, (176 - view.ox()) / view.scale(), .001f);
        assertEquals(3f, (176 - view.oy()) / view.scale(), .001f);
        camera.scroll(-100, 352, 352);
        assertEquals(96f, camera.viewport(-1, -1, 352, 352).scale());
        camera.scroll(200, 352, 352);
        assertEquals(1f, camera.viewport(-1, -1, 352, 352).scale());
        camera.reset();
        assertEquals(fit, camera.viewport(-1, -1, 352, 352));
    }
}
