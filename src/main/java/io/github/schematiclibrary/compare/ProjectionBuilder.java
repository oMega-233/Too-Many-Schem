package io.github.schematiclibrary.compare;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.BlockCatalog.Block;
import io.github.schematiclibrary.schematic.BlockCatalog.BridgeFamily;
import io.github.schematiclibrary.schematic.BlockCatalog.BridgeLinkMode;
import io.github.schematiclibrary.schematic.BlockCatalog.Category;
import io.github.schematiclibrary.schematic.BlockCatalog.ConfigKind;
import io.github.schematiclibrary.schematic.SchematicHitTest;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.DeflaterOutputStream;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Interprets saved schematic data once, then produces the eight rule-specific comparison views. */
public final class ProjectionBuilder {
    private final MschSchematic schematic;
    private final BlockCatalog catalog;
    private final Rules rules;
    private final boolean legacyV0, merge, protectInformation, hasFactory;
    private final Block[] blocks;
    private final Map<Long, Integer> positions = new HashMap<>();
    private SchematicHitTest footprints;

    private ProjectionBuilder(MschSchematic schematic, BlockCatalog catalog, Rules rules, boolean legacyV0, boolean merge) {
        this.schematic = schematic;
        this.catalog = catalog;
        this.rules = rules;
        this.legacyV0 = legacyV0;
        this.merge = merge;
        blocks = new Block[schematic.tiles.size()];
        int information = 0;
        boolean factory = false;
        for (int i = 0; i < blocks.length; i++) {
            var tile = schematic.tiles.get(i);
            positions.put(position(tile.x, tile.y), i);
            var block = blocks[i] = catalog.find(tile.block).orElse(null);
            if (block == null) continue;
            if (block.category() == Category.INFORMATION) information++;
            if (block.category() == Category.FACTORY) factory = true;
        }
        // Count buildings before filtering. Removing logistics must never turn a factory into a logic schematic.
        int other = blocks.length - information;
        protectInformation = information > other || other <= 3;
        hasFactory = factory;
    }

    private static final Rules MERGE = new Rules(false, false, false, false, false, false,
        Rules.InformationMode.KEEP, false, true, false);

    /** Keep every block and every meaningful configuration, independent of the review controls. */
    public static Result prepareMerge(SchematicInput input, BlockCatalog catalog) {
        return prepare(input, catalog, MERGE, true);
    }

    /** Input-aware entry point: unresolved old-format configurations cannot enter the comparison index. */
    public static Result prepare(SchematicInput input, BlockCatalog catalog, Rules rules) {
        return prepare(input, catalog, rules, false);
    }

    private static Result prepare(SchematicInput input, BlockCatalog catalog, Rules rules, boolean merge) {
        SchematicInput assessed = input.assessLegacyConfigs(catalog);
        if (!assessed.semanticallyComparable()) {
            return new Result(null, Status.UNSUPPORTED, assessed.issues().stream()
                .map(issue -> new Issue(issue.code(), issue.detail())).collect(immutableList()));
        }
        return new ProjectionBuilder(assessed.schematic().orElseThrow(), catalog, rules,
            assessed.formatVersion() == 0, merge).build(assessed.id());
    }

    public static Result prepare(String id, MschSchematic schematic, BlockCatalog catalog, Rules rules) {
        return new ProjectionBuilder(schematic, catalog, rules, false, false).build(id);
    }

    private Result build(String id) {
        List<SourceBuilding> kept = new ArrayList<>();
        try {
            for (int i = 0; i < schematic.tiles.size(); i++) {
                MschSchematic.Tile tile = schematic.tiles.get(i);
                Block block = blocks[i];
                if (block == null) throw new Unsupported("UNKNOWN_BLOCK", tile.block);
                if (excluded(block)) continue;
                kept.add(new SourceBuilding(i, tile, block, config(tile, block)));
            }
            if (kept.isEmpty()) return new Result(null, Status.EMPTY, List.of());
            List<Prepared.Variant> variants = new ArrayList<>(8);
            for (int mirror = 0; mirror < 2; mirror++) {
                for (int turn = 0; turn < 4; turn++) {
                    Transform orientation = new Transform(turn, mirror == 1);
                    List<Prepared.Building> buildings = new ArrayList<>(kept.size());
                    for (SourceBuilding source : kept) buildings.add(project(source, orientation));
                    variants.add(new Prepared.Variant(orientation, buildings));
                }
            }
            return new Result(new Prepared(id, metadataKey(schematic, rules), variants), Status.OK, List.of());
        } catch (Unsupported problem) {
            return new Result(null, Status.UNSUPPORTED, List.of(new Issue(problem.code, problem.detail)));
        }
    }

    private Prepared.Building project(SourceBuilding source, Transform orientation) {
        var tile = source.tile();
        var block = source.block();
        var centre = orientation.applyHalf(2 * tile.x + block.centerOffsetX2(), 2 * tile.y + block.centerOffsetY2());
        Integer rotation = rules.ignoreOrientation() || !block.rotatable() ? null
            : orientation.applyRotation(tile.rotation, block.invertFlip());
        return new Prepared.Building(source.index(), tile.block, centre.x(), centre.y(), rotation,
            source.config.key.apply(orientation), source.config.program);
    }

    /** Compare just the displayed orientation, using full saved content even for filtered blocks. */
    public static Map<String, Integer> alignedKeys(SchematicInput input, BlockCatalog catalog, Transform transform) {
        var data = input.schematic().orElseThrow();
        var view = new ProjectionBuilder(data, catalog, MERGE, input.formatVersion() == 0, true);
        var keys = new HashMap<String, Integer>();
        for (int i = 0; i < data.tiles.size(); i++) {
            var tile = data.tiles.get(i);
            var block = view.blocks[i];
            Config config;
            try {
                config = view.config(tile, block);
            } catch (Unsupported unsupported) {
                // An ignored block can have an unreadable configuration. Still compare its placement.
                config = Config.EMPTY;
            }
            var building = view.project(new SourceBuilding(i, tile, block, config), transform);
            keys.put(MatchIndex.key(building, building.x2(), building.y2()), i);
        }
        return keys;
    }

    private boolean excluded(Block block) {
        return switch (block.category()) {
            case POWER_STORAGE -> rules.ignorePowerStorage();
            case LOGISTICS -> rules.ignoreLogistics() && hasFactory;
            case UNLOADERS -> rules.ignoreUnloaders();
            case FLUIDS -> rules.ignoreFluids();
            case PUMPS -> rules.ignorePumps();
            case STORAGE -> rules.ignoreStorage();
            case INFORMATION -> informationMode(block) == Rules.InformationMode.IGNORE_ALL;
            default -> false;
        };
    }

    private Rules.InformationMode informationMode(Block block) {
        if (protectInformation) return Rules.InformationMode.KEEP;
        return switch (block.configKind()) {
            case TEXT -> rules.messages();
            case LOGIC_PROGRAM -> rules.processors();
            default -> Rules.InformationMode.KEEP;
        };
    }

    private static Map<String, String> metadata(MschSchematic schematic) {
        var tags = new TreeMap<>(schematic.tags);
        tags.remove("contentMap");
        return tags;
    }

    public static int metadataDifferences(SchematicInput left, SchematicInput right) {
        var a = metadata(left.schematic().orElseThrow());
        var b = metadata(right.schematic().orElseThrow());
        int different = 0;
        for (var tag : a.entrySet()) {
            if (!tag.getValue().equals(b.remove(tag.getKey()))) different++;
        }
        return different + b.size();
    }

    private static String metadataKey(MschSchematic schematic, Rules rules) {
        if (rules.ignoreMetadata()) return "";
        StringBuilder out = new StringBuilder();
        metadata(schematic).forEach((key, value) -> {
            part(out, key);
            part(out, value);
        });
        return out.toString();
    }

    private Config config(MschSchematic.Tile tile, Block block) {
        ConfigKind kind = block.configKind();
        BridgeLinkMode mode = block.bridgeInfo().linkMode();
        if (kind == ConfigKind.POWER_LINKS || mode == BridgeLinkMode.ALWAYS_IGNORED) return Config.EMPTY;
        if (block.category() == Category.INFORMATION &&
                informationMode(block) == Rules.InformationMode.IGNORE_CONTENT) return Config.EMPTY;
        if (mode != BridgeLinkMode.NONE) {
            if (rules.ignoreBridgeState()) return Config.EMPTY;
            var target = bridgeTarget(tile, block);
            if (merge && mode == BridgeLinkMode.EXPLICIT_RELATIVE_POINT && target.isPresent()) {
                return new Config(tr -> vector(tr, target.get()), null);
            }
            return constant(target.isPresent() ? "bridge:1" : "bridge:0");
        }
        Object value = tile.config;
        if (value == null) return Config.EMPTY;
        if (kind == ConfigKind.UNKNOWN) throw new Unsupported("UNKNOWN_CONFIG", tile.block);
        if (kind == ConfigKind.LOGIC_PROGRAM && value instanceof byte[] bytes) {
            try {
                return processor(tile, block, MschSchematic.readLogicConfig(bytes));
            } catch (IOException invalid) {
                if (merge) return constant(encode(schematic, catalog, bytes));
                throw new Unsupported("BAD_LOGIC_CONFIG", tile.block);
            }
        }
        if (kind == ConfigKind.RELATIVE_POINT || kind == ConfigKind.ABSOLUTE_POINT) {
            if (!(value instanceof MschSchematic.Point point)) throw new Unsupported("BAD_POINT_CONFIG", tile.block);
            int px = kind == ConfigKind.ABSOLUTE_POINT ? point.x - tile.x : point.x;
            int py = kind == ConfigKind.ABSOLUTE_POINT ? point.y - tile.y : point.y;
            return new Config(tr -> {
                var converted = tr.applyPointConfig(px, py, block.centerOffsetX2());
                return "point:" + converted.x() + "," + converted.y();
            }, null);
        }
        if (kind == ConfigKind.RELATIVE_POINT_ARRAY) {
            if (!(value instanceof MschSchematic.Point[] points)) throw new Unsupported("BAD_POINT_ARRAY_CONFIG", tile.block);
            return new Config(tr -> {
                StringBuilder out = new StringBuilder("points:");
                for (var point : points) {
                    var converted = tr.applyPointConfig(point.x, point.y, block.centerOffsetX2());
                    part(out, converted.x() + "," + converted.y());
                }
                return out.toString();
            }, null);
        }
        String key = valueKey(tile, kind, value);
        return constant(merge ? tile.configType + ":" + key : key);
    }

    private String valueKey(MschSchematic.Tile tile, ConfigKind kind, Object value) {
        if (kind == ConfigKind.NONE && value instanceof Integer zero && zero == 0) return "";
        if (value instanceof Integer oldId && kind.integerContentType() >= 0) {
            int type = kind.integerContentType();
            String resolved = legacyV0 ? catalog.contentNameById(type, oldId).orElse(null)
                : resolveContentName(schematic, catalog, type, oldId);
            if (resolved == null) throw new Unsupported("UNRESOLVED_OLD_CONTENT", tile.block);
            return "content:" + type + ":" + resolved;
        }
        if (value instanceof MschSchematic.Point || value instanceof MschSchematic.Point[]) {
            throw new Unsupported("UNMAPPED_POINT_CONFIG", tile.block);
        }
        return encode(schematic, catalog, value);
    }

    private static String encode(MschSchematic schematic, BlockCatalog catalog, Object value) {
        if (value == null) return "null";
        if (value instanceof MschSchematic.ContentRef reference) {
            String name = resolveContentName(schematic, catalog, reference.type, reference.id);
            if (name == null) throw new Unsupported("UNRESOLVED_CONTENT", reference.toString());
            return "content:" + reference.type + ":" + name;
        }
        if (value instanceof byte[] bytes) return "bytes:" + Base64.getEncoder().encodeToString(bytes);
        if (value instanceof int[] values) return "ints:" + java.util.Arrays.toString(values);
        if (value instanceof boolean[] values) return "bools:" + java.util.Arrays.toString(values);
        if (value instanceof float[] values) return "floats:" + java.util.Arrays.toString(values);
        if (value instanceof float[][] values) return "vectors:" + java.util.Arrays.deepToString(values);
        if (value instanceof Object[] values) {
            StringBuilder out = new StringBuilder("array:");
            for (Object item : values) part(out, encode(schematic, catalog, item));
            return out.toString();
        }
        if (value instanceof MschSchematic.TypedValue typed) {
            return "typed:" + typed.type + ":" + encode(schematic, catalog, typed.value);
        }
        if (value instanceof Number || value instanceof Boolean || value instanceof String) {
            return value.getClass().getSimpleName() + ":" + value;
        }
        throw new Unsupported("UNKNOWN_CONFIG_VALUE", value.getClass().getSimpleName());
    }

    private static String resolveContentName(MschSchematic schematic, BlockCatalog catalog,
                                             int type, int id) {
        if (schematic.tags.containsKey("contentMap")) {
            return schematic.contentName(MschSchematic.contentRef(type, id));
        }
        return catalog.contentNameById(type, id).orElse(null);
    }

    private Optional<Transform.Point> bridgeTarget(MschSchematic.Tile source, Block block) {
        if (block.bridgeInfo().linkMode() == BridgeLinkMode.AUTOMATIC_DIRECTION) {
            int dx = switch (source.rotation) { case 0 -> 1; case 2 -> -1; default -> 0; };
            int dy = switch (source.rotation) { case 1 -> 1; case 3 -> -1; default -> 0; };
            for (int distance = 1; distance <= block.bridgeInfo().maxRange(); distance++) {
                Integer index = positions.get(position(source.x + dx * distance, source.y + dy * distance));
                if (index != null && schematic.tiles.get(index).block.equals(source.block)) {
                    return Optional.of(new Transform.Point(dx * distance, dy * distance));
                }
            }
            return Optional.empty();
        }
        Optional<Transform.Point> relative = explicitLink(source);
        if (relative.isEmpty()) {
            if (merge && source.config != null) throw new Unsupported("BAD_POINT_CONFIG", source.block);
            return Optional.empty();
        }
        int dx = relative.get().x(), dy = relative.get().y();
        if (dx == 0 && dy == 0) return Optional.empty();
        if (block.bridgeInfo().axisAligned() && dx != 0 && dy != 0) return Optional.empty();
        Integer index = positions.get(position(source.x + dx, source.y + dy));
        if (index == null) return Optional.empty();
        MschSchematic.Tile target = schematic.tiles.get(index);
        Block targetBlock = catalog.find(target.block).orElse(null);
        if (targetBlock == null || targetBlock.bridgeInfo().family() != BridgeFamily.ITEM) return Optional.empty();
        int range = block.bridgeInfo().sameBlockOnly() ? block.bridgeInfo().maxRange()
            : Math.max(block.bridgeInfo().maxRange(), targetBlock.bridgeInfo().maxRange());
        if (Math.max(Math.abs(dx), Math.abs(dy)) > range) return Optional.empty();
        if (block.bridgeInfo().sameBlockOnly()) {
            if (!source.block.equals(target.block)) return Optional.empty();
        } else if (!(block.hasItems() && targetBlock.hasItems())
            && !(block.hasLiquids() && targetBlock.hasLiquids())) {
            return Optional.empty();
        }
        Optional<Transform.Point> backwards = explicitLink(target);
        if (backwards.isPresent() && backwards.get().x() == -dx && backwards.get().y() == -dy) return Optional.empty();
        return relative;
    }

    private static Optional<Transform.Point> explicitLink(MschSchematic.Tile tile) {
        if (tile.config instanceof MschSchematic.Point point) {
            return Optional.of(new Transform.Point(point.x, point.y));
        }
        if (tile.config instanceof Integer packed) {
            int x = (short)(packed >>> 16), y = (short)packed.intValue();
            return Optional.of(new Transform.Point(x - tile.x, y - tile.y));
        }
        return Optional.empty();
    }

    private static long position(int x, int y) {
        return ((long)x << 32) ^ (y & 0xffffffffL);
    }

    private static void part(StringBuilder out, String value) {
        out.append(value.length()).append('#').append(value);
    }

    /** Keep long programs lossless without expanding a large console's code into every comparison key. */
    private static String programKey(String code) throws IOException {
        if (code.length() <= 4096) return "logic:" + code.length() + "#" + code;
        var compact = new ByteArrayOutputStream();
        try (var stream = new DeflaterOutputStream(compact)) {
            stream.write(code.getBytes(StandardCharsets.UTF_8));
        }
        return "logic-z:" + compact.size() + "#" + new String(compact.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private record SourceBuilding(int index, MschSchematic.Tile tile, Block block, Config config) {}
    private record Config(Function<Transform, String> key, String program) {
        static final Config EMPTY = new Config(tr -> "", null);
    }

    private static Config constant(String key) {
        return key.isEmpty() ? Config.EMPTY : new Config(tr -> key, null);
    }

    // Review uses the saved cell. For automatic skipping, resolve it to the building centre.
    // Both vectors are measured in half tiles relative to the processor centre.
    private Config processor(MschSchematic.Tile tile, Block block, MschSchematic.LogicConfig logic) throws IOException {
        record Named(String name, Transform.Point target) {}
        var links = new ArrayList<Named>(logic.links.size());
        for (var link : logic.links) {
            Transform.Point offset;
            if (merge) {
                if (footprints == null) footprints = new SchematicHitTest(schematic, catalog);
                var target = footprints.logicTarget(tile, link).orElse(null);
                if (target == null || schematic.tiles.get(target.sourceIndex()) == tile) continue;
                offset = target.offset();
            } else {
                offset = new Transform.Point(2 * link.relativeX - block.centerOffsetX2(),
                    2 * link.relativeY - block.centerOffsetY2());
            }
            links.add(new Named(link.name, offset));
        }
        return new Config(tr -> {
            StringBuilder out = new StringBuilder();
            for (var link : links) {
                part(out, link.name);
                part(out, vector(tr, link.target));
            }
            return out.toString();
        }, programKey(logic.code));
    }

    private static String vector(Transform transform, Transform.Point target) {
        var p = transform.applyVector(target.x(), target.y());
        return p.x() + "," + p.y();
    }

    private static final class Unsupported extends RuntimeException {
        private final String code, detail;
        private Unsupported(String code, String detail) { this.code = code; this.detail = detail; }
    }
    public enum Status { OK, EMPTY, UNSUPPORTED }
    public record Issue(String code, String detail) { }
    public record Result(Prepared prepared, Status status, List<Issue> issues) {
        public Result { issues = List.copyOf(issues); }
    }
}
