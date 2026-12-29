package io.github.schematiclibrary.mod.display;

import arc.Core;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.display.DisplayPreview;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/** Only touched by the render thread. Never mutates the game's thumbnail or atlas. */
final class ScreenTextures {
    private static long frameId = Long.MIN_VALUE;
    private static int remaining;
    private TextureRegion[] regions;
    private DisplayPreview.Frame uploaded;

    /** Spread a burst of new thumbnails across frames. Always admit one large image. */
    boolean admitCard(DisplayPreview.Frame frame) {
        if (uploaded == frame) return true;
        long now = Core.graphics.getFrameId();
        if (now != frameId) {
            frameId = now;
            remaining = 512 * 1024;
        } else if (frame.bytes() > remaining) {
            return false;
        }
        remaining -= frame.bytes();
        return true;
    }

    private void upload(DisplayPreview.Frame frame, List<ScreenGeometry> geometry) {
        if (frame == uploaded) return;
        if (regions == null) regions = new TextureRegion[geometry.size()];
        for (int i = 0; i < regions.length; i++) {
            var group = geometry.get(i);
            int key = group.screen().tileIndex();
            var pixels = frame.screens().get(key);
            if (uploaded != null && pixels == uploaded.screens().get(key)) continue;
            var buffer = new Pixmap(pixels.width(), pixels.height());
            try {
                pixels.writeTo(buffer.pixels);
                group.mask(buffer.pixels);
                if (regions[i] == null) regions[i] = new TextureRegion(new Texture(buffer));
                else regions[i].texture.draw(buffer);
            } finally {
                buffer.dispose();
            }
        }
        uploaded = frame;
    }

    void draw(DisplayPreview.Frame frame, List<ScreenGeometry> geometry, MschSchematic source,
              float left, float bottom, float size, IntFunction<MschSchematic.Tile> current, IntFunction<Transform> turns,
              Set<Long> draftScreens) {
        upload(frame, geometry);
        float scale = size / 32f;
        for (int i = 0; i < regions.length; i++) {
            var group = geometry.get(i);
            var p = group.locate(source, current, turns, draftScreens);
            if (p == null) continue;
            var screen = group.screen();
            Draw.rect(regions[i], left + p.x() * size, bottom + p.y() * size,
                screen.width() * (p.mirrored() ? -scale : scale), screen.height() * scale, p.degrees());
        }
    }

    void dispose() {
        if (regions == null) return;
        Draw.flush();
        for (var region : regions) if (region != null) region.texture.dispose();
        regions = null;
        uploaded = null;
    }
}
