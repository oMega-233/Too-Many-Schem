package io.github.schematiclibrary.mod.display;

import arc.Application;
import arc.Core;
import arc.Graphics;
import arc.graphics.GL20;
import arc.graphics.Texture;
import arc.graphics.g2d.Batch;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.TextureRegion;
import arc.mock.MockApplication;
import arc.mock.MockGL20;
import arc.mock.MockGraphics;
import arc.scene.Scene;
import arc.scene.style.BaseDrawable;
import arc.scene.ui.Dialog;
import arc.scene.ui.Image;
import arc.util.Scaling;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.display.LogicDisplayPreview;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class DisplayOverlayTest {
    private final Application app = Core.app;
    private final Scene scene = Core.scene;
    private final Graphics graphics = Core.graphics;
    private final GL20 previousGl = Core.gl, previousGl20 = Core.gl20;
    private final Batch previousBatch = Core.batch;
    private final CaptureGL gl = new CaptureGL();
    private final CaptureBatch batch = new CaptureBatch();

    @BeforeEach void installRenderer() {
        Core.app = new MockApplication();
        Core.graphics = new MockGraphics();
        Core.gl = Core.gl20 = gl;
        Core.batch = batch;
        Core.scene = new Scene();
    }

    @AfterEach void restoreRenderer() {
        DisplayOverlay.disposeAll();
        Core.scene = scene;
        Core.batch = previousBatch;
        Core.gl = previousGl;
        Core.gl20 = previousGl20;
        Core.graphics = graphics;
        Core.app = app;
    }

    @Test void sharedStillsFreezeDetachAndDisposeOnTheUiThread() throws Exception {
        var layout = source();
        var input = SchematicInput.read(MschSchematic.write(layout), null);
        var first = new DisplayOverlay(input, null, false);
        var second = new DisplayOverlay(input, null, false);
        first.drawAt(10, 20, 32);
        drainWorker();
        first.drawAt(10, 20, 32);
        assertEquals(1, gl.uploads);
        assertEquals(0x000000ff, gl.topLeft);
        assertEquals(0xff0000ff, gl.bottomLeft);
        assertEquals(50f, batch.left);
        assertEquals(60f, batch.bottom);
        assertEquals(80f, batch.width);
        second.drawAt(20, 40, 16);
        assertEquals(1, gl.uploads);
        assertEquals(40f, batch.width);
        var drawable = new BaseDrawable();
        drawable.setMinWidth((layout.width + 2) * 32f);
        drawable.setMinHeight((layout.height + 2) * 32f);
        var base = new Image(drawable, Scaling.fit);
        base.setBounds(10, 20, 220, 220);
        base.validate();
        var card = new DisplayOverlay(input, base, false);
        card.setBounds(10, 20, 220, 220);
        card.draw();
        assertEquals(55f, batch.left);
        assertEquals(95f, batch.bottom, "fit adds 30 pixels vertically to a 9 by 6 card");
        assertEquals(50f, batch.width);
        assertEquals(1, gl.uploads);
        card.dispose();
        first.dispose();
        assertEquals(0, gl.deletions, "the second view still owns a subscription to shared pixels");
        second.suspend();
        second.freeze();
        second.drawAt(0, 0, 32, i -> MschSchematic.tile("logic-display", 4, 4, null, 0, 0));
        assertEquals(104f, batch.left);
        int draws = batch.draws;
        second.drawAt(0, 0, 32, i -> null);
        assertEquals(draws, batch.draws);
        second.dispose();

        var manual = DisplayOverlay.forLayout(layout, null, false);
        manual.drawAt(0, 0, 32);
        drainWorker();
        manual.drawAt(0, 0, 32);
        manual.suspend();
        PreviewCache.clear();
        int beforePan = batch.draws;
        manual.drawAt(8, 8, 32);
        assertEquals(beforePan + 1, batch.draws, "a requested draft still stays frozen after cache eviction");
        manual.dispose();
        draws = batch.draws;

        var blocked = new CountDownLatch(1);
        var barriers = barriers(blocked, true);
        var cold = DisplayOverlay.forLayout(layout, null, true);
        try {
            cold.drawAt(0, 0, 32);
            cold.freeze();
        } finally {
            blocked.countDown();
        }
        for (var barrier : barriers) assertTrue(barrier.get(5, TimeUnit.SECONDS));
        drainWorker();
        cold.drawAt(0, 0, 32);
        assertEquals(draws, batch.draws, "an edit supersedes a pending evaluation");
        cold.dispose();
        DisplayOverlay.disposeAll();
        assertEquals(gl.uploads, gl.deletions);
    }

    @Test void pendingPreviewEndsOnSuccessFailureOrEdit() throws Exception {
        var blocked = new CountDownLatch(1);
        var workers = barriers(blocked, true);
        var drawing = DisplayOverlay.forLayout(source(), null, true);
        var edited = DisplayOverlay.forLayout(source(), null, true);
        var invalid = DisplayOverlay.forLayout(MschSchematic.create(6, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, new byte[]{1}, 14, 0))), null, false);
        try {
            for (var view : List.of(drawing, edited, invalid)) {
                view.drawAt(0, 0, 32);
                assertEquals(DisplayOverlay.Badge.RENDERING, view.badge());
            }
            edited.freeze();
            assertEquals(DisplayOverlay.Badge.NONE, edited.badge());
        } finally {
            blocked.countDown();
        }
        for (var worker : workers) assertTrue(worker.get(5, TimeUnit.SECONDS));
        drainWorker();
        for (var view : List.of(drawing, edited, invalid)) view.drawAt(0, 0, 32);
        assertEquals(DisplayOverlay.Badge.NONE, drawing.badge());
        assertEquals(DisplayOverlay.Badge.NONE, edited.badge());
        assertEquals(DisplayOverlay.Badge.UNAVAILABLE, invalid.badge());
        assertFalse(invalid.status().isEmpty());
    }

    @Test void staggeredWritersCopyLivePixelsAndUploadOnlyTheScreensThatChanged() throws Exception {
        var writer = MschSchematic.writeLogicConfig("""
            draw clear 255 0 0
            drawflush display1
            wait 0.1
            draw clear 0 0 255
            drawflush display1
            wait 0.1
            end
            """, List.of(MschSchematic.logicLink("display1", 2, 2)));
        var copier = MschSchematic.writeLogicConfig("""
            wait 0.05
            draw image 40 40 display1 80 0 0
            drawflush display2
            wait 0.05
            end
            """, List.of(MschSchematic.logicLink("display1", -2, 2), MschSchematic.logicLink("display2", 2, 2)));
        var source = MschSchematic.create(9, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("logic-display", 6, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, writer, 14, 0),
            MschSchematic.tile("micro-processor", 4, 0, copier, 14, 0)));
        var still = PreviewCache.Still.evaluate(source);
        assertTrue(still.preview().animated());
        assertEquals(4, still.frame().tick());
        int red = 0xff0000ff, blue = 0x0000ffff;
        assertEquals(red, still.frame().screens().get(1).rgba(40, 40));

        // Advance, last flush tick, first screen and second screen from the desktop timeline.
        int[][] samples = {
            {1, 0, red, 0x565666ff}, {3, 3, red, red}, {4, 7, blue, red}, {6, 10, blue, blue},
            {1, 10, blue, blue}, {3, 17, red, red}, {4, 21, blue, red}, {6, 24, blue, blue},
            {6, 31, red, red}, {6, 38, blue, blue}
        };
        var textures = new ScreenTextures();
        try (var player = LogicDisplayPreview.openPlayback(source)) {
            for (int[] row : samples) {
                var frame = player.advance(row[0]);
                assertEquals(row[1], frame.tick());
                assertEquals(row[2], frame.screens().get(0).rgba(40, 40));
                assertEquals(row[3], frame.screens().get(1).rgba(40, 40));
                textures.draw(frame, still.geometry(), source, 0, 0, 32, null, null, null);
            }
            assertEquals(red, still.frame().screens().get(1).rgba(40, 40));
            assertEquals(2, gl.uploads);
            assertEquals(11, gl.updates);
        } finally {
            textures.dispose();
        }
        assertEquals(2, gl.deletions);
    }

    @Test void lateUnsupportedInstructionDropsPlaybackResourcesAndKeepsTheStartupStill() throws Exception {
        var config = MschSchematic.writeLogicConfig("""
            draw clear 255 0 0
            drawflush display1
            wait 0.1
            draw clear 0 0 255
            drawflush display1
            wait 0.1
            sensor x display1 @operations
            end
            """, List.of(MschSchematic.logicLink("display1", 2, 2)));
        var layout = MschSchematic.create(6, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, config, 14, 0)));
        var overlay = DisplayOverlay.forLayout(layout, null, true);
        overlay.drawAt(0, 0, 32, null, null, 0);
        drainWorker();
        for (long now = 0; now <= 300_000_000; now += 100_000_000) {
            overlay.drawAt(0, 0, 32, null, null, now);
            drainWorker();
            overlay.drawAt(0, 0, 32, null, null, now);
        }
        assertEquals(2, gl.uploads, "the shared still and the private animation texture");
        assertEquals(1, gl.updates, "the animation reached the blue frame before it stopped");
        assertEquals(1, gl.deletions, "the animation texture can be released before closing details");
        assertEquals(1, batch.lastHandle, "the same cached still is visible again");
        overlay.dispose();
        DisplayOverlay.disposeAll();
        assertEquals(gl.uploads, gl.deletions);
    }

    @Test void metadataChangeKeepsTheDisplayedPixelsAndAnAlreadyOpenDetail() throws Exception {
        var layout = source();
        var input = SchematicInput.read(MschSchematic.write(layout), null);
        var tagged = SchematicInput.read(MschSchematic.write(MschSchematic.create(layout.width, layout.height,
            Map.of("labels", "[Art]"), layout.tiles)), null);
        var detail = new DisplayOverlay(input, null, false);
        detail.drawAt(0, 0, 32);
        drainWorker();
        // A fast worker can finish during the first poll. Count draws from the ready frame.
        batch.draws = 0;
        detail.drawAt(0, 0, 32);
        assertEquals(1, gl.uploads);
        var drawable = new BaseDrawable();
        drawable.setMinWidth(1);
        drawable.setMinHeight(1);
        var base = new Image(drawable, Scaling.fit);
        base.setBounds(0, 0, 128, 128);
        base.validate();
        var card = new DisplayOverlay(input, base, false);
        card.draw();
        var style = new Dialog.DialogStyle();
        style.titleFont = new Font(new Font.FontData(), new TextureRegion(), false);
        var dialog = new Dialog("", style);
        Core.scene.add(dialog);
        card.draw();
        assertEquals(3, batch.draws, "a covered card still draws through the dialog");
        DisplayOverlay.retainPreview(input, tagged);
        card.dispose();
        var next = new DisplayOverlay(tagged, base, false);
        next.draw();
        assertEquals(4, batch.draws, "a replacement card can draw before the dialog closes");
        dialog.remove();
        next.draw();
        detail.drawAt(0, 0, 32);
        assertEquals(6, batch.draws);
        assertEquals(1, gl.uploads);
        detail.dispose();
        next.dispose();
    }

    @Test void visibleCardStartsBeforeItsNativeTextureAndUsesLowPriorityWorkers() throws Exception {
        var input = SchematicInput.read(MschSchematic.write(source()), null);
        var drawable = new BaseDrawable();
        drawable.setMinWidth(1);
        drawable.setMinHeight(1);
        var base = new Image(drawable, Scaling.fit);
        var card = new DisplayOverlay(input, base, false);
        card.draw();
        drainWorker();
        assertEquals(Thread.MIN_PRIORITY, new PreviewCache.Task<>(false, () -> Thread.currentThread().getPriority()).get());
        assertEquals(0, gl.uploads);
        base.setBounds(0, 0, 128, 128);
        base.validate();
        card.draw();
        assertEquals(1, gl.uploads, "ready while the native thumbnail was loading");
        card.dispose();
    }

    @Test void nativeOnlyCardRetainsItsFirstStillWhileWaitingForTheBaseImage() throws Exception {
        var drawable = new BaseDrawable();
        drawable.setMinWidth(1);
        drawable.setMinHeight(1);
        var base = new Image(drawable, Scaling.fit);
        var card = DisplayOverlay.forLayout(source(), base, false);
        card.draw();
        drainWorker();
        var resume = new CountDownLatch(1);
        var blocked = barriers(resume, true);
        try {
            card.draw();
            card.draw();
            assertEquals(0, gl.uploads);
            base.setBounds(0, 0, 128, 128);
            base.validate();
            card.draw();
            assertEquals(1, gl.uploads, "show the completed still without waiting for another task");
        } finally {
            resume.countDown();
            card.dispose();
        }
        for (var task : blocked) assertTrue(task.get(5, TimeUnit.SECONDS));
        assertEquals(gl.uploads, gl.deletions);
    }

    @Test void thumbnailUploadBudgetResetsOnTheNextFrame() throws Exception {
        var frame = PreviewCache.Still.evaluate(source()).frame();
        var clock = (MockGraphics)Core.graphics;
        clock.incrementFrameId();
        for (int i = 0; i < 20; i++) assertTrue(new ScreenTextures().admitCard(frame));
        assertFalse(new ScreenTextures().admitCard(frame));
        clock.incrementFrameId();
        assertTrue(new ScreenTextures().admitCard(frame));
    }

    @Test void visibleStillsStayPinnedUntilTheirViewLeavesTheScene() throws Exception {
        var source = source();
        var requests = new ArrayList<PreviewCache>();
        for (int i = 0; i < 257; i++) {
            var request = new PreviewCache(null);
            request.poll(source, true, false);
            requests.add(request);
        }
        drainWorker();
        var first = requests.getFirst().poll(source, true, false);
        assertNotNull(first);
        for (var request : requests) assertNotNull(request.poll(source, true, false));
        assertSame(first, requests.getFirst().poll(source, true, false));
        requests.getFirst().detach();
        assertNotSame(first, requests.getFirst().poll(source, true, false));
        requests.forEach(PreviewCache::detach);
    }

    @Test void detailUsesASpareWorkerOrTakesPriorityOverQueuedCards() throws Exception {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var busy = new PreviewCache.Task<>(false, () -> {
            started.countDown();
            return resume.await(5, TimeUnit.SECONDS);
        });
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            if (PreviewCache.WORKERS == 1) {
                // With one worker a running card must finish, but a waiting card must yield to details.
                var order = new java.util.concurrent.atomic.AtomicInteger();
                var card = new PreviewCache.Task<>(false, order::incrementAndGet);
                var detail = new PreviewCache.Task<>(true, order::incrementAndGet);
                resume.countDown();
                assertEquals(1, detail.get(2, TimeUnit.SECONDS));
                assertEquals(2, card.get(2, TimeUnit.SECONDS));
            } else {
                assertEquals(42, new PreviewCache.Task<>(true, () -> 42).get(2, TimeUnit.SECONDS));
            }
        } finally {
            resume.countDown();
            busy.stop();
        }
    }

    private static List<PreviewCache.Task<Boolean>> barriers(CountDownLatch resume, boolean priority) {
        var tasks = new ArrayList<PreviewCache.Task<Boolean>>();
        for (int i = 0; i < PreviewCache.WORKERS; i++) {
            tasks.add(new PreviewCache.Task<>(priority, () -> {
                if (!priority) resume.countDown();
                return resume.await(5, TimeUnit.SECONDS);
            }));
        }
        return tasks;
    }

    private static void drainWorker() throws Exception {
        for (var barrier : barriers(new CountDownLatch(PreviewCache.WORKERS), false))
            assertTrue(barrier.get(5, TimeUnit.SECONDS));
    }

    private static MschSchematic source() throws Exception {
        var code = "draw clear 0 0 0\ndraw color 255 0 0 255\ndraw rect 0 0 10 10\ndrawflush display1\nend";
        var config = MschSchematic.writeLogicConfig(code, List.of(MschSchematic.logicLink("display1", 2, 2)));
        return MschSchematic.create(9, 6, Map.of(), List.of(
            MschSchematic.tile("logic-display", 2, 2, null, 0, 0),
            MschSchematic.tile("micro-processor", 0, 0, config, 14, 0)));
    }

    private static final class CaptureGL extends MockGL20 {
        final Thread renderThread = Thread.currentThread();
        int uploads, updates, deletions, topLeft, bottomLeft;

        @Override public int glGenTexture() { return uploads + 1; }
        @Override public void glDeleteTexture(int handle) {
            assertSame(renderThread, Thread.currentThread());
            deletions++;
        }
        @Override public void glTexSubImage2D(int target, int level, int x, int y, int width, int height,
                                              int format, int type, Buffer buffer) {
            assertSame(renderThread, Thread.currentThread());
            updates++;
        }
        @Override public void glTexImage2D(int target, int level, int internal, int width, int height,
                                           int border, int format, int type, Buffer buffer) {
            assertSame(renderThread, Thread.currentThread());
            uploads++;
            var bytes = ((ByteBuffer)buffer).duplicate().order(ByteOrder.BIG_ENDIAN);
            topLeft = bytes.getInt(0);
            bottomLeft = bytes.getInt(4 * width * (height - 1));
        }
    }

    private static final class CaptureBatch extends Batch {
        int draws, lastHandle;
        float left, bottom, width;
        @Override protected void draw(Texture texture, float[] data, int offset, int count) { fail(); }
        @Override protected void draw(TextureRegion region, float x, float y, float ox, float oy,
                                      float width, float height, float rotation) {
            draws++;
            lastHandle = region.texture.getTextureObjectHandle();
            left = x;
            bottom = y;
            this.width = width;
        }
        @Override protected void flush() { }
    }
}
