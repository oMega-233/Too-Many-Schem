package io.github.schematiclibrary.mod.browse;

import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import mindustry.game.Schematic;
import mindustry.world.Block;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Per-view revisions. Removing an addition changes membership without losing its index on undo. */
final class BrowseIndex {
    final BrowseQuery query = new BrowseQuery();
    private final boolean additions, filters;
    private Map<SchematicInput, BrowseEntry> revisions = new IdentityHashMap<>();
    final List<BrowseEntry> rows = new ArrayList<>();
    private final BlockCatalog catalog;
    private final Function<String, Block> lookup;

    BrowseIndex(BlockCatalog catalog, Function<String, Block> lookup, boolean additions, boolean filters) {
        this.filters = filters;
        this.additions = additions;
        this.catalog = catalog;
        this.lookup = lookup;
    }

    void prepare(SchematicInput input, Schematic schematic) {
        revisions.put(input, resolve(input, schematic));
    }

    void replace(List<SchematicInput> files) {
        replace(files, List.of(), ignored -> null);
    }

    void replace(List<SchematicInput> files, Iterable<Schematic> nativeRows, Function<Schematic, SchematicInput> inputFor) {
        rows.clear();
        var current = new IdentityHashMap<SchematicInput, BrowseEntry>();
        for (var schematic : nativeRows) {
            var input = inputFor.apply(schematic);
            if (input != null && current.containsKey(input)) continue;
            var row = resolve(input, schematic);
            rows.add(row);
            if (input != null) current.put(input, row);
        }
        for (var file : files) {
            if (current.containsKey(file)) continue;
            var row = resolve(file, null);
            rows.add(row);
            current.put(file, row);
        }
        if (additions) revisions.putAll(current);
        else revisions = current;
    }

    BrowseEntry entry(SchematicInput input) {
        return revisions.get(input);
    }

    private BrowseEntry resolve(SchematicInput input, Schematic schematic) {
        var previous = entry(input);
        return previous != null && previous.nativeRow == schematic ? previous :
            new BrowseEntry(schematic, input, catalog, lookup, filters);
    }

    List<BrowseEntry> matches() {
        return rows.stream().filter(query::matches).collect(immutableList());
    }
}
