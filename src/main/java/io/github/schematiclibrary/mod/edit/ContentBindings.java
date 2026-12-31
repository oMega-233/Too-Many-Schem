package io.github.schematiclibrary.mod.edit;

import com.google.gson.JsonObject;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.ContentRef;
import io.github.mindustrysim.MschSchematic.TypedValue;
import io.github.schematiclibrary.schematic.ContentMappings;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.game.Schematic;
import mindustry.Vars;
import mindustry.ctype.ContentType;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Function;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Content IDs belong to a file. A newly introduced mapping must also cover existing references. */
public final class ContentBindings {
    private final Map<String, String> tags;
    private final Map<Integer, Map<Integer, String>> map;
    private final Function<ContentRef, String> installed;
    private boolean changed;

    /** The stock editor serializes the entire plan, including any partially decoded tiles. */
    public static boolean canEditMetadata(Schematic row, SchematicInput input) {
        return row != null && input.schematic()
            .filter(doc -> doc.tiles.size() == row.tiles.size && canEdit(doc)).isPresent();
    }

    /** Both the native pencil and the layout editor may rewrite every configuration. */
    public static boolean canEdit(MschSchematic source) {
        return !source.tags.containsKey("contentMap") || ContentMappings.allMapped(source,
            (ref, name) -> ref.type < ContentType.all.length && Vars.content.getByName(ContentType.all[ref.type], name) != null);
    }

    ContentBindings(SchematicDraft.State state, Function<ContentRef, String> installed) {
        this.tags = state.tags();
        this.installed = installed;
        map = contentMap(tags);
        // A gap in an explicit map is not a free ID. Allocating it would reconfigure an existing block.
        boolean explicit = tags.containsKey("contentMap");
        for (Piece piece : state.pieces()) {
            if (!ContentMappings.referencesMatch(piece.shape().name(), piece.config(), ref -> {
                if (explicit) return lookup(map, ref) != null;
                bind(ref.type, installed.apply(ref), ref.id);
                return true;
            })) throw new IllegalArgumentException("Incomplete content map / 内容映射不完整");
        }
    }

    private static Map<Integer, Map<Integer, String>> contentMap(Map<String, String> tags) {
        String raw = tags.get("contentMap");
        if (raw == null) return new LinkedHashMap<>();
        var parsed = MschSchematic.readContentMap(raw);
        if (parsed == null) throw new IllegalArgumentException("Invalid content map / 内容映射无效");
        return parsed;
    }

    // Undo can fork the mapping. The same numeric ID may now name a different item.
    static BiPredicate<ContentRef, ContentRef> comparison(SchematicDraft.State saved, SchematicDraft.State current) {
        if (Objects.equals(saved.tags().get("contentMap"), current.tags().get("contentMap"))) return (a, b) -> a.id == b.id;
        var before = names(saved);
        var after = names(current);
        return (a, b) -> {
            String left = before.apply(a), right = after.apply(b);
            return left == null ? right == null && a.id == b.id : left.equals(right);
        };
    }

    private static Function<ContentRef, String> names(SchematicDraft.State state) {
        if (!state.tags().containsKey("contentMap")) return NativeLayout::name;
        var map = contentMap(state.tags());
        return ref -> lookup(map, ref);
    }

    private static String lookup(Map<Integer, Map<Integer, String>> map, ContentRef ref) {
        return map.getOrDefault(ref.type, Map.of()).get(ref.id);
    }

    Map<String, String> tags() {
        if (!changed) return tags;
        var result = new LinkedHashMap<>(tags);
        var encoded = new JsonObject();
        map.forEach((type, names) -> {
            var section = new JsonObject();
            names.forEach((id, name) -> section.addProperty(name, id));
            encoded.add(type.toString(), section);
        });
        result.put("contentMap", encoded.toString());
        return result;
    }

    String name(ContentRef ref) {
        if (!tags.containsKey("contentMap")) return installed.apply(ref);
        String name = lookup(map, ref);
        if (name == null) throw new IllegalArgumentException("Missing content / 缺少内容 · " + ref);
        return name;
    }

    ContentRef bind(int type, String name, int preferred) {
        if (name == null) throw new IllegalArgumentException("Missing content / 缺少内容 · " + type + " / " + preferred);
        var section = map.computeIfAbsent(type, ignored -> new LinkedHashMap<>());
        for (var entry : section.entrySet()) {
            if (entry.getValue().equals(name)) return MschSchematic.contentRef(type, entry.getKey());
        }
        int id = preferred;
        if (section.containsKey(id)) {
            id = 0;
            while (section.containsKey(id)) id++;
        }
        if (id < 0 || id > Short.MAX_VALUE) throw new IllegalArgumentException("Invalid content ID · " + id);
        section.put(id, name);
        changed = true;
        return MschSchematic.contentRef(type, id);
    }

    List<Piece> importPieces(SchematicDraft.State source) {
        ContentBindings from = new ContentBindings(source, installed);
        return source.pieces().stream().map(p -> p.withConfig(p.type(), remap(p.config(),
            ref -> bind(ref.type, from.name(ref), ref.id)))).collect(immutableList());
    }

    private static Object remap(Object value, Function<ContentRef, ContentRef> bind) {
        if (value instanceof ContentRef ref) return bind.apply(ref);
        if (value != null && value.getClass() == Object[].class) {
            Object[] array = ((Object[]) value).clone();
            for (int i = 0; i < array.length; i++) {
                TypedValue typed = (TypedValue) array[i];
                if (typed.value instanceof ContentRef ref) array[i] = MschSchematic.typedValue(typed.type, bind.apply(ref));
            }
            return array;
        }
        return value;
    }
}
