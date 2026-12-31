package io.github.schematiclibrary.mod.browse;

import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.TagControls;
import io.github.schematiclibrary.display.DisplayLayout;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import mindustry.game.Schematic;
import mindustry.world.Block;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.MessageBlock;

/** One local revision or native-only row. Capture game data on the UI thread. */
final class BrowseEntry {
    final Schematic nativeRow;
    final SchematicInput input;
    final List<String> tags = new ArrayList<>();
    boolean validLabels;
    private Map<String, Integer> counts;
    final SavedText messages = new SavedText(), code = new SavedText();
    private final String title;
    final String metadata, nameKey;
    final boolean enumerated;
    boolean boundsKnown;
    int width, height;
    private int left = Integer.MAX_VALUE, bottom = Integer.MAX_VALUE, right = Integer.MIN_VALUE, top = Integer.MIN_VALUE;

    BrowseEntry(Schematic nativeRow, SchematicInput input, BlockCatalog catalog, Function<String, Block> lookup, boolean filters) {
        this.nativeRow = nativeRow;
        this.input = input;
        var raw = input == null ? null : input.schematic().orElse(null);
        enumerated = raw != null || input == null && nativeRow != null;
        boundsKnown = filters && enumerated;
        if (filters) counts = new LinkedHashMap<>();
        String name = "", description = "";
        if (raw != null) {
            name = raw.tags.getOrDefault("name", "");
            description = raw.tags.getOrDefault("description", "");
            var labels = TagControls.read(raw.tags.getOrDefault("labels", "[]"));
            validLabels = labels != null;
            if (validLabels) tags.addAll(labels);
            for (var tile : raw.tiles) {
                // With filters off, indexing only needs stored message and processor text.
                if (!filters && !(tile.config instanceof String || tile.config instanceof byte[])) continue;
                var spec = catalog.find(tile.block).orElse(null);
                var block = spec == null ? lookup.apply(tile.block) : null;
                int size = spec != null ? spec.size() : block == null ? 0 : block.size;
                record(tile.block, tile.x, tile.y, size, tile.config, block, spec == null ? null : spec.configKind());
            }
        } else if (nativeRow != null) {
            // The host can synthesize the same title as an explicit name. Only the original tags distinguish them.
            name = nativeRow.name();
            description = nativeRow.description();
            for (var tag : nativeRow.labels) tags.add(tag);
            if (enumerated) {
                for (var tile : nativeRow.tiles) {
                    record(tile.block.name, tile.x, tile.y, tile.block.size, tile.config, tile.block, null);
                }
            }
        }
        title = nativeRow != null ? nativeRow.name() : name;
        metadata = BrowseQuery.normalize(name + "\n" + description + "\n" + String.join("\n", tags));
        nameKey = BrowseQuery.nameKey(BrowseQuery.normalize(name));
    }

    String libraryTitle(Path root) {
        if (input != null && (!enumerated || title.isBlank())) return Library.relativePath(root, input);
        return title;
    }

    private void record(String name, int x, int y, int size, Object config, Block block, BlockCatalog.ConfigKind kind) {
        if (counts != null) {
            counts.merge(name, 1, Integer::sum);
            if (size == 0) boundsKnown = false;
            int x0 = x - (size - 1) / 2, y0 = y - (size - 1) / 2;
            left = Math.min(left, x0);
            bottom = Math.min(bottom, y0);
            right = Math.max(right, x0 + size);
            top = Math.max(top, y0 + size);
            width = right - left;
            height = top - bottom;
        }
        if (config instanceof String text && (kind == BlockCatalog.ConfigKind.TEXT || block instanceof MessageBlock)) {
            messages.values.add(text);
        } else if (config instanceof byte[] bytes && (kind == BlockCatalog.ConfigKind.LOGIC_PROGRAM || block instanceof LogicBlock)) {
            code.values.add(input == null ? bytes.clone() : bytes);
        }
    }

    // Rotation and erasure also need block counts, but only on demand for their selection.
    Map<String, Integer> counts() {
        if (counts == null) {
            counts = new LinkedHashMap<>();
            if (input != null) input.schematic().ifPresent(doc -> {
                for (var tile : doc.tiles) counts.merge(tile.block, 1, Integer::sum);
            });
            else for (var tile : nativeRow.tiles) counts.merge(tile.block.name, 1, Integer::sum);
        }
        return counts;
    }

    boolean hasDisplay() {
        if (counts != null) return !Collections.disjoint(counts.keySet(), DisplayLayout.BLOCKS);
        if (input != null) return input.schematic().filter(doc -> doc.tiles.stream()
            .anyMatch(tile -> DisplayLayout.BLOCKS.contains(tile.block))).isPresent();
        return nativeRow.tiles.contains(tile -> DisplayLayout.BLOCKS.contains(tile.block.name));
    }

    /** The display interpreter needs building geometry, processor programs and switch states.
     * Detach only those values for visible native cards, without a host write/read round trip. */
    MschSchematic nativeDisplay() {
        if (!hasDisplay()) return null;
        var tiles = new ArrayList<MschSchematic.Tile>(nativeRow.tiles.size);
        for (var tile : nativeRow.tiles) {
            Object config = null;
            if (tile.config instanceof byte[] program && tile.block.name.endsWith("-processor")) config = program.clone();
            else if (tile.config instanceof Boolean state) config = state;
            tiles.add(MschSchematic.tile(tile.block.name, tile.x, tile.y, config,
                config instanceof byte[] ? 14 : config == null ? 0 : 10, tile.rotation));
        }
        try {
            return MschSchematic.create(nativeRow.width, nativeRow.height, Map.of(), tiles);
        } catch (IOException invalidLayout) {
            return null;
        }
    }

    boolean contains(String block, BrowseQuery.Range range) {
        return enumerated && range.contains(counts().getOrDefault(block, 0));
    }

    /** The worker reads only frozen configs. Publish the result on the client thread. */
    static final class SavedText {
        final List<Object> values = new ArrayList<>();
        private Extraction result;

        private static final int CHUNK = 64 * 1024;

        boolean pending(String query) {
            return !values.isEmpty() && (result == null || result.text == null && !query.equals(result.query));
        }

        boolean failed() { return result != null && result.failed; }

        boolean matches(String query) {
            if (result == null) return false;
            return result.text != null ? result.text.contains(query) : result.hit && query.equals(result.query);
        }

        // Cache ordinary schematics for instant keystrokes. A multi-display schematic can
        // expand to hundreds of MB, so search it incrementally and retain only the answer.
        Extraction extract(String query, BooleanSupplier cancelled) {
            boolean failed = false, chunked = false, hit = false;
            StringBuilder text = new StringBuilder();
            for (var value : values) {
                if (cancelled.getAsBoolean()) return null;
                try {
                    String raw = value instanceof String s ? s : MschSchematic.readLogicConfig((byte[])value).code;
                    if (hit) continue; // Still check remaining configs for read errors.
                    text.append(raw.toLowerCase(java.util.Locale.ROOT)).append('\n');
                } catch (IOException | RuntimeException error) {
                    failed = true;
                }
                if (text.length() >= CHUNK) {
                    chunked = true;
                    hit = text.indexOf(query) >= 0;
                    // Keep matches that span two processor programs, including the newline.
                    int keep = query.indexOf('\n') < 0 ? 0 : query.length() - 1;
                    text.delete(0, Math.max(0, text.length() - keep));
                }
            }
            return chunked ? new Extraction(this, null, query, hit || text.indexOf(query) >= 0, failed)
                : new Extraction(this, text.toString(), null, false, failed);
        }

        record Extraction(SavedText target, String text, String query, boolean hit, boolean failed) {
            void publish() { target.result = this; }
        }
    }
}
