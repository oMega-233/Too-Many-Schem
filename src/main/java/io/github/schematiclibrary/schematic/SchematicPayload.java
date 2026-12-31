package io.github.schematiclibrary.schematic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.EOFException;
import java.util.LinkedHashMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Copy the original dictionary, tile order and configs without re-encoding them through the game. */
public final class SchematicPayload {
    private SchematicPayload() {}

    public static void copyBody(byte[] raw, OutputStream target) throws IOException {
        try (var data = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(raw, 5, raw.length - 5)))) {
            data.readInt(); // dimensions
            int tagCount = data.readUnsignedByte();
            for (int i = 0; i < tagCount; i++) {
                skipField(data);
                skipField(data);
            }
            byte[] buffer = new byte[8192];
            for (int n; (n = data.read(buffer)) != -1;) target.write(buffer, 0, n);
        }
    }

    private static void skipField(DataInputStream data) throws IOException {
        int size = data.readUnsignedShort();
        if (data.skipBytes(size) != size) throw new EOFException();
    }

    public static byte[] withLabels(SchematicInput input, String labels) throws IOException {
        var schematic = input.schematic().orElseThrow();
        var tags = new LinkedHashMap<>(schematic.tags);
        tags.put("labels", labels);
        if (tags.size() > 255) throw new IOException("Too many schematic metadata fields.");
        byte[] raw = input.rawBytes();
        var result = new ByteArrayOutputStream(raw.length);
        result.write(raw, 0, 5);
        try (var data = new DataOutputStream(new DeflaterOutputStream(result))) {
            data.writeShort(schematic.width);
            data.writeShort(schematic.height);
            data.writeByte(tags.size());
            for (var entry : tags.entrySet()) {
                data.writeUTF(entry.getKey());
                data.writeUTF(entry.getValue());
            }
            copyBody(raw, data);
        }
        return result.toByteArray();
    }
}
