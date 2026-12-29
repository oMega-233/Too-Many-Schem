package io.github.schematiclibrary.schematic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Stable structural facts for vanilla Mindustry v8 blocks. */
public final class BlockCatalog {
    public enum Category {
        FACTORY,
        POWER_STORAGE,
        LOGISTICS,
        UNLOADERS,
        FLUIDS,
        PUMPS,
        STORAGE,
        INFORMATION,
        ALWAYS_KEEP,
        UNCLASSIFIED
    }

    public enum OrientationRule {
        NO_ROTATION,
        ROTATABLE,
        ROTATABLE_INVERT_FLIP,
        UNKNOWN
    }

    public enum ConfigKind {
        NONE,
        ITEM_CONTENT,
        LIQUID_CONTENT,
        UNIT_CONTENT,
        RELATIVE_POINT,
        RELATIVE_POINT_ARRAY,
        POWER_LINKS,
        ABSOLUTE_POINT,
        TEXT,
        LOGIC_PROGRAM,
        BOOLEAN,
        INTEGER,
        CONTENT_REFERENCE,
        OTHER,
        UNKNOWN;

        public int integerContentType() {
            return switch (this) {
                case ITEM_CONTENT -> 0;
                case LIQUID_CONTENT -> 4;
                case UNIT_CONTENT -> 6;
                default -> -1;
            };
        }
    }

    public enum BridgeFamily {
        NONE,
        ITEM,
        DIRECTIONAL,
        MASS_DRIVER
    }

    public enum BridgeLinkMode {
        NONE,
        EXPLICIT_RELATIVE_POINT,
        AUTOMATIC_DIRECTION,
        ALWAYS_IGNORED
    }

    public enum ClassificationStatus {
        CONFIRMED,
        UNCLASSIFIED
    }

    public record BridgeInfo(
        BridgeFamily family,
        BridgeLinkMode linkMode,
        int maxRange,
        boolean sameBlockOnly,
        boolean axisAligned
    ) {
        public static BridgeInfo none() {
            return new BridgeInfo(BridgeFamily.NONE, BridgeLinkMode.NONE, 0, false, false);
        }
    }

    /**
     * The doubled center offsets are half-tile units from the schematic tile
     * anchor to the geometric center of the occupied square.
     */
    public record Block(
        String name,
        int size,
        int centerOffsetX2,
        int centerOffsetY2,
        Category category,
        OrientationRule orientationRule,
        ConfigKind configKind,
        BridgeInfo bridgeInfo,
        float logicRange,
        boolean privileged,
        boolean hasItems,
        boolean hasLiquids,
        ClassificationStatus classificationStatus,
        String sourceClass,
        String classificationNote,
        boolean placeablePlayer,
        String buildVisibility,
        List<String> configurationTypes
    ) {
        public Block {
            configurationTypes = List.copyOf(configurationTypes);
        }

        public boolean rotatable() {
            return orientationRule == OrientationRule.ROTATABLE
                || orientationRule == OrientationRule.ROTATABLE_INVERT_FLIP;
        }

        public boolean invertFlip() {
            return orientationRule == OrientationRule.ROTATABLE_INVERT_FLIP;
        }
    }

    private static final String RESOURCE = "/catalog/blocks-v8.json";

    private final int schemaVersion;
    private final String sourceCommit;
    private final Map<String, Block> blocks;
    private final Map<Integer, List<String>> contentNamesById;

    private BlockCatalog(int schemaVersion, String sourceCommit, Map<String, Block> blocks,
                         Map<Integer, List<String>> contentNamesById) {
        this.schemaVersion = schemaVersion;
        this.sourceCommit = sourceCommit;
        this.blocks = Collections.unmodifiableMap(new LinkedHashMap<>(blocks));
        this.contentNamesById = Map.copyOf(contentNamesById);
    }

    private static class DefaultCatalog {
        static final BlockCatalog INSTANCE = readDefault();
    }

    public static BlockCatalog loadDefault() { return DefaultCatalog.INSTANCE; }

    private static BlockCatalog readDefault() {
        try (InputStream stream = BlockCatalog.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing block catalog resource " + RESOURCE);
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            int schemaVersion = root.get("schemaVersion").getAsInt();
            String sourceCommit = root.get("sourceCommit").getAsString();
            Map<Integer, List<String>> contentNamesById = new LinkedHashMap<>();
            root.getAsJsonObject("contentNamesById").entrySet().forEach(entry -> {
                List<String> names = new ArrayList<>();
                entry.getValue().getAsJsonArray().forEach(value -> names.add(value.getAsString()));
                contentNamesById.put(Integer.parseInt(entry.getKey()), List.copyOf(names));
            });
            JsonArray entries = root.getAsJsonArray("blocks");
            Map<String, Block> blocks = new LinkedHashMap<>();
            for (JsonElement entry : entries) {
                Block block = parseBlock(entry.getAsJsonObject());
                if (blocks.putIfAbsent(block.name(), block) != null) {
                    throw new IllegalStateException("Duplicate block catalog entry " + block.name());
                }
            }
            return new BlockCatalog(schemaVersion, sourceCommit, blocks, contentNamesById);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read block catalog resource " + RESOURCE, error);
        }
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public String sourceCommit() {
        return sourceCommit;
    }

    public Optional<Block> find(String name) {
        return Optional.ofNullable(blocks.get(name));
    }

    public Block require(String name) {
        Block result = blocks.get(name);
        if (result == null) {
            throw new IllegalArgumentException("Block is not in the vanilla catalog: " + name);
        }
        return result;
    }

    public Collection<Block> all() {
        return blocks.values();
    }

    /** Vanilla content ID fallback used by Mindustry only when an input has no contentMap tag. */
    public Optional<String> contentNameById(int type, int id) {
        List<String> names = contentNamesById.get(type);
        return names == null || id < 0 || id >= names.size()
            ? Optional.empty() : Optional.of(names.get(id));
    }

    private static Block parseBlock(JsonObject json) {
        JsonObject bridge = json.getAsJsonObject("bridgeInfo");
        return new Block(
            json.get("name").getAsString(),
            json.get("size").getAsInt(),
            json.get("centerOffsetX2").getAsInt(),
            json.get("centerOffsetY2").getAsInt(),
            Category.valueOf(json.get("category").getAsString()),
            OrientationRule.valueOf(json.get("orientationRule").getAsString()),
            ConfigKind.valueOf(json.get("configKind").getAsString()),
            new BridgeInfo(
                BridgeFamily.valueOf(bridge.get("family").getAsString()),
                BridgeLinkMode.valueOf(bridge.get("linkMode").getAsString()),
                bridge.get("maxRange").getAsInt(),
                bridge.get("sameBlockOnly").getAsBoolean(),
                bridge.get("axisAligned").getAsBoolean()
            ),
            json.has("logicRange") ? json.get("logicRange").getAsFloat() : 0,
            json.has("privileged") && json.get("privileged").getAsBoolean(),
            json.get("hasItems").getAsBoolean(),
            json.get("hasLiquids").getAsBoolean(),
            ClassificationStatus.valueOf(json.get("classificationStatus").getAsString()),
            json.get("sourceClass").getAsString(),
            json.get("classificationNote").getAsString(),
            json.get("placeablePlayer").getAsBoolean(),
            json.get("buildVisibility").getAsString(),
            strings(json.getAsJsonArray("configurationTypes"))
        );
    }

    private static List<String> strings(JsonArray array) {
        List<String> values = new ArrayList<>(array.size());
        for (JsonElement element : array) values.add(element.getAsString());
        return values;
    }
}
