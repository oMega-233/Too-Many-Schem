package io.github.mindustrysim;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.InflaterInputStream;
import java.util.zip.DeflaterOutputStream;

/**
 * Dependency-free reader for Mindustry's current schematic format (``.msch``).
 *
 * <p>The binary contract is deliberately kept separate from scene construction:
 * callers can inspect every placement and its unmodified config before deciding
 * which simulator model represents a block. It implements the format written by
 * {@code Schematics.write} in Mindustry v8: {@code msch}, version 1, a zlib
 * stream, tags, a block dictionary, then typed tile configs.</p>
 */
public final class MschSchematic {
    public static final int CURRENT_VERSION = 1;
    // The stock reader caps both sides at 128 (Schematics.java:584), but clients with MindustryX export
    // wider schematics (observed 259x22, KB SCHEMATIC-READ-SIZE-LIMIT-1607); keep the game's tile cap.
    private static final int MAX_DIMENSION = 1024;
    private static final int MAX_TILES = 128 * 128;
    private static final int MAX_CONFIG_ARRAY = 1000;
    private static final int MAX_CONFIG_BYTES = 40_000;
    static final int MAX_LOGIC_CONFIG_BYTES = 16_000;
    private static final int MAX_INFLATED_BYTES = 4 * 1024 * 1024;

    public final int width;
    public final int height;
    public final Map<String, String> tags;
    public final List<Tile> tiles;
    private final Map<Integer, Map<Integer, String>> contentNames;

    private MschSchematic(int width, int height, Map<String, String> tags, List<Tile> tiles) {
        this.width = width;
        this.height = height;
        this.tags = Collections.unmodifiableMap(new LinkedHashMap<String, String>(tags));
        this.tiles = Collections.unmodifiableList(new ArrayList<Tile>(tiles));
        this.contentNames = readContentMap(this.tags.get("contentMap"));
    }

    public static final class Tile {
        public final String block;
        public final int x;
        public final int y;
        public final Object config;
        /** Exact Mindustry TypeIO tag used to encode {@link #config}. */
        public final int configType;
        /** Mindustry rotation, in the range 0..3 for normal blocks. */
        public final int rotation;

        private Tile(String block, int x, int y, Object config, int configType, int rotation) {
            this.block = block;
            this.x = x;
            this.y = y;
            this.config = config;
            this.configType = configType;
            this.rotation = rotation;
        }
    }

    /** A content reference stored by TypeIO rather than resolving it through the game content registry. */
    public static final class ContentRef {
        public final int type;
        public final int id;
        private ContentRef(int type, int id) { this.type = type; this.id = id; }
        @Override public String toString() { return "content(" + type + "," + id + ")"; }
    }

    /** A point value used by bridge, mass-driver and processor-link configurations. */
    public static final class Point {
        public final int x;
        public final int y;
        private Point(int x, int y) { this.x = x; this.y = y; }
        @Override public String toString() { return "(" + x + "," + y + ")"; }
    }

    /** Parsed contents of a LogicBlock byte-array config. Link coordinates are relative to the processor. */
    public static final class LogicConfig {
        public final String code;
        public final List<LogicLink> links;
        private LogicConfig(String code, List<LogicLink> links) {
            this.code = code;
            this.links = Collections.unmodifiableList(new ArrayList<LogicLink>(links));
        }
    }

    public static final class LogicLink {
        public final String name;
        public final int relativeX;
        public final int relativeY;
        private LogicLink(String name, int relativeX, int relativeY) {
            this.name = name;
            this.relativeX = relativeX;
            this.relativeY = relativeY;
        }
    }

    /** Typed element used inside a TypeIO object-array configuration. */
    public static final class TypedValue {
        public final int type;
        public final Object value;
        private TypedValue(int type, Object value) { this.type = type; this.value = value; }
    }

    public static MschSchematic create(int width, int height, Map<String, String> tags, List<Tile> tiles) throws IOException {
        if (tags == null || tiles == null) throw new IllegalArgumentException("tags and tiles are required");
        validateDimensions(width, height, tiles.size());
        for (Tile tile : tiles) { if (tile.x < 0 || tile.y < 0 || tile.x >= width || tile.y >= height) throw new IOException("Tile outside schematic bounds: " + tile.block + "@" + tile.x + "," + tile.y); if (tile.rotation < 0 || tile.rotation > 3) throw new IOException("Invalid rotation " + tile.rotation + " for " + tile.block + "@" + tile.x + "," + tile.y); }
        return new MschSchematic(width, height, tags, tiles);
    }

    public static Tile tile(String block, int x, int y, Object config, int configType, int rotation) {
        return new Tile(block, x, y, config, configType, rotation);
    }

    public static Point point(int x, int y) { return new Point(x, y); }
    public static ContentRef contentRef(int type, int id) { return new ContentRef(type, id); }
    public static TypedValue typedValue(int type, Object value) { return new TypedValue(type, value); }
    public static LogicLink logicLink(String name, int relativeX, int relativeY) { return new LogicLink(name, relativeX, relativeY); }

    public static MschSchematic read(Path path) throws IOException {
        return read(Files.readAllBytes(path));
    }

    /**
     * Read a portable tag as type -> ID -> name. Both levels preserve input order and belong to
     * the caller so an editor can extend them without modifying a saved schematic. Returns null
     * for an absent, malformed or ambiguous tag.
     */
    public static Map<Integer, Map<Integer, String>> readContentMap(String text) {
        if (text == null) return null;
        try {
            return new ContentMapReader(text).read();
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** False for an absent, malformed or ambiguous portable mapping. Original tags always survive. */
    public boolean hasValidContentMap() {
        return contentNames != null;
    }

    /** Resolve through the saved portable bindings. Only the caller knows the fallback for a missing tag. */
    public String contentName(ContentRef reference) {
        if (reference == null || contentNames == null) return null;
        Map<Integer, String> section = contentNames.get(reference.type);
        return section == null ? null : section.get(reference.id);
    }

    /**
     * The dependency-free reader only needs the two-level {type:{name:id}} grammar.
     * Mindustry allows bare keys. Consume the entire tag before publishing any binding:
     * skipping an unfamiliar entry could hide a second name for the same ID.
     */
    private static final class ContentMapReader {
        private final String text;
        private int pos;

        private ContentMapReader(String text) { this.text = text; }

        private Map<Integer, Map<Integer, String>> read() {
            Map<Integer, Map<Integer, String>> types = new LinkedHashMap<>();
            require('{');
            if (!take('}')) {
                do {
                    int type = Integer.parseInt(token());
                    require(':');
                    if (type < 0 || type > 255 || types.put(type, section()) != null) throw new IllegalArgumentException();
                } while (take(','));
                require('}');
            }
            skipSpace();
            return pos == text.length() ? types : null;
        }

        private Map<Integer, String> section() {
            require('{');
            Map<Integer, String> ids = new LinkedHashMap<>();
            if (take('}')) return ids;
            HashSet<String> names = new HashSet<>();
            do {
                String name = token();
                require(':');
                int id = Short.parseShort(token());
                if (id < 0 || name.isEmpty() || !names.add(name) || ids.put(id, name) != null) throw new IllegalArgumentException();
            } while (take(','));
            require('}');
            return ids;
        }

        private void skipSpace() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        private boolean take(char expected) {
            skipSpace();
            if (pos == text.length() || text.charAt(pos) != expected) return false;
            pos++;
            return true;
        }

        private void require(char expected) {
            if (!take(expected)) throw new IllegalArgumentException();
        }

        private String token() {
            if (take('"')) return quoted('"');
            if (take('\'')) return quoted('\'');
            int start = pos;
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (!Character.isLetterOrDigit(c) && c != '-' && c != '_' && c != '.') break;
                pos++;
            }
            if (pos == start) throw new IllegalArgumentException();
            return text.substring(start, pos);
        }

        private String quoted(char quote) {
            StringBuilder value = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == quote) return value.toString();
                if (c < ' ') throw new IllegalArgumentException();
                if (c == '\\') c = escape();
                value.append(c);
            }
            throw new IllegalArgumentException();
        }

        private char escape() {
            if (pos == text.length()) throw new IllegalArgumentException();
            char code = text.charAt(pos++);
            switch (code) {
                case '"': case '\'': case '\\': case '/': return code;
                case 'b': return '\b';
                case 'f': return '\f';
                case 'n': return '\n';
                case 'r': return '\r';
                case 't': return '\t';
                case 'u': break;
                default: throw new IllegalArgumentException();
            }
            if (pos + 4 > text.length()) throw new IllegalArgumentException();
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(text.charAt(pos++), 16);
                if (digit < 0) throw new IllegalArgumentException();
                value = value * 16 + digit;
            }
            return (char)value;
        }
    }

    /** Accepts the exact Base64 text copied by Mindustry's "copy schematic" action. */
    public static MschSchematic readBase64(String encoded) throws IOException {
        if (encoded == null) throw new IllegalArgumentException("schematic Base64 must not be null");
        try {
            return read(Base64.getDecoder().decode(encoded.replaceAll("\\s+", "")));
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid schematic Base64", error);
        }
    }

    public static MschSchematic read(byte[] data) throws IOException {
        if (data == null || data.length < 5) throw new IOException("Not a schematic: missing msch header");
        if (data[0] != 'm' || data[1] != 's' || data[2] != 'c' || data[3] != 'h') throw new IOException("Not a schematic: missing msch header");
        int version = data[4] & 0xff;
        if (version > CURRENT_VERSION) throw new IOException("Unsupported schematic version " + version + " (maximum " + CURRENT_VERSION + ")");
        try (DataInputStream input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data, 5, data.length - 5)))) {
            int width = input.readUnsignedShort();
            int height = input.readUnsignedShort();
            if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION) throw new IOException("Invalid schematic dimensions " + width + "x" + height);
            int tagCount = input.readUnsignedByte();
            Map<String, String> tags = new LinkedHashMap<String, String>();
            for (int i = 0; i < tagCount; i++) tags.put(input.readUTF(), input.readUTF());
            int dictionarySize = input.readUnsignedByte();
            String[] dictionary = new String[dictionarySize];
            for (int i = 0; i < dictionary.length; i++) dictionary[i] = input.readUTF();
            int count = input.readInt();
            if (count < 0 || count > MAX_TILES) throw new IOException("Invalid schematic tile count " + count);
            List<Tile> tiles = new ArrayList<Tile>(count);
            for (int i = 0; i < count; i++) {
                int dictionaryIndex = input.readUnsignedByte();
                if (dictionaryIndex >= dictionary.length) throw new IOException("Tile " + i + " references missing block dictionary index " + dictionaryIndex);
                int packed = input.readInt();
                int configType = version == 0 ? 1 : input.readUnsignedByte();
                Object config = version == 0 ? Integer.valueOf(input.readInt()) : readObject(input, configType, false);
                // Mindustry stores Stile.rotation as an unconstrained byte and
                // applies it as a quarter-turn value.  Real game-authored
                // schematics can therefore contain equivalent values such as 8
                // on non-rotating blocks; canonicalize the semantic direction
                // without changing the immutable source bytes kept by the
                // workflow.
                int rotation = input.readUnsignedByte() & 3;
                tiles.add(new Tile(dictionary[dictionaryIndex], unpackX(packed), unpackY(packed), config, configType, rotation));
            }
            return new MschSchematic(width, height, tags, tiles);
        } catch (EOFException error) {
            throw new IOException("Truncated schematic data", error);
        }
    }

    /** Parses LogicBlock.compress output embedded in a schematic's byte-array config. */
    public static LogicConfig readLogicConfig(byte[] config) throws IOException {
        if (config == null || config.length == 0 || config.length > MAX_LOGIC_CONFIG_BYTES) throw new IOException("Invalid compressed logic config length");
        try (DataInputStream input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(config)))) {
            int version = input.readUnsignedByte();
            int length = input.readInt();
            if (length < 0 || length > 1024 * 100) throw new IOException("Invalid logic source length " + length);
            byte[] source = new byte[length];
            input.readFully(source);
            int count = input.readInt();
            if (count < 0 || count > 6000) throw new IOException("Invalid logic link count " + count);
            List<LogicLink> links = new ArrayList<LogicLink>(count);
            for (int i = 0; i < count; i++) {
                if (version == 0) {
                    input.readInt(); // obsolete positional link, deliberately ignored by the game too
                } else {
                    links.add(new LogicLink(input.readUTF(), input.readShort(), input.readShort()));
                }
            }
            return new LogicConfig(new String(source, StandardCharsets.UTF_8), links);
        } catch (EOFException error) {
            throw new IOException("Truncated logic processor config", error);
        }
    }

    /** Writes a normalized Mindustry v8 schematic. Tags, tile order and exact TypeIO config tags are retained. */
    public static byte[] write(MschSchematic schematic) throws IOException {
        if (schematic == null) throw new IllegalArgumentException("schematic is required");
        validateDimensions(schematic.width, schematic.height, schematic.tiles.size());
        if (schematic.tags.size() > 255) throw new IOException("Too many schematic tags: " + schematic.tags.size());
        LinkedHashMap<String, Integer> dictionary = new LinkedHashMap<String, Integer>();
        for (Tile tile : schematic.tiles) {
            if (tile.block == null || tile.block.trim().isEmpty()) throw new IOException("Schematic tile block must not be empty");
            if (!dictionary.containsKey(tile.block)) dictionary.put(tile.block, Integer.valueOf(dictionary.size()));
        }
        if (dictionary.size() > 255) throw new IOException("Too many distinct schematic blocks: " + dictionary.size());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); bytes.write('m'); bytes.write('s'); bytes.write('c'); bytes.write('h'); bytes.write(CURRENT_VERSION);
        try (DataOutputStream output = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            output.writeShort(schematic.width); output.writeShort(schematic.height); output.writeByte(schematic.tags.size());
            for (Map.Entry<String, String> tag : schematic.tags.entrySet()) { output.writeUTF(tag.getKey()); output.writeUTF(tag.getValue()); }
            output.writeByte(dictionary.size()); for (String block : dictionary.keySet()) output.writeUTF(block);
            output.writeInt(schematic.tiles.size());
            for (Tile tile : schematic.tiles) {
                if (tile.rotation < 0 || tile.rotation > 3) throw new IOException("Invalid rotation " + tile.rotation + " for " + tile.block + "@" + tile.x + "," + tile.y);
                output.writeByte(dictionary.get(tile.block).intValue()); output.writeInt(pack(tile.x, tile.y)); writeObject(output, tile.configType, tile.config, false); output.writeByte(tile.rotation);
            }
        }
        return bytes.toByteArray();
    }

    /** Mirrors LogicBlock.compress for editable processor source and relative links. */
    public static byte[] writeLogicConfig(String code, List<LogicLink> links) throws IOException {
        if (code == null || links == null) throw new IllegalArgumentException("logic code and links are required");
        byte[] source = code.getBytes(StandardCharsets.UTF_8); if (source.length > 1024 * 100) throw new IOException("Logic source is too large: " + source.length + " bytes");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            output.writeByte(1); output.writeInt(source.length); output.write(source); output.writeInt(links.size());
            for (LogicLink link : links) { if (link.name == null) throw new IOException("Logic link name is required"); output.writeUTF(link.name); output.writeShort(link.relativeX); output.writeShort(link.relativeY); }
        }
        return bytes.toByteArray();
    }

    private static void validateDimensions(int width, int height, int count) throws IOException {
        if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION) throw new IOException("Invalid schematic dimensions " + width + "x" + height);
        if (count < 0 || count > MAX_TILES) throw new IOException("Invalid schematic tile count " + count);
    }

    private static int pack(int x, int y) { return (x & 0xffff) << 16 | (y & 0xffff); }
    private static int unpackX(int packed) { return (short)(packed >>> 16); }
    private static int unpackY(int packed) { return (short)packed; }

    /** Mirrors the object tags used by Mindustry TypeIO.writeObject. */
    private static Object readObject(DataInputStream input, int type, boolean nested) throws IOException {
        switch (type) {
            case 0: return null;
            case 1: return Integer.valueOf(input.readInt());
            case 2: return Long.valueOf(input.readLong());
            case 3: return Float.valueOf(input.readFloat());
            case 4: return input.readUnsignedByte() == 0 ? null : input.readUTF();
            case 5: return new ContentRef(input.readUnsignedByte(), input.readShort());
            case 6: {
                rejectNested(nested, "integer array");
                int length = input.readShort(); checkArrayLength(length, "integer array");
                int[] out = new int[length]; for (int i = 0; i < length; i++) out[i] = input.readInt(); return out;
            }
            case 7: return new Point(input.readInt(), input.readInt());
            case 8: {
                rejectNested(nested, "point array"); int length = input.readUnsignedByte();
                Point[] out = new Point[length]; for (int i = 0; i < length; i++) { int packed = input.readInt(); out[i] = new Point(unpackX(packed), unpackY(packed)); } return out;
            }
            case 9: return new ContentRef(input.readUnsignedByte(), input.readShort());
            case 10: return Boolean.valueOf(input.readBoolean());
            case 11: return Double.valueOf(input.readDouble());
            case 12: {
                int packed = input.readInt();
                return new Point(unpackX(packed), unpackY(packed));
            }
            case 13: return Integer.valueOf(input.readUnsignedShort());
            case 14: {
                rejectNested(nested, "byte array"); int length = input.readInt(); if (length < 0 || length > MAX_CONFIG_BYTES) throw new IOException("Invalid byte-array length " + length);
                byte[] out = new byte[length]; input.readFully(out); return out;
            }
            case 15: return Integer.valueOf(input.readUnsignedByte()); // old unit-command encoding, retained for normalized rewrite
            case 16: {
                rejectNested(nested, "boolean array"); int length = input.readInt(); checkArrayLength(length, "boolean array");
                boolean[] out = new boolean[length]; for (int i = 0; i < length; i++) out[i] = input.readBoolean(); return out;
            }
            case 17: return Integer.valueOf(input.readInt()); // unit id
            case 18: {
                rejectNested(nested, "vector array"); int length = input.readUnsignedShort(); checkArrayLength(length, "vector array");
                float[][] out = new float[length][2]; for (int i = 0; i < length; i++) { out[i][0] = input.readFloat(); out[i][1] = input.readFloat(); } return out;
            }
            case 19: return new float[] { input.readFloat(), input.readFloat() };
            case 20: return Integer.valueOf(input.readUnsignedByte()); // team id
            case 21: {
                rejectNested(nested, "integer array"); int length = input.readShort(); checkArrayLength(length, "integer array"); // TypeIO.readInts: short length
                int[] out = new int[length]; for (int i = 0; i < length; i++) out[i] = input.readInt(); return out;
            }
            case 22: {
                rejectNested(nested, "object array"); int length = input.readInt(); checkArrayLength(length, "object array");
                Object[] out = new Object[length]; for (int i = 0; i < length; i++) { int nestedType = input.readUnsignedByte(); out[i] = new TypedValue(nestedType, readObject(input, nestedType, true)); } return out;
            }
            case 23: return Integer.valueOf(input.readUnsignedShort()); // unit command id
            default: throw new IOException("Unsupported Mindustry TypeIO object tag " + type);
        }
    }

    private static void writeObject(DataOutputStream output, int type, Object value, boolean nested) throws IOException {
        output.writeByte(type);
        switch (type) {
            case 0: return;
            case 1: output.writeInt(number(value, type).intValue()); return;
            case 2: output.writeLong(number(value, type).longValue()); return;
            case 3: output.writeFloat(number(value, type).floatValue()); return;
            case 4: if (value == null) output.writeByte(0); else { output.writeByte(1); output.writeUTF(String.valueOf(value)); } return;
            case 5: case 9: {
                ContentRef ref = require(value, ContentRef.class, type);
                if (ref.type < 0 || ref.type > 255 || ref.id < Short.MIN_VALUE || ref.id > Short.MAX_VALUE)
                    throw new IOException("Content reference does not fit TypeIO: " + ref);
                output.writeByte(ref.type);
                output.writeShort(ref.id);
                return;
            }
            case 6: { rejectNested(nested, "integer array"); int[] values = require(value, int[].class, type); checkArrayLength(values.length, "integer array"); output.writeShort(values.length); for (int item : values) output.writeInt(item); return; }
            case 7: { Point point = require(value, Point.class, type); output.writeInt(point.x); output.writeInt(point.y); return; }
            case 8: { rejectNested(nested, "point array"); Point[] values = require(value, Point[].class, type); if (values.length > 255) throw new IOException("Invalid point array length " + values.length); output.writeByte(values.length); for (Point point : values) output.writeInt(pack(point.x, point.y)); return; }
            case 10: output.writeBoolean(require(value, Boolean.class, type).booleanValue()); return;
            case 11: output.writeDouble(number(value, type).doubleValue()); return;
            case 12: { Point point = require(value, Point.class, type); output.writeInt(pack(point.x, point.y)); return; }
            case 13: output.writeShort(number(value, type).intValue()); return;
            case 14: { rejectNested(nested, "byte array"); byte[] values = require(value, byte[].class, type); if (values.length > MAX_CONFIG_BYTES) throw new IOException("Invalid byte-array length " + values.length); output.writeInt(values.length); output.write(values); return; }
            case 15: output.writeByte(value instanceof Number ? ((Number)value).intValue() : 0); return;
            case 16: { rejectNested(nested, "boolean array"); boolean[] values = require(value, boolean[].class, type); checkArrayLength(values.length, "boolean array"); output.writeInt(values.length); for (boolean item : values) output.writeBoolean(item); return; }
            case 17: output.writeInt(number(value, type).intValue()); return;
            case 18: { rejectNested(nested, "vector array"); float[][] values = require(value, float[][].class, type); checkArrayLength(values.length, "vector array"); output.writeShort(values.length); for (float[] item : values) { if (item == null || item.length != 2) throw new IOException("TypeIO vector array entries require two values"); output.writeFloat(item[0]); output.writeFloat(item[1]); } return; }
            case 19: { float[] values = require(value, float[].class, type); if (values.length != 2) throw new IOException("TypeIO vector requires two values"); output.writeFloat(values[0]); output.writeFloat(values[1]); return; }
            case 20: output.writeByte(number(value, type).intValue()); return;
            case 21: { rejectNested(nested, "integer array"); int[] values = require(value, int[].class, type); checkArrayLength(values.length, "integer array"); output.writeShort(values.length); for (int item : values) output.writeInt(item); return; }
            case 22: { rejectNested(nested, "object array"); Object[] values = require(value, Object[].class, type); checkArrayLength(values.length, "object array"); output.writeInt(values.length); for (Object item : values) { TypedValue typed = require(item, TypedValue.class, type); writeObject(output, typed.type, typed.value, true); } return; }
            case 23: output.writeShort(number(value, type).intValue()); return;
            default: throw new IOException("Unsupported Mindustry TypeIO object tag " + type);
        }
    }

    private static Number number(Object value, int type) throws IOException { if (!(value instanceof Number)) throw new IOException("TypeIO tag " + type + " requires a number"); return (Number)value; }
    private static <T> T require(Object value, Class<T> kind, int type) throws IOException { if (!kind.isInstance(value)) throw new IOException("TypeIO tag " + type + " requires " + kind.getSimpleName()); return kind.cast(value); }

    private static void rejectNested(boolean nested, String kind) throws IOException { if (nested) throw new IOException("Nested " + kind + " config is not valid in TypeIO"); }
    private static void checkArrayLength(int length, String kind) throws IOException { if (length < 0 || length > MAX_CONFIG_ARRAY) throw new IOException("Invalid " + kind + " length " + length); }
}
