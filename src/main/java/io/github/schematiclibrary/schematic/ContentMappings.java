package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.ContentRef;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Check actual uses, including integer block configurations and nested TypeIO references. */
public final class ContentMappings {
    private ContentMappings() {}

    public static boolean allMapped(MschSchematic schematic, BiPredicate<ContentRef, String> accepts) {
        if (!schematic.hasValidContentMap()) return false;
        Predicate<ContentRef> resolved = ref -> {
            String name = schematic.contentName(ref);
            return name != null && accepts.test(ref, name);
        };
        for (var tile : schematic.tiles) {
            if (!referencesMatch(tile.block, tile.config, resolved)) return false;
        }
        return true;
    }

    public static boolean referencesMatch(String block, Object config, Predicate<ContentRef> accepts) {
        if (config instanceof Integer id) {
            var definition = BlockCatalog.loadDefault().find(block).orElse(null);
            int type = definition == null ? -1 : definition.configKind().integerContentType();
            return type < 0 || accepts.test(MschSchematic.contentRef(type, id));
        }
        return matches(config, accepts);
    }

    private static boolean matches(Object value, Predicate<ContentRef> accepts) {
        if (value instanceof ContentRef ref) return accepts.test(ref);
        if (value instanceof MschSchematic.TypedValue typed) return matches(typed.value, accepts);
        if (value instanceof Object[] array) {
            for (var item : array) if (!matches(item, accepts)) return false;
        }
        return true;
    }
}
