package io.github.schematiclibrary.compare;

import com.google.gson.annotations.SerializedName;

/** The user-visible choices that determine which schematic properties participate in comparison. */
public record Rules(
    boolean ignorePowerStorage,
    boolean ignoreLogistics,
    boolean ignoreUnloaders,
    boolean ignoreFluids,
    boolean ignorePumps,
    boolean ignoreStorage,
    @SerializedName("information") InformationMode messages,
    InformationMode processors,
    boolean ignoreOrientation,
    boolean ignoreMetadata,
    boolean ignoreBridgeState
) {
    public Rules {
        if (messages == null) throw new IllegalArgumentException("message mode is required");
        // Older portable settings have a single information field.
        if (processors == null) processors = messages;
    }

    /** The desktop app still exposes a single selector. */
    public Rules(boolean power, boolean logistics, boolean unloaders, boolean fluids, boolean pumps,
                 boolean storage, InformationMode information, boolean orientation, boolean metadata, boolean bridges) {
        this(power, logistics, unloaders, fluids, pumps, storage, information, information, orientation, metadata, bridges);
    }

    public InformationMode information() { return messages; }

    public static Rules defaults() {
        return new Rules(true, false, false, false, false, false,
            InformationMode.IGNORE_CONTENT, InformationMode.IGNORE_CONTENT, true, true, false);
    }

    public enum InformationMode { KEEP, IGNORE_CONTENT, IGNORE_ALL }
}
