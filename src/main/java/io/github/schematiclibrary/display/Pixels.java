package io.github.schematiclibrary.display;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Top-left row first, RGBA8888. Only the raster owns a mutable instance. */
public final class Pixels {
    private final int width, height;
    final int[] data;

    Pixels(int width, int height, int[] data) {
        this.width = width;
        this.height = height;
        this.data = data;
    }

    public int width() { return width; }
    public int height() { return height; }
    public int rgba(int x, int y) { return data[y * width + x]; }

    public void writeTo(ByteBuffer target) {
        target.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer().put(data);
    }

    /** Big-endian dimensions followed by a top-down RGBA8888 raster from compileRasters. */
    public static Pixels read(String path) {
        try (var input = Pixels.class.getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing asset");
            var data = new DataInputStream(input);
            int width = data.readInt(), height = data.readInt();
            byte[] bytes = new byte[width * height * 4];
            data.readFully(bytes);
            int[] pixels = new int[width * height];
            ByteBuffer.wrap(bytes).asIntBuffer().get(pixels);
            return new Pixels(width, height, pixels);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot load display image " + path, e);
        }
    }
}
