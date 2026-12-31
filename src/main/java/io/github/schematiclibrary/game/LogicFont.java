package io.github.schematiclibrary.game;

import io.github.schematiclibrary.display.Pixels;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/** Logic-font metrics and visible glyphs for worker-side text layout. */
public final class LogicFont {
    public record Glyph(Pixels image, int xOffset, int yOffset) { }
    private static final String root = "/mindustry/logic-font/";
    private static final Map<Character, Glyph> glyphs = new HashMap<>();
    private static final int advance, lineHeight;
    private static final float baseline;

    static {
        var metrics = new Properties();
        try (var input = LogicFont.class.getResourceAsStream(root + "metrics.properties")) {
            metrics.load(input);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load logic font", e);
        }
        advance = Integer.parseInt(metrics.getProperty("advance"));
        lineHeight = Integer.parseInt(metrics.getProperty("lineHeight"));
        baseline = Float.parseFloat(metrics.getProperty("baseline"));
        for (String hex : metrics.getProperty("glyphs").split(",")) {
            String key = "glyph." + hex + ".";
            if (!Boolean.parseBoolean(metrics.getProperty(key + "visible"))) continue;
            var image = Pixels.read(root + "glyphs/" + hex + ".rgba");
            glyphs.put((char)Integer.parseInt(hex, 16), new Glyph(image,
                Integer.parseInt(metrics.getProperty(key + "xOffset")),
                Integer.parseInt(metrics.getProperty(key + "yOffset"))));
        }
    }

    private LogicFont() { }

    public static int advance() { return advance; }
    public static int lineHeight() { return lineHeight; }
    public static float baseline() { return baseline; }
    public static Glyph glyph(char character) { return glyphs.get(character); }
}
