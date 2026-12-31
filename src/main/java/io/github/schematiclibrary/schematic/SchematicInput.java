package io.github.schematiclibrary.schematic;

import io.github.mindustrysim.MschSchematic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static io.github.schematiclibrary.RuntimeSupport.hex;

/**
 * A read-only schematic snapshot and its decoding outcome.
 * Treat decoded configuration arrays as read-only; edits must produce a new input from saved bytes.
 */
public final class SchematicInput {
    public enum Severity {
        INFO,
        WARNING,
        ERROR
    }

    public record ReadIssue(String code, Severity severity, String detail,
                            boolean blocksSemanticComparison) {
        public ReadIssue(String code, Severity severity, String detail) {
            this(code, severity, detail, severity == Severity.ERROR);
        }
    }

    private final String id;
    private final Path source;
    private final byte[] rawBytes;
    private volatile String rawDigest;
    private final byte[] sourceBytes;
    private final MschSchematic schematic;
    private final List<ReadIssue> issues;
    private final int formatVersion;

    private SchematicInput(String id, Path source, byte[] rawBytes, byte[] sourceBytes, MschSchematic schematic,
                           List<ReadIssue> issues, int formatVersion) {
        this.id = id;
        this.source = source;
        this.rawBytes = rawBytes.clone();
        this.sourceBytes = sourceBytes == rawBytes ? this.rawBytes : sourceBytes.clone();
        this.schematic = schematic;
        this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
        this.formatVersion = formatVersion;
    }

    public static SchematicInput read(Path path) {
        return read(path, null);
    }

    /** Reuse a revision only after verifying the file contents, including TXT wrapping. */
    public static SchematicInput read(Path path, SchematicInput previous) {
        if (path == null) throw new IllegalArgumentException("schematic path is required");
        Path absolute = path.toAbsolutePath().normalize();
        try {
            byte[] bytes = Files.readAllBytes(absolute);
            if (previous != null && absolute.equals(previous.source) && bytes.length != 0
                && java.util.Arrays.equals(bytes, previous.sourceBytes)) return previous;
            String leaf = absolute.getFileName().toString().toLowerCase(Locale.ROOT);
            return leaf.endsWith(".txt") || leaf.endsWith(".txt.archived")
                ? readBase64(decodeText(bytes), absolute, bytes) : read(bytes, absolute);
        } catch (IOException error) {
            return failed(absolute, new byte[0], -1, new ReadIssue(
                "source-read-failed", Severity.ERROR, message(error)));
        }
    }

    public static SchematicInput read(byte[] rawBytes, Path source) {
        if (rawBytes == null) throw new IllegalArgumentException("schematic bytes are required");
        return read(rawBytes, source, rawBytes);
    }

    private static SchematicInput read(byte[] rawBytes, Path source, byte[] sourceBytes) {
        Path normalizedSource = source == null ? null : source.toAbsolutePath().normalize();
        int formatVersion = formatVersion(rawBytes);
        try {
            List<ReadIssue> issues = formatVersion == 0
                ? List.of(new ReadIssue("legacy-v0-configs-unassessed", Severity.WARNING,
                    "v0 stores configurations as integers; interpret each through the block catalog before comparing.", true))
                : List.of();
            return new SchematicInput(UUID.randomUUID().toString(), normalizedSource, rawBytes, sourceBytes,
                MschSchematic.read(rawBytes), issues, formatVersion);
        } catch (IOException error) {
            return new SchematicInput(UUID.randomUUID().toString(), normalizedSource, rawBytes, sourceBytes,
                null, List.of(new ReadIssue("schematic-decode-failed", Severity.ERROR, message(error))), formatVersion);
        }
    }

    public static SchematicInput readBase64(String encoded) {
        if (encoded == null) throw new IllegalArgumentException("schematic Base64 is required");
        return readBase64(encoded, null, null);
    }

    private static SchematicInput readBase64(String encoded, Path source, byte[] sourceBytes) {
        String clean = encoded.replace("\uFEFF", "").replace("```", "")
            .replaceAll("(?m)^\\s*(?:msch|schematic)\\s*:\\s*", "")
            .replaceAll("\\s+", "");
        try {
            byte[] bytes = Base64.getDecoder().decode(clean);
            return read(bytes, source, sourceBytes == null ? bytes : sourceBytes);
        } catch (IllegalArgumentException error) {
            return new SchematicInput(UUID.randomUUID().toString(), source, new byte[0],
                sourceBytes == null ? new byte[0] : sourceBytes, null,
                List.of(new ReadIssue("invalid-base64", Severity.ERROR, message(error))), -1);
        }
    }

    /** Extension selection only; callers decide whether to check that the path is a regular file. */
    public static boolean isSupportedFile(Path path) {
        return !supportedExtension(path).isEmpty();
    }

    /** Canonical extension for discovery and publication, or an empty string for unsupported files. */
    public static String supportedExtension(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".msch")) return ".msch";
        if (name.endsWith(".txt")) return ".txt";
        return "";
    }

    private static String decodeText(byte[] bytes) {
        // Windows editors/PowerShell may write UTF-16 with a BOM; plain Base64 is ASCII/UTF-8.
        if (bytes.length >= 2 && ((bytes[0] == (byte)0xff && bytes[1] == (byte)0xfe)
            || (bytes[0] == (byte)0xfe && bytes[1] == (byte)0xff))) {
            return new String(bytes, StandardCharsets.UTF_16);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public String id() {
        return id;
    }

    public Optional<Path> source() {
        return Optional.ofNullable(source);
    }

    /** Original binary msch bytes, after Base64 decoding when the source is TXT. */
    public byte[] rawBytes() {
        return rawBytes.clone();
    }

    /** Hash the immutable binary in place. Source verification still includes any TXT wrapper. */
    public String rawDigest() {
        String value = rawDigest;
        if (value == null) rawDigest = value = digest(rawBytes);
        return value;
    }

    public static String digest(byte[] bytes) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    /** Exact file contents used by archive verification; TXT encoding and whitespace are preserved. */
    public byte[] sourceBytes() { return sourceBytes.clone(); }

    public Optional<MschSchematic> schematic() {
        return Optional.ofNullable(schematic);
    }

    /** Returns the msch header version, or -1 when no valid header is available. */
    public int formatVersion() {
        return formatVersion;
    }

    public List<ReadIssue> issues() {
        return issues;
    }

    public boolean structurallyReadable() {
        return schematic != null;
    }

    /** False when decoding failed or a known input issue blocks semantic comparison. */
    public boolean semanticallyComparable() {
        return structurallyReadable() && issues.stream().noneMatch(ReadIssue::blocksSemanticComparison);
    }

    /**
     * Resolves the integer configuration convention used by v0 against the
     * source-backed block descriptions. The original bytes and decoded model
     * stay untouched; unresolved legacy values remain explicit issues.
     */
    public SchematicInput assessLegacyConfigs(BlockCatalog catalog) {
        if (catalog == null) throw new IllegalArgumentException("block catalog is required");
        if (!structurallyReadable() || formatVersion != 0) return this;

        List<ReadIssue> assessed = new ArrayList<>();
        for (ReadIssue issue : issues) {
            if (!issue.code().equals("legacy-v0-configs-unassessed")) assessed.add(issue);
        }
        for (MschSchematic.Tile tile : schematic.tiles) {
            if (!(tile.config instanceof Integer value)) {
                assessed.add(legacyIssue(tile, "v0 configuration was not decoded as an integer"));
                continue;
            }
            Optional<BlockCatalog.Block> match = catalog.find(tile.block);
            if (match.isEmpty() || !legacyConfigSupported(match.get(), value.intValue(), catalog)) {
                assessed.add(legacyIssue(tile, "v0 integer configuration has no source-backed semantic interpretation"));
            }
        }
        return new SchematicInput(id, source, rawBytes, sourceBytes, schematic, assessed, formatVersion);
    }

    private boolean legacyConfigSupported(BlockCatalog.Block block, int value, BlockCatalog catalog) {
        return switch (block.configKind()) {
            case ITEM_CONTENT -> catalog.contentNameById(0, value).isPresent();
            case LIQUID_CONTENT -> catalog.contentNameById(4, value).isPresent();
            case RELATIVE_POINT -> block.bridgeInfo().family() == BlockCatalog.BridgeFamily.ITEM
                || (block.bridgeInfo().family() == BlockCatalog.BridgeFamily.MASS_DRIVER
                    && block.sourceClass().endsWith(".MassDriver"));
            case INTEGER -> block.sourceClass().endsWith(".LightBlock");
            case NONE -> value == 0;
            default -> false;
        };
    }

    private static ReadIssue legacyIssue(MschSchematic.Tile tile, String reason) {
        return new ReadIssue("legacy-v0-config-unsupported", Severity.WARNING,
            tile.block + "@" + tile.x + "," + tile.y + ": " + reason, true);
    }

    private static SchematicInput failed(Path source, byte[] rawBytes, int formatVersion, ReadIssue issue) {
        return new SchematicInput(UUID.randomUUID().toString(), source, rawBytes, rawBytes, null,
            List.of(issue), formatVersion);
    }

    private static int formatVersion(byte[] rawBytes) {
        if (rawBytes.length >= 5 && rawBytes[0] == 'm' && rawBytes[1] == 's'
            && rawBytes[2] == 'c' && rawBytes[3] == 'h') return rawBytes[4] & 0xff;
        return -1;
    }

    private static String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
