package io.github.schematiclibrary.mod.inspect;

import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.TextureRegion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InspectionTest {
    @Test void linkNamesCenterOverTheSameBuildingRegardlessOfTextWidth() {
        // Use Arc's glyph alignment without a graphics context or a texture upload.
        var font = new Font(new Font.FontData(), new TextureRegion(), false) {
            float center;
            @Override public GlyphLayout draw(CharSequence text, float x, float y, float width, int align, boolean wrap) {
                var layout = new GlyphLayout(this, text, getColor(), width, align, wrap);
                center = x + layout.runs.first().x + layout.width / 2f;
                return layout;
            }
        };
        var glyph = new Font.Glyph();
        glyph.width = glyph.xadvance = 12;
        font.data.missingGlyph = glyph;
        for (String name : new String[]{"reactor1", "reactor10"}) {
            Inspection.drawLinkName(font, name, 189.5f, 446, 86);
            assertEquals(189.5f, font.center, .01f, name);
        }
    }
}
