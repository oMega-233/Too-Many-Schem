package io.github.schematiclibrary.display;

import arc.graphics.PixmapIO;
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

    /** Pure Java PNG decode, independent of native Pixmaps and the game's atlas. */
    public static Pixels read(String path) {
        try (var input = Pixels.class.getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing asset");
            var reader = new PixmapIO.PngReader();
            var buffer = reader.read(input);
            int[] pixels = new int[reader.width * reader.height];
            buffer.rewind().order(ByteOrder.BIG_ENDIAN).asIntBuffer().get(pixels);
            return new Pixels(reader.width, reader.height, pixels);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot load display image " + path, e);
        }
    }
}
