package io.github.schematiclibrary.mod.inspect;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.GlyphLayout;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import arc.util.pooling.Pools;
import mindustry.Vars;
import mindustry.core.UI;
import mindustry.ui.Fonts;

/** MessageBuild.drawSelect in canvas coordinates, without creating a world building. */
final class MessageHover {
    static void draw(Object config, float x, float y, float tileSize) {
        if (Vars.renderer.pixelate) return;
        String text = config instanceof String message && !message.isEmpty()
            ? UI.formatIcons(message) : "[lightgray]" + Core.bundle.get("empty");

        float unit = tileSize / Vars.tilesize;
        var font = Fonts.outline;
        float oldX = font.getScaleX(), oldY = font.getScaleY();
        boolean integer = font.usesIntegerPositions();
        var layout = Pools.obtain(GlyphLayout.class, GlyphLayout::new);
        try {
            font.setUseIntegerPositions(false);
            font.getData().setScale(unit / (4f * Scl.scl(1f)));
            layout.setText(font, text, Color.white, 90f * unit, Align.left, true);
            float top = y - tileSize / 2f - unit;
            Draw.color(0f, 0f, 0f, .2f);
            Fill.rect(x, top - layout.height / 2f, layout.width + 2f * unit, layout.height + 2f * unit);
            Draw.color();
            font.draw(layout, x - layout.width / 2f, top);
        } finally {
            font.getData().setScale(oldX, oldY);
            font.setUseIntegerPositions(integer);
            Pools.free(layout);
        }
    }
}
