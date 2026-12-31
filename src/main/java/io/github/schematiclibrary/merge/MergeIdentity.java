package io.github.schematiclibrary.merge;

import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.ContentMappings;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

import static io.github.schematiclibrary.RuntimeSupport.hex;

/** Auto-skip only complete matches, independent of the user's review filters. */
final class MergeIdentity {
    private MergeIdentity() {}

    static Optional<String> digest(SchematicInput input) {
        if (!input.structurallyReadable()) return Optional.empty();
        var schematic = input.schematic().orElseThrow();
        String map = schematic.tags.get("contentMap");
        var catalog = BlockCatalog.loadDefault();
        if (map == null || ContentMappings.allMapped(schematic,
                (ref, name) -> name.equals(catalog.contentNameById(ref.type, ref.id).orElse(null)))) {
            var layout = ProjectionBuilder.prepareMerge(input, catalog).prepared();
            if (layout != null) {
                String key = MatchIndex.canonical(layout, schematic.width, schematic.height).key();
                return Optional.of("layout:" + input.formatVersion() + ":" +
                    SchematicInput.digest(key.getBytes(StandardCharsets.UTF_8)));
            }
            // An unknown block may interpret an integer as a content ID.
            if (schematic.tiles.stream().noneMatch(t -> t.config instanceof Integer && catalog.find(t.block).isEmpty())) {
                map = null;
            }
        }

        // Unsupported layouts and custom mappings can only match the same stored body.
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            SchematicPayload.copyBody(input.rawBytes(), new OutputStream() {
                @Override public void write(int value) { digest.update((byte)value); }
                @Override public void write(byte[] data, int offset, int length) { digest.update(data, offset, length); }
            });
            return Optional.of("payload:" + input.formatVersion() + ":" + schematic.width + "x" + schematic.height
                + ":" + (map == null ? "-" : "+" + map) + ":" + hex(digest.digest()));
        } catch (IOException | NoSuchAlgorithmException error) {
            return Optional.of("raw:" + input.rawDigest());
        }
    }
}
