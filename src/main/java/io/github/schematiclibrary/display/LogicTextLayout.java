package io.github.schematiclibrary.display;

import io.github.schematiclibrary.game.LogicFont;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Native draw-print alignment and glyph placement, independent of execution and raster state. */
final class LogicTextLayout {
    private LogicTextLayout() { }

    record Glyph(LogicFont.Glyph source, double x, double y) { }

    static List<Glyph> layout(String text, int x, int y, int align, int availableCommands) {
        String[] lines = text.split("\n", -1);
        int width = Arrays.stream(lines).mapToInt(String::length).max().orElse(0) * LogicFont.advance();
        int height = lines.length * LogicFont.lineHeight();
        double horizontal = (((align & 8) != 0 ? -1 : 0) + 1 + ((align & 16) != 0 ? 1 : 0)) / 2d;
        double vertical = (((align & 4) != 0 ? -1 : 0) + 1 + ((align & 2) != 0 ? 1 : 0)) / 2d;
        int xOffset = -(int)(width * horizontal);
        int yOffset = -(int)(height * vertical) + (lines.length - 1) * LogicFont.lineHeight();
        var result = new ArrayList<Glyph>();
        for (int line = 0; line < lines.length; line++) {
            String content = lines[line];
            for (int index = 0; index < content.length() && result.size() < availableCommands; index++) {
                var glyph = LogicFont.glyph(content.charAt(index));
                if (glyph == null) continue;
                int commandX = coordinate(x + xOffset + index * LogicFont.advance());
                int commandY = coordinate(y + yOffset - line * LogicFont.lineHeight());
                result.add(new Glyph(glyph, commandX + glyph.xOffset(),
                    commandY + glyph.yOffset() + LogicFont.baseline()));
            }
        }
        return result;
    }

    private static int coordinate(int value) {
        return DisplaySurface.unpackSign(DisplaySurface.packSign(value));
    }
}
