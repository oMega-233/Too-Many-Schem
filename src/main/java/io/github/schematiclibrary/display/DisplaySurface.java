package io.github.schematiclibrary.display;

import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.CancellationException;

/**
 * CPU-only logic raster. Commands and transforms use bottom-left coordinates.
 * Storage and published images use the same top-down RGBA layout as an Arc Pixmap.
 */
final class DisplaySurface {
    private final int width, height;
    private final Pixels pixels;
    private final BitSet dirty = new BitSet(), different = new BitSet();
    private Snapshot baseline;
    private Matrix transform = Matrix.IDENTITY;
    private int color = 0xffffffff, stroke = 1;
    // Display pixels are opaque. Zero means the array is authoritative. Otherwise
    // one color represents the whole screen until a spatial write needs the array.
    private int uniform = 0x565666ff;

    DisplaySurface(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new Pixels(width, height, new int[width * height]);
    }

    record Snapshot(Pixels image, int color, int stroke, Matrix transform, int uniform) { }

    private void overwrite(int rgba) {
        if (uniform == rgba) return;
        uniform = rgba;
        dirty.set(0, height);
    }

    private void materialize() {
        if (uniform == 0) return;
        Arrays.fill(pixels.data, uniform);
        uniform = 0;
    }

    private static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    /** Playback may flush just one of many displays. Unchanged raster identities skip GL uploads. */
    Pixels framePixels() {
        return baseline != null && samePixels(baseline) ? baseline.image : snapshot().image;
    }

    Snapshot snapshot() {
        dirty.clear();
        different.clear();
        int[] copy = uniform == 0 ? pixels.data.clone() : new int[pixels.data.length];
        if (uniform != 0) Arrays.fill(copy, uniform);
        return baseline = new Snapshot(new Pixels(width, height, copy), color, stroke, transform, uniform);
    }

    /** A row stays different until the next command touching it actually restores it. */
    boolean samePixels(Snapshot expected) {
        if (baseline != expected) {
            if (expected.image.width() != width || expected.image.height() != height) return false;
            baseline = expected;
            dirty.set(0, height);
            different.clear();
        }
        if (uniform != 0 && expected.uniform != 0) return uniform == expected.uniform;
        materialize();
        for (int row = dirty.nextSetBit(0); row >= 0; row = dirty.nextSetBit(row + 1)) {
            int first = row * width, end = first + width;
            int i = first;
            while (i < end && pixels.data[i] == expected.image.data[i]) i++;
            different.set(row, i != end);
        }
        dirty.clear();
        return different.isEmpty();
    }

    static boolean sameState(Snapshot a, Snapshot b) {
        return a.color == b.color && a.stroke == b.stroke && a.transform.equals(b.transform)
            && a.image.width() == b.image.width() && Arrays.equals(a.image.data, b.image.data);
    }

    static int packSign(int value) { return (Math.abs(value) & 511) | (value < 0 ? 512 : 0); }
    static int unpackSign(int packed) { return (packed & 511) * ((packed & 512) == 0 ? 1 : -1); }
    private static int signed(double value) { return unpackSign(packSign((int)value)); }
    private static int channel(double value) { return Math.min(255, (int)value & 511); }
    private static int clearChannel(double value) { return Math.clamp(signed(value), 0, 255); }
    private static double scale(double value) { return signed((float)value / .05f) * .05f; }

    void command(String type, double[] args) {
        checkCancellation();
        switch (type) {
            case "clear" -> {
                int rgb = clearChannel(args[0]) << 24 | clearChannel(args[1]) << 16 | clearChannel(args[2]) << 8;
                overwrite(rgb | 255);
            }
            case "color" -> color = args.length == 1 ? (int)Double.doubleToRawLongBits(args[0])
                : channel(args[0]) << 24 | channel(args[1]) << 16 | channel(args[2]) << 8 | channel(args[3]);
            case "col" -> color = (int)Double.doubleToRawLongBits(args[0]);
            case "stroke" -> stroke = signed(args[0]);
            case "translate" -> transform = transform.translate(signed(args[0]), signed(args[1]));
            case "scale" -> transform = transform.scale(scale(args[0]), scale(args[1]));
            case "rotate" -> transform = transform.rotate(Math.toRadians(signed(args[2])));
            case "reset" -> transform = Matrix.IDENTITY;
            case "line" -> {
                if (stroke <= 0) return;
                double x = signed(args[0]), y = signed(args[1]), dx = signed(args[2]) - x, dy = signed(args[3]) - y;
                var local = transform.translate(x, y).rotate(Math.atan2(dy, dx));
                rect(local, -stroke / 2d, -stroke / 2d, Math.hypot(dx, dy) + stroke, stroke);
            }
            case "rect" -> rect(transform, signed(args[0]), signed(args[1]), signed(args[2]), signed(args[3]));
            case "lineRect" -> border(signed(args[0]), signed(args[1]), signed(args[2]), signed(args[3]));
            case "poly", "linePoly" -> polygon(signed(args[0]), signed(args[1]), Math.min(25, signed(args[2])),
                signed(args[3]), Math.toRadians(signed(args[4])), type.equals("linePoly"));
            case "triangle" -> fill(transform, signed(args[0]), signed(args[1]), signed(args[2]),
                signed(args[3]), signed(args[4]), signed(args[5]));
            default -> throw new IllegalArgumentException("Unsupported display command: " + type);
        }
    }

    private void rect(Matrix matrix, double x, double y, double w, double h) {
        if (matrix.b == 0 && matrix.c == 0) {
            double x1 = matrix.x(x, y), x2 = matrix.x(x + w, y);
            double y1 = height - matrix.y(x, y), y2 = height - matrix.y(x, y + h);
            int left = Math.max(0, center(Math.min(x1, x2))), right = Math.min(width, center(Math.max(x1, x2)));
            int first = Math.max(0, center(Math.min(y1, y2))), last = Math.min(height, center(Math.max(y1, y2)));
            if (left >= right || first >= last || (color & 255) == 0) return;
            if (left == 0 && right == width && first == 0 && last == height) {
                if ((color & 255) == 255 || uniform != 0) {
                    overwrite(over(uniform, premultiply(color)));
                    return;
                }
            }
            materialize();
            for (int row = first; row < last; row++) span(row, left, right);
            return;
        }
        fill(matrix, x, y, x + w, y, x + w, y + h, x, y + h);
    }

    private void border(int x, int y, int w, int h) {
        int left = Math.min(x, x + w), bottom = Math.min(y, y + h), t = Math.abs(stroke);
        w = Math.abs(w);
        h = Math.abs(h);
        if (t == 0) return;
        if (w <= 2 * t || h <= 2 * t) {
            rect(transform, left, bottom, w, h);
            return;
        }
        rect(transform, left, bottom, w, t);
        rect(transform, left, bottom + h - t, w, t);
        rect(transform, left, bottom + t, t, h - 2 * t);
        rect(transform, left + w - t, bottom + t, t, h - 2 * t);
    }

    private void polygon(int x, int y, int sides, int radius, double rotation, boolean outline) {
        if (sides < 3 || outline && stroke <= 0) return;
        double offset = outline ? stroke / (2 * Math.cos(Math.PI / sides)) : 0;
        double outer = Math.abs(radius) + offset, inner = Math.abs(radius) - offset;
        if (radius < 0) rotation += Math.PI;
        int rings = outline && inner > 0 ? 2 : 1;
        double[] points = new double[2 * (sides + 1) * rings];
        int p = 0;
        for (int ring = 0; ring < rings; ring++) {
            double r = ring == 0 ? outer : inner;
            for (int i = 0; i <= sides; i++) {
                double angle = rotation + 2 * Math.PI * (i % sides) / sides;
                points[p++] = x + Math.cos(angle) * r;
                points[p++] = y + Math.sin(angle) * r;
            }
        }
        fill(transform, points);
    }

    /** Even-odd spans sampled at pixel centers. The two ring connectors cancel. */
    private void fill(Matrix matrix, double... points) {
        double low = height, high = 0;
        for (int i = 0; i < points.length; i += 2) {
            double x = points[i], y = points[i + 1];
            points[i] = matrix.x(x, y);
            double row = points[i + 1] = height - matrix.y(x, y);
            low = Math.min(low, row);
            high = Math.max(high, row);
        }
        int first = Math.max(0, center(low)), last = Math.min(height, center(high));
        if (first >= last || (color & 255) == 0) return;
        materialize();
        double[] cuts = new double[points.length / 2];
        for (int row = first; row < last; row++) {
            double y = row + .5;
            int count = 0;
            for (int i = 0, j = points.length - 2; i < points.length; j = i, i += 2) {
                double a = points[i + 1], b = points[j + 1];
                if ((a > y) != (b > y))
                    cuts[count++] = points[i] + (points[j] - points[i]) * ((y - a) / (b - a));
            }
            Arrays.sort(cuts, 0, count);
            for (int i = 1; i < count; i += 2) {
                int start = Math.max(0, center(cuts[i - 1])), end = Math.min(width, center(cuts[i]));
                if (start >= end) continue;
                span(row, start, end);
            }
        }
    }

    private void span(int row, int start, int end) {
        dirty.set(row);
        int from = row * width + start, to = row * width + end;
        if ((color & 255) == 255) {
            Arrays.fill(pixels.data, from, to, color);
        } else {
            int src = premultiply(color);
            for (int p = from; p < to; p++) pixels.data[p] = over(pixels.data[p], src);
        }
    }

    private static int center(double value) { return (int)Math.ceil(value - .5); }

    void drawSurface(DisplaySurface source, double[] args) {
        if (source == this) throw new IllegalArgumentException("A display cannot draw itself");
        checkCancellation();
        source.materialize();
        image(source.pixels, args);
    }

    void image(Pixels icon, double[] args) {
        if (icon == null) return;
        double scale = signed(args[3]) / (double)icon.width();
        blit(icon, transform.translate(signed(args[0]), signed(args[1]))
            .rotate(Math.toRadians(signed(args[4]))).scale(scale, -scale)
            .translate(-icon.width() / 2d, -icon.height() / 2d));
    }

    void glyph(Pixels glyph, double x, double y) {
        blit(glyph, transform.translate(x, y + glyph.height()).scale(1, -1));
    }

    private void blit(Pixels image, Matrix matrix) {
        checkCancellation();
        var inverse = matrix.inverse();
        if (inverse == null) return;
        double left = width, right = 0, bottom = height, top = 0;
        for (int i = 0; i < 4; i++) {
            double u = (i & 1) * image.width(), v = (i >> 1) * image.height();
            double x = matrix.x(u, v), y = matrix.y(u, v);
            left = Math.min(left, x);
            right = Math.max(right, x);
            bottom = Math.min(bottom, y);
            top = Math.max(top, y);
        }
        int start = Math.max(0, center(left)), end = Math.min(width, center(right));
        materialize();
        for (int y = Math.max(0, center(bottom)); y < Math.min(height, center(top)); y++) {
            int row = height - 1 - y;
            dirty.set(row);
            for (int x = start; x < end; x++) {
                double u = inverse.x(x + .5, y + .5), v = inverse.y(x + .5, y + .5);
                if (u < 0 || v < 0 || u >= image.width() || v >= image.height()) continue;
                int p = row * width + x;
                pixels.data[p] = over(pixels.data[p], sample(image, u, v));
            }
        }
    }

    /** Filter premultiplied colors so transparent texels never darken a glyph or icon edge. */
    private int sample(Pixels image, double u, double v) {
        double x = Math.clamp(u - .5, 0, image.width() - 1);
        double y = Math.clamp(v - .5, 0, image.height() - 1);
        int x0 = (int)x, y0 = (int)y;
        int fx = (int)((x - x0) * 256), fy = (int)((y - y0) * 256);
        int a = texel(image, x0, y0);
        if ((fx | fy) == 0) return a;
        int x1 = Math.min(x0 + 1, image.width() - 1), y1 = Math.min(y0 + 1, image.height() - 1);
        int b = texel(image, x1, y0), c = texel(image, x0, y1), d = texel(image, x1, y1);
        if (a == b && a == c && a == d) return a;
        int result = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int top = (a >>> shift & 255) * (256 - fx) + (b >>> shift & 255) * fx;
            int bottom = (c >>> shift & 255) * (256 - fx) + (d >>> shift & 255) * fx;
            result |= ((top * (256 - fy) + bottom * fy + 32768) >>> 16) << shift;
        }
        return result;
    }

    private int texel(Pixels image, int x, int y) {
        int rgba = image.rgba(x, y);
        return premultiply(color == -1 ? rgba : tint(rgba, color));
    }

    private static int tint(int source, int color) {
        int tinted = 0;
        for (int shift = 0; shift <= 24; shift += 8)
            tinted |= ((source >>> shift & 255) * (color >>> shift & 255) / 255) << shift;
        return tinted;
    }

    private static int scaleRgb(int rgba, int alpha) {
        int result = 0;
        for (int shift = 8; shift <= 24; shift += 8)
            result |= (((rgba >>> shift & 255) * alpha + 127) / 255) << shift;
        return result;
    }

    private static int premultiply(int rgba) {
        int alpha = rgba & 255;
        return alpha == 255 ? rgba : scaleRgb(rgba, alpha) | alpha;
    }

    /** Source is premultiplied. Destination and the resulting screen are always opaque. */
    private static int over(int dst, int src) {
        int alpha = src & 255;
        if (alpha == 255) return src;
        if (alpha == 0) return dst;
        return (src | 255) + scaleRgb(dst, 255 - alpha);
    }

    /** Post-multiplied 2D affine transforms, also kept as immutable drawing state. */
    private record Matrix(double a, double b, double c, double d, double tx, double ty) {
        static final Matrix IDENTITY = new Matrix(1, 0, 0, 1, 0, 0);
        double x(double x, double y) { return a * x + c * y + tx; }
        double y(double x, double y) { return b * x + d * y + ty; }
        Matrix translate(double x, double y) { return new Matrix(a, b, c, d, x(x, y), y(x, y)); }
        Matrix scale(double x, double y) { return new Matrix(a * x, b * x, c * y, d * y, tx, ty); }
        Matrix rotate(double radians) {
            double cos = Math.cos(radians), sin = Math.sin(radians);
            return new Matrix(a * cos + c * sin, b * cos + d * sin, c * cos - a * sin, d * cos - b * sin, tx, ty);
        }
        Matrix inverse() {
            double det = a * d - b * c;
            if (det == 0 || !Double.isFinite(det)) return null;
            return new Matrix(d / det, -b / det, -c / det, a / det,
                (c * ty - d * tx) / det, (b * tx - a * ty) / det);
        }
    }
}
