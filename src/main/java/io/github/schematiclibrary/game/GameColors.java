package io.github.schematiclibrary.game;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;

/** Named colours known to the game client, as packed RGBA8888 values. */
public final class GameColors {
    private static final Map<String, Long> NAMED = named();

    private GameColors() { }

    /** Looks up a name exactly as Arc {@code Colors.get} does; names are case-sensitive. */
    public static OptionalLong rgba(String name) {
        Long value = NAMED.get(name);
        return value == null ? OptionalLong.empty() : OptionalLong.of(value);
    }

    private static Map<String, Long> named() {
        // Arc Colors.reset() at archash 68a04fab6e, plus Mindustry UI.loadColors().
        Map<String, Long> colors = new HashMap<>();
        add(colors, "CLEAR", 0x00000000L);
        add(colors, "BLACK", 0x000000ffL);
        add(colors, "WHITE", 0xffffffffL);
        add(colors, "LIGHT_GRAY", 0xbfbfbfffL);
        add(colors, "GRAY", 0x7f7f7fffL);
        add(colors, "DARK_GRAY", 0x3f3f3fffL);
        add(colors, "LIGHT_GREY", 0xbfbfbfffL);
        add(colors, "GREY", 0x7f7f7fffL);
        add(colors, "DARK_GREY", 0x3f3f3fffL);
        add(colors, "BLUE", 0x4169e1ffL);
        add(colors, "NAVY", 0x00007fffL);
        add(colors, "ROYAL", 0x4169e1ffL);
        add(colors, "SLATE", 0x708090ffL);
        add(colors, "SKY", 0x87ceebffL);
        add(colors, "CYAN", 0x00ffffffL);
        add(colors, "TEAL", 0x007f7fffL);
        add(colors, "GREEN", 0x38d667ffL);
        add(colors, "ACID", 0x7fff00ffL);
        add(colors, "LIME", 0x32cd32ffL);
        add(colors, "FOREST", 0x228b22ffL);
        add(colors, "OLIVE", 0x6b8e23ffL);
        add(colors, "YELLOW", 0xffff00ffL);
        add(colors, "GOLD", 0xffd700ffL);
        add(colors, "GOLDENROD", 0xdaa520ffL);
        add(colors, "ORANGE", 0xffa500ffL);
        add(colors, "BROWN", 0x8b4513ffL);
        add(colors, "TAN", 0xd2b48cffL);
        add(colors, "BRICK", 0xb22222ffL);
        add(colors, "RED", 0xe55454ffL);
        add(colors, "SCARLET", 0xff341cffL);
        add(colors, "CRIMSON", 0xdc143cffL);
        add(colors, "CORAL", 0xff7f50ffL);
        add(colors, "SALMON", 0xfa8072ffL);
        add(colors, "PINK", 0xff69b4ffL);
        add(colors, "MAGENTA", 0xff00ffffL);
        add(colors, "PURPLE", 0xa020f0ffL);
        add(colors, "VIOLET", 0xee82eeffL);
        add(colors, "MAROON", 0xb03060ffL);
        colors.put("accent", 0xffd37fffL);
        colors.put("unlaunched", 0x8982edffL);
        colors.put("highlight", 0xffe0a5ffL);
        colors.put("stat", 0xffd37fffL);
        colors.put("negstat", 0xe55454ffL);
        return Map.copyOf(colors);
    }

    private static void add(Map<String, Long> colors, String name, long rgba) {
        colors.put(name, rgba);
        colors.put(name.toLowerCase(Locale.ROOT).replace("_", ""), rgba);
    }
}
