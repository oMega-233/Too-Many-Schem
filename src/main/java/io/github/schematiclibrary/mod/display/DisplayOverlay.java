package io.github.schematiclibrary.mod.display;

import arc.Core;
import io.github.schematiclibrary.mod.Dialogs;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.scene.Element;
import arc.scene.Scene;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.display.DisplayLayout;
import io.github.schematiclibrary.display.DisplayPlayback;
import io.github.schematiclibrary.display.DisplayPreview;
import io.github.schematiclibrary.display.LogicDisplayPreview;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CancellationException;
import java.util.function.IntFunction;
import mindustry.gen.Icon;
import mindustry.ui.Fonts;
import mindustry.graphics.Pal;

/** Read-only layer above a native SchematicImage or a detached, zoomable plan canvas. */
public final class DisplayOverlay extends Element {
    private static final Set<DisplayOverlay> customViews = new HashSet<>();
    private final Image base;
    private final MschSchematic source;
    private final PreviewCache request;
    private final ScreenTextures local = new ScreenTextures();
    private final boolean animate, freezeResult;
    private boolean frozen, disposed;
    private PreviewCache.Still last;
    private Playback playback;
    private DisplayPreview.Frame paused;
    private Set<Long> draftScreens;
    private String status = "";
    enum Badge { NONE, RENDERING, UNAVAILABLE, GIF }
    private Badge badge = Badge.NONE;

    public DisplayOverlay(SchematicInput input, Image base, boolean animate) {
        this(input == null ? null : input.schematic().orElse(null), base, animate, input, false);
    }

    /** Detached drafts and native-only cards have no saved revision to use as a cache key. */
    public static DisplayOverlay forLayout(MschSchematic input, Image base, boolean animate) {
        return new DisplayOverlay(input, base, animate, null, !animate);
    }

    private DisplayOverlay(MschSchematic source, Image base, boolean animate, SchematicInput revision, boolean freezeResult) {
        this.base = base;
        this.source = source != null && source.tiles.stream().anyMatch(tile -> DisplayLayout.BLOCKS.contains(tile.block)) ? source : null;
        this.animate = animate;
        this.freezeResult = freezeResult;
        this.request = new PreviewCache(revision);
        touchable = Touchable.disabled;
    }

    @Override public void draw() {
        if (base == null || source == null || disposed) return;
        // The grid remains visible through child dialogs. Keep painting its existing
        // stills, but don't start cold work behind a detail view.
        if (!frozen && !request.available()) {
            var top = Dialogs.top();
            if (top != null && !isDescendantOf(top)) return;
        }
        float tile = base.getImageWidth() / (source.width + 2f);
        float left = x + base.getImageX() + tile;
        float bottom = y + base.getImageY() + (base.getImageHeight() - source.height * tile) / 2f;
        drawAt(left, bottom, tile);
        if (width > 0 && height > 0) drawBadge(x, y, parentAlpha);
    }

    public void drawAt(float left, float bottom, float tileSize) {
        drawAt(left, bottom, tileSize, null, null);
    }

    public void drawAt(float left, float bottom, float tileSize, IntFunction<MschSchematic.Tile> current) {
        drawAt(left, bottom, tileSize, current, null);
    }

    /** Called once per edit. New members can change the outline even if no original ID moved. */
    public void updateTiles(Collection<MschSchematic.Tile> tiles) {
        if (!frozen || last == null) return;
        draftScreens = new HashSet<>();
        for (var tile : tiles) {
            if ("tile-logic-display".equals(tile.block)) draftScreens.add(ScreenGeometry.point(tile.x, tile.y));
        }
    }

    /** Origin is the lower-left corner of cell (0,0). Both mapping functions use source tile indices. */
    public void drawAt(float left, float bottom, float tileSize, IntFunction<MschSchematic.Tile> current,
                       IntFunction<Transform> turns) {
        drawAt(left, bottom, tileSize, current, turns, animate ? System.nanoTime() : 0);
    }

    /** Explicit time lets the playback and resource lifecycle run against a deterministic clock. */
    void drawAt(float left, float bottom, float tileSize, IntFunction<MschSchematic.Tile> current,
                IntFunction<Transform> turns, long now) {
        if (source == null || disposed) return;
        if (base == null || animate || freezeResult) customViews.add(this);
        var still = frozen ? last : request.poll(source, base == null || animate, freezeResult);
        if (still == null) {
            badge = Badge.RENDERING;
            return;
        }
        if (base == null && last != still) status = description(still.preview());
        if (base == null || freezeResult) last = still;
        // Consume the one-shot result even while the game is preparing the base thumbnail.
        if (freezeResult) frozen = true;
        if (base != null && (base.getDrawable() == null || tileSize <= 0)) return;
        if (still.frame() == null) {
            badge = still.preview().status() == DisplayPreview.Status.NO_DISPLAYS ? Badge.NONE : Badge.UNAVAILABLE;
            return;
        }
        if (!frozen && animate && still.preview().animated()) {
            if (playback == null) playback = new Playback(now);
            if (!playback.stopped) {
                playback.update(source, now);
                if (playback.stopped) local.dispose();
            }
        }
        if (!frozen) paused = null;
        var frame = playback == null ? paused : playback.frame;
        var textures = frame != null || frozen ? local : still.textures();
        if (base != null && !textures.admitCard(still.frame())) {
            badge = Badge.RENDERING;
            return;
        }
        badge = base != null && still.preview().animated() ? Badge.GIF : Badge.NONE;
        int savedColor = Draw.getColor().rgba8888();
        Draw.color(Color.white, base == null ? 1 : parentAlpha);
        textures.draw(frame == null ? still.frame() : frame, still.geometry(), source, left, bottom, tileSize, current, turns, draftScreens);
        Draw.color(savedColor);
    }

    Badge badge() {
        return disposed || frozen && last == null ? Badge.NONE : badge;
    }

    /** Anchor the status to the viewport, independent of the schematic's pan and zoom. */
    public void drawBadge(float left, float bottom, float alpha) {
        var mark = badge();
        if (mark == Badge.NONE) return;
        int savedColor = Draw.getColor().rgba8888();
        if (mark == Badge.UNAVAILABLE) {
            Draw.color(Pal.lightishGray, alpha);
            float size = Scl.scl(18);
            Draw.rect(Icon.eyeOff.getRegion(), left + Scl.scl(17), bottom + Scl.scl(17), size, size);
        } else {
            String label = mark == Badge.GIF ? "GIF" : chinese() ? "绘图中…" : "Rendering…";
            Draw.color(Pal.accent, alpha);
            Fonts.outline.draw(label, left + Scl.scl(8), bottom + Scl.scl(24), Draw.getColor(), 1f, false, Align.left);
        }
        Draw.color(savedColor);
    }

    private static boolean chinese() {
        return Core.bundle != null && Core.bundle.getLocale().getLanguage().equals("zh");
    }

    private static String description(DisplayPreview preview) {
        boolean zh = chinese();
        return switch (preview.status()) {
            case NO_DISPLAYS -> "";
            case STATIC -> zh ? "静态画面" : "Static image";
            case INITIAL_FRAME -> preview.animated() ? (zh ? "启动帧 · GIF" : "Startup frame · GIF")
                : (zh ? "启动帧" : "Startup frame");
            default -> (zh ? "无法预览显示屏" : "Display unavailable")
                + (preview.diagnostics().isEmpty() ? "" : " · " + preview.diagnostics().get(preview.diagnostics().size() - 1));
        };
    }

    public String status() { return status; }

    /** A real edit permanently invalidates requests on this view, including cold starts. */
    public void freeze() {
        frozen = true;
        pause();
    }

    private void pause() {
        request.detach();
        if (playback != null) {
            paused = playback.frame;
            playback.stop();
            playback = null;
        }
    }

    /** Pause requests while covered. Resuming a saved view starts a fresh timeline. */
    public void suspend() {
        // A child dialog can commit the first edit while the canvas is covered.
        // Keep the immutable frame for freeze(), but release playback and GL work.
        pause();
        local.dispose();
        customViews.remove(this);
    }

    @Override protected void setScene(Scene scene) {
        if (scene == null) suspend();
        super.setScene(scene);
    }

    public void dispose() {
        disposed = true;
        suspend();
        paused = null;
        draftScreens = null;
        last = null;
    }

    /** The host verified that only metadata changed. Keep the same shared GPU textures. */
    public static void retainPreview(SchematicInput previous, SchematicInput next) {
        PreviewCache.rekey(previous.id(), next.id());
    }

    public static void disposeAll() {
        for (var view : Set.copyOf(customViews)) view.dispose();
        PreviewCache.clear();
    }

    /** One worker task in flight, no movie buffer and no catch-up beyond six ticks. */
    private static final class Playback {
        private volatile DisplayPlayback timeline;
        private PreviewCache.Task<DisplayPreview.Frame> pending;
        private DisplayPreview.Frame frame;
        private long previous;
        private double due = 1;
        private boolean stopped;

        Playback(long now) { previous = now; }

        void update(MschSchematic source, long now) {
            due = Math.min(6, due + (now - previous) * 60e-9);
            previous = now;
            if (pending != null) {
                if (!pending.isDone()) return;
                try {
                    frame = pending.result();
                } catch (ExecutionException | CancellationException failed) {
                    stop();
                    timeline = null;
                    frame = null;
                    return;
                }
                pending = null;
            }
            int ticks = (int)due;
            if (ticks == 0) return;
            due -= ticks;
            pending = new PreviewCache.Task<>(true, () -> advance(source, ticks));
        }

        private DisplayPreview.Frame advance(MschSchematic source, int ticks) throws IOException {
            if (timeline == null) timeline = LogicDisplayPreview.openPlayback(source);
            return timeline.advance(ticks);
        }

        void stop() {
            stopped = true;
            if (pending != null) pending.stop();
            pending = null;
            if (timeline != null) timeline.close();
        }
    }
}
