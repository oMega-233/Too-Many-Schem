package io.github.schematiclibrary.game;

import io.github.schematiclibrary.display.Pixels;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/** Resolve bundled icon textures by internal content name without accessing the atlas. */
public final class GameContentIcons {
    private record Icon(int code, String path) { }
    private static final Map<String, Icon> icons = new HashMap<>();
    private static final Map<String, Pixels> images = new ConcurrentHashMap<>();

    static {
        var props = new Properties();
        try (var input = GameContentIcons.class.getResourceAsStream("/mindustry/icons/icons.properties")) {
            props.load(input);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load icon names", e);
        }
        for (String key : props.stringPropertyNames()) {
            String value = props.getProperty(key);
            int split = value.indexOf('|');
            if (split < 0) continue;
            String path = "/mindustry/icons/ui/" + value.substring(split + 1) + ".rgba";
            if (GameContentIcons.class.getResource(path) != null)
                icons.put(value.substring(0, split), new Icon(Integer.parseInt(key), path));
        }
        icons.put("alphachan", icons.get("alphaaaa"));
    }

    private GameContentIcons() { }

    public static Integer codePoint(String name) {
        var icon = icons.get(name.startsWith("@") ? name.substring(1) : name);
        return icon == null ? null : icon.code;
    }

    public static Pixels image(String name) {
        var icon = icons.get(name.startsWith("@") ? name.substring(1) : name);
        return icon == null ? null : images.computeIfAbsent(icon.path, Pixels::read);
    }
}
