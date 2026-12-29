package io.github.schematiclibrary.display;

import io.github.mindustrysim.MschSchematic;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ModDisplayTest {
    @Test void transformedAlphaAndClippingUseBottomLeftCoordinatesAndUploadRgbaBytes() {
        var surface = new DisplaySurface(8, 12);
        surface.command("clear", new double[]{0, 0, 0});
        var before = surface.snapshot();
        surface.command("col", new double[]{Double.longBitsToDouble(0xff000080L)});
        surface.command("translate", new double[]{4, 2});
        surface.command("rotate", new double[]{0, 0, 90});
        surface.command("rect", new double[]{0, 0, 18, 1});
        assertFalse(surface.samePixels(before));
        assertFalse(surface.samePixels(before));
        var bytes = ByteBuffer.allocate(8 * 12 * 4).order(ByteOrder.LITTLE_ENDIAN);
        surface.snapshot().image().writeTo(bytes);
        assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order());
        assertEquals(0x800000ff, bytes.order(ByteOrder.BIG_ENDIAN).getInt(3 * 4));
        assertEquals(0x000000ff, bytes.getInt((10 * 8 + 3) * 4));
        surface.command("clear", new double[]{0, 0, 0});
        assertTrue(surface.samePixels(before));
        assertFalse(DisplaySurface.sameState(before, surface.snapshot()));
    }

    @Test void displayCopiesReadCurrentPixelsWithoutChangingTheirSourceBaseline() {
        var source = new DisplaySurface(20, 20);
        var before = source.snapshot();
        source.command("color", new double[]{0, 255, 0, 255});
        source.command("lineRect", new double[]{1, 1, 12, 12});
        source.command("poly", new double[]{6, 6, 5, 2, 90});
        source.command("triangle", new double[]{11, 0, 16, 0, 11, 7});
        var dest = new DisplaySurface(20, 20);
        dest.drawSurface(source, new double[]{10, 10, 0, 20, 0, 0});
        var pixels = dest.snapshot().image();
        assertEquals(0x00ff00ff, pixels.rgba(1, 14));
        assertEquals(0x565666ff, pixels.rgba(2, 14));
        assertEquals(0x00ff00ff, pixels.rgba(6, 14));
        assertEquals(0x00ff00ff, pixels.rgba(13, 19));
        assertFalse(source.samePixels(before));
    }

    @Test void iconsAndMultilineTextRenderWithoutAnAtlasOrGraphicsContext() throws Exception {
        var source = source("""
            draw clear 0 0 0
            draw image 40 40 @copper 32 0 0
            print "A\\nB"
            draw print 0 0 @bottomLeft
            drawflush display1
            end
            """);
        byte[] raw = MschSchematic.write(source);
        var preview = LogicDisplayPreview.evaluate(source);
        assertEquals(DisplayPreview.Status.STATIC, preview.status(), preview.diagnostics().toString());
        var pixels = preview.renderScreens().get(0);
        assertEquals(0xeac2a9ff, pixels.rgba(40, 40));
        assertTrue(painted(pixels, 0, 13));
        assertTrue(painted(pixels, 13, 26));
        assertArrayEquals(raw, MschSchematic.write(source));
        var limited = LogicDisplayPreview.evaluate(source, new LogicDisplayPreview.Limits(100, 100, 10));
        assertEquals(DisplayPreview.Status.LIMIT_REACHED, limited.status());
        assertTrue(limited.frames().isEmpty());
    }

    @Test void sixTickLoopShowsChangesBetweenMatchingFrames() throws Exception {
        // At two instructions per tick each color lasts three ticks.
        String pause = "noop\n".repeat(4);
        var result = LogicDisplayPreview.evaluate(source(
            "draw clear 255 0 0\ndrawflush display1\n" + pause +
            "draw clear 0 0 255\ndrawflush display1\n" + pause));
        assertEquals(DisplayPreview.Status.INITIAL_FRAME, result.status());
        assertEquals(0x0000ffff, result.renderScreens().get(0).rgba(0, 0));
        assertTrue(result.animated());
    }

    @Test void explicitRestartCompletesTheFirstFlushedTraversal() throws Exception {
        for (String restart : List.of("jump 0 always 0 0", "set @counter 0")) {
            var result = LogicDisplayPreview.evaluate(source(
                "set red @tick\ndraw clear red 0 0\ndrawflush display1\n" + restart));
            assertEquals(DisplayPreview.Status.INITIAL_FRAME, result.status(), restart);
            assertEquals(1, result.frames().getFirst().tick());
            assertEquals(0x000000ff, result.renderScreens().get(0).rgba(0, 0));
            assertTrue(result.animated());
        }
    }

    @Test void animationProbeUsesFullPlaybackTicksEvenWhenStartupEndsMidTick() throws Exception {
        // The first traversal paints red in 13 instructions. The second paints green in 12.
        // At 25 IPT only green is visible at the end of each tick.
        for (String green : List.of("@tick", "7")) {
            String code = "jump green equal flag 1\nset flag 1\ndraw clear 255 0 0\ndrawflush display1\n"
                + "noop\n".repeat(8) + "jump 0 always 0 0\ngreen:\nset flag 0\n"
                + "draw clear 0 " + green + " 0\ndrawflush display1\n"
                + "noop\n".repeat(7) + "jump 0 always 0 0";
            var config = MschSchematic.writeLogicConfig(code, List.of(MschSchematic.logicLink("display1", 4, 0)));
            var sample = MschSchematic.create(8, 4, Map.of(), List.of(
                MschSchematic.tile("logic-display", 5, 1, null, 0, 0),
                MschSchematic.tile("hyper-processor", 1, 1, config, 14, 0)));
            var result = LogicDisplayPreview.evaluate(sample);
            assertEquals(DisplayPreview.Status.INITIAL_FRAME, result.status());
            assertEquals(0xff0000ff, result.renderScreens().get(0).rgba(0, 0));
            try (var player = LogicDisplayPreview.openPlayback(sample)) {
                int first = player.advance(1).screens().get(0).rgba(0, 0);
                int next = player.advance(1).screens().get(0).rgba(0, 0);
                assertEquals(green.equals("@tick"), first != next);
                assertEquals(first != next, result.animated(), green);
            }
        }
    }

    @Test void unsupportedDrawCannotInvokeInternalGlyphOrDiscardAnEarlierFrame() throws Exception {
        for (String command : List.of("glyph", "unknown")) {
            String invalid = "draw " + command + " 1 2\ndrawflush display1\n";
            assertEquals(DisplayPreview.Status.UNSUPPORTED, LogicDisplayPreview.evaluate(source(invalid)).status());
            for (String program : List.of(
                "draw clear 255 0 0\ndrawflush display1\nwait 0.1\n",
                "jump bad equal done 1\nset done 1\ndraw clear 255 0 0\ndrawflush display1\nend\nbad:\n")) {
                var result = LogicDisplayPreview.evaluate(source(program + invalid));
                assertEquals(DisplayPreview.Status.INITIAL_FRAME, result.status(), program);
                assertEquals(0xff0000ff, result.renderScreens().get(0).rgba(0, 0));
                assertFalse(result.animated());
            }
        }
    }

    @Test void getlinkSkipsALargeDisplayExactlyAtTheProcessorRange() throws Exception {
        for (int distance : List.of(24, 25)) {
            byte[] config = MschSchematic.writeLogicConfig("""
                getlink first 0
                draw clear @links 0 0
                drawflush first
                """, List.of(MschSchematic.logicLink("large", distance, 0),
                    MschSchematic.logicLink("near", 4, 0)));
            var sample = MschSchematic.create(30, 7, Map.of(), List.of(
                MschSchematic.tile("logic-processor", 0, 2, config, 14, 0),
                MschSchematic.tile("large-logic-display", distance, 2, null, 0, 0),
                MschSchematic.tile("logic-display", 4, 2, null, 0, 0)));
            var result = LogicDisplayPreview.evaluate(sample);
            assertEquals(DisplayPreview.Status.STATIC, result.status());
            assertEquals(distance == 24 ? 0x020000ff : 0x010000ff,
                result.renderScreens().get(distance == 24 ? 1 : 2).rgba(0, 0));
        }
    }

    @Test void oneWriterFillsAllDisplaysAcrossRestartsAndSkipsTheInvalidWrapLink() throws Exception {
        var sample = multiScreen("""
            draw clear 255 0 0
            drawflush display1
            getlink target i
            op add i i 1
            jump send lessThanEq i @links
            set i 1
            send:
            draw clear 0 0 255
            drawflush target
            """);
        var result = LogicDisplayPreview.evaluate(sample);
        assertEquals(DisplayPreview.Status.STATIC, result.status(), result.diagnostics().toString());
        assertFalse(result.animated());
        assertEquals(0xff0000ff, result.renderScreens().get(0).rgba(0, 0));
        assertEquals(0x0000ffff, result.renderScreens().get(1).rgba(0, 0));
        assertEquals(0x0000ffff, result.renderScreens().get(2).rgba(0, 0));
    }

    @Test void oneTimeSetupAndSteadyStateCanPaintDifferentScreens() throws Exception {
        var result = LogicDisplayPreview.evaluate(multiScreen("""
            jump main equal ready 1
            set ready 1
            draw clear 255 0 0
            drawflush display1
            end
            main:
            draw clear 0 255 0
            drawflush display2
            """));
        assertEquals(DisplayPreview.Status.STATIC, result.status());
        assertEquals(0xff0000ff, result.renderScreens().get(0).rgba(0, 0));
        assertEquals(0x00ff00ff, result.renderScreens().get(1).rgba(0, 0));
    }

    @Test void sweepCanStartWithAnInvalidLinkBeforeItsFirstDisplay() throws Exception {
        var result = LogicDisplayPreview.evaluate(multiScreen("""
            op sub index i 1
            getlink target index
            draw clear 0 255 0
            drawflush target
            op add i i 1
            op mod i i 4
            """));
        assertEquals(DisplayPreview.Status.STATIC, result.status());
        for (Pixels screen : result.renderScreens().values()) assertEquals(0x00ff00ff, screen.rgba(0, 0));
    }

    @Test void roundRobinDoesNotAccumulateExtraAlphaDuringProof() throws Exception {
        var sample = multiScreen("""
            getlink target i
            draw color 255 0 0 128
            draw rect 0 0 80 80
            drawflush target
            op add i i 1
            op mod i i @links
            """);
        var result = LogicDisplayPreview.evaluate(sample);
        assertEquals(DisplayPreview.Status.STATIC, result.status());
        try (var playback = LogicDisplayPreview.openPlayback(sample)) {
            int firstPixel = playback.advance(3).screens().get(0).rgba(0, 0);
            for (Pixels screen : result.renderScreens().values()) assertEquals(firstPixel, screen.rgba(0, 0));
        }
    }

    @Test void aRepeatingMultiScreenProgramCanStillAnimateWithinTheSweep() throws Exception {
        var result = LogicDisplayPreview.evaluate(multiScreen("""
            getlink target i
            draw clear 0 0 255
            drawflush target
            draw clear i 0 0
            drawflush display1
            op add i i 1
            op mod i i @links
            """));
        assertEquals(DisplayPreview.Status.INITIAL_FRAME, result.status());
        assertTrue(result.animated());
    }

    private static MschSchematic multiScreen(String code) throws Exception {
        byte[] config = MschSchematic.writeLogicConfig(code, List.of(
            MschSchematic.logicLink("display1", 2, 2), MschSchematic.logicLink("display2", 5, 2),
            MschSchematic.logicLink("display3", 8, 2)));
        return MschSchematic.create(10, 4, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("logic-display", 5, 2, null, 0, 0),
            MschSchematic.tile("logic-display", 8, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, config, 14, 0)));
    }

    @Test void freshPlaybackStartsAtZeroAndOnlySnapshotsAfterAFlush() throws Exception {
        var source = source("""
            draw clear 255 0 0
            drawflush display1
            wait 0.1
            draw clear 0 0 255
            drawflush display1
            wait 0.1
            end
            """);
        var still = LogicDisplayPreview.evaluate(source);
        assertTrue(still.animated());
        assertEquals(DisplayPreview.Status.INITIAL_FRAME, still.status());
        try (var player = LogicDisplayPreview.openPlayback(source)) {
            var red = player.advance(2);
            assertSame(red, player.advance(5));
            assertEquals(0x0000ffff, player.advance(1).screens().get(0).rgba(0, 0));
            assertEquals(0xff0000ff, red.screens().get(0).rgba(0, 0));
        }
    }

    @Test void scaledImagesAndTurnedTextFilterTransparentEdgesInPremultipliedColor() throws Exception {
        // Landmarks from the desktop preview at the same bottom-left logic coordinates.
        var icons = LogicDisplayPreview.evaluate(source("""
            draw clear 22 35 51
            draw image 16 16 @copper 24 0 0
            draw image 36 60 @dagger 28 0 0
            draw image 58 21 @duo 32 33 0
            drawflush display1
            end
            """)).renderScreens().get(0);
        assertRgbaNear(0x928178ff, icons.rgba(23, 79 - 18));
        assertRgbaNear(0x776053ff, icons.rgba(14, 79 - 26));

        var text = LogicDisplayPreview.evaluate(source("""
            draw clear 22 35 51
            draw translate 40 40
            draw rotate 0 0 25
            print "ABC\\n012"
            draw print 0 0 @center
            drawflush display1
            end
            """)).renderScreens().get(0);
        assertRgbaNear(0x999ea5ff, text.rgba(39, 79 - 45));
        assertRgbaNear(0x818891ff, text.rgba(45, 79 - 44));
    }

    private static void assertRgbaNear(int expected, int actual) {
        for (int shift = 0; shift < 32; shift += 8)
            assertEquals(expected >>> shift & 255, actual >>> shift & 255, 1);
    }

    @Test void fullSurfaceBlendingCanStayUniformUntilASpatialWriteOrRead() {
        var surface = new DisplaySurface(500, 500);
        var red = new double[]{199, 10, 25, 128};
        var blue = new double[]{40, 90, 150, 73};
        var rect = new double[]{510, 500, -510, -501};
        var empty = surface.snapshot();
        for (int i = 0; i < 500; i++) {
            surface.command("color", (i & 1) == 0 ? red : blue);
            surface.command("rect", rect);
        }
        assertFalse(surface.samePixels(empty));
        var full = surface.snapshot();
        assertEquals(0x7f2e52ff, full.image().rgba(312, 111));
        var copy = new DisplaySurface(500, 500);
        copy.drawSurface(surface, new double[]{250, 250, 0, 500, 0});
        assertEquals(0x7f2e52ff, copy.snapshot().image().rgba(0, 0));
        surface.command("clear", new double[]{0, 0, 0});
        surface.command("color", new double[]{255, 0, 0, 255});
        surface.command("rect", new double[]{1, 1, 3, 5});
        assertFalse(surface.samePixels(full));
        var modified = surface.snapshot().image();
        assertEquals(0xff0000ff, modified.rgba(1, 498));
        assertEquals(0x000000ff, modified.rgba(0, 0));
        assertEquals(0x7f2e52ff, full.image().rgba(1, 498));
        surface.command("clear", new double[]{86, 86, 102});
        assertTrue(surface.samePixels(empty));
        surface.command("rect", new double[]{450, 450, 5, 5});
        assertFalse(surface.samePixels(empty));
    }

    @Test void oversizedLayoutsStopBeforeUnpackingAnyProcessor() throws Exception {
        var tiles = new java.util.ArrayList<MschSchematic.Tile>();
        tiles.add(MschSchematic.tile("logic-display", 1, 1, null, 0, 0));
        // A bad first config would fail decoding if the limit ran after loading or during the loop.
        for (int i = 0; i < 513; i++)
            tiles.add(MschSchematic.tile("micro-processor", i % 30, 3 + i / 30, new byte[]{1}, 14, 0));
        var sample = MschSchematic.create(30, 21, Map.of(), tiles);
        var result = LogicDisplayPreview.evaluate(sample);
        assertEquals(DisplayPreview.Status.LIMIT_REACHED, result.status());
        assertTrue(result.renderScreens().isEmpty());
        var failure = assertThrows(RuntimeException.class, () -> LogicDisplayPreview.openPlayback(sample));
        assertEquals("Processor budget exceeded", failure.getMessage());
        tiles.removeLast();
        assertEquals(DisplayPreview.Status.UNSUPPORTED,
            LogicDisplayPreview.evaluate(MschSchematic.create(30, 21, Map.of(), tiles)).status());
    }

    @Test void cancellationAlsoStopsRasterCopiesAndGlyphs() {
        var surface = new DisplaySurface(500, 500);
        var source = new DisplaySurface(500, 500);
        var glyph = new Pixels(1, 1, new int[]{-1});
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () ->
                surface.drawSurface(source, new double[]{250, 250, 0, 500, 0}));
            assertThrows(CancellationException.class, () -> surface.glyph(glyph, 1, 1));
        } finally {
            Thread.interrupted();
        }
    }

    private static boolean painted(Pixels pixels, int start, int end) {
        for (int x = 0; x < 8; x++) for (int y = start; y < end; y++)
            if (pixels.rgba(x, pixels.height() - 1 - y) != 255) return true;
        return false;
    }

    private static MschSchematic source(String code) throws Exception {
        byte[] config = MschSchematic.writeLogicConfig(code, List.of(MschSchematic.logicLink("display1", 2, 2)));
        return MschSchematic.create(6, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, config, 14, 0)));
    }
}
