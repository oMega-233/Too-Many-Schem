package io.github.schematiclibrary.compare;

/** Near-match limit; changing it does not require rebuilding the rules projection. */
public record SearchOptions(int maxAdditionalBlocks) {
    public SearchOptions {
        if (maxAdditionalBlocks < 0) throw new IllegalArgumentException("maxAdditionalBlocks must be nonnegative");
    }

    public static SearchOptions defaults() {
        return new SearchOptions(0);
    }
}
