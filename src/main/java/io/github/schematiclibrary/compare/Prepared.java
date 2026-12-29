package io.github.schematiclibrary.compare;

import java.util.List;

/** A schematic after applying one set of ignore rules, with every legal whole orientation. */
public final class Prepared {
    private final String id;
    private final String metadataKey;
    private final List<Variant> variants;
    private volatile MatchIndex.Canonical cachedCanonical;

    public Prepared(String id, String metadataKey, List<Variant> variants) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id is required");
        if (metadataKey == null) throw new IllegalArgumentException("metadataKey is required");
        this.variants = List.copyOf(variants);
        if (this.variants.size() != 8) throw new IllegalArgumentException("all eight orientations are required");
        this.id = id;
        this.metadataKey = metadataKey;
    }

    public String id() { return id; }
    public String metadataKey() { return metadataKey; }
    public List<Variant> variants() { return variants; }
    MatchIndex.Canonical cachedCanonical() { return cachedCanonical; }
    void cacheCanonical(MatchIndex.Canonical value) { cachedCanonical = value; }

    public int size() {
        return variants.get(0).buildings().size();
    }

    public record Variant(Transform orientation, List<Building> buildings) {
        public Variant {
            if (orientation.dx2() != 0 || orientation.dy2() != 0) {
                throw new IllegalArgumentException("variant orientation must have no translation");
            }
            buildings = List.copyOf(buildings);
        }
    }

    /** x2/y2 are building-centre coordinates in half tiles. Null rotation means it was ignored. */
    public record Building(int sourceIndex, String block, int x2, int y2,
                           Integer rotation, String configKey, String program) {
        public Building(int sourceIndex, String block, int x2, int y2, Integer rotation, String configKey) {
            this(sourceIndex, block, x2, y2, rotation, configKey, null);
        }

        public Building {
            if (sourceIndex < 0) throw new IllegalArgumentException("sourceIndex must be nonnegative");
            if (block == null || block.isBlank()) throw new IllegalArgumentException("block is required");
            if (configKey == null) throw new IllegalArgumentException("configKey is required");
        }
    }
}
