package io.github.schematiclibrary.compare;

/** An orientation from the square's eight symmetries, followed by a half-tile translation. */
public record Transform(int quarterTurns, boolean mirrored, int dx2, int dy2) {
    public Transform {
        if (quarterTurns < 0 || quarterTurns > 3) {
            throw new IllegalArgumentException("quarterTurns must be 0..3");
        }
    }

    public Transform(int quarterTurns, boolean mirrored) {
        this(quarterTurns, mirrored, 0, 0);
    }

    /** x/y are measured in half tiles; odd coordinates represent even-sized block centres. */
    public Point applyHalf(int x2, int y2) {
        Point point = orient(x2, y2);
        return new Point(point.x() + dx2, point.y() + dy2);
    }

    /** Transform a relative tile vector; translations do not apply to link offsets. */
    public Point applyVector(int x, int y) {
        return orient(x, y);
    }

    /** Mindustry point configs are measured from the building anchor, including its even-size offset. */
    public Point applyPointConfig(int x, int y, int centerOffset2) {
        Point turned = orient(2 * x - centerOffset2, 2 * y - centerOffset2);
        int tx2 = turned.x() + centerOffset2;
        int ty2 = turned.y() + centerOffset2;
        if ((tx2 & 1) != 0 || (ty2 & 1) != 0) {
            throw new IllegalStateException("point configuration is not on the tile lattice");
        }
        return new Point(tx2 / 2, ty2 / 2);
    }

    /** Some blocks face the opposite direction after a reflection. */
    public int applyRotation(int rotation, boolean invertFlip) {
        int facing = applyRotation(rotation);
        return mirrored && invertFlip ? (facing + 2) & 3 : facing;
    }

    public int applyRotation(int rotation) {
        if (rotation < 0 || rotation > 3) throw new IllegalArgumentException("rotation must be 0..3");
        Point axis = switch (rotation) {
            case 0 -> new Point(1, 0);
            case 1 -> new Point(0, 1);
            case 2 -> new Point(-1, 0);
            default -> new Point(0, -1);
        };
        Point turned = orient(axis.x(), axis.y());
        if (turned.x() == 1) return 0;
        if (turned.y() == 1) return 1;
        if (turned.x() == -1) return 2;
        return 3;
    }

    public Transform translatedBy(int x2, int y2) {
        return new Transform(quarterTurns, mirrored, dx2 + x2, dy2 + y2);
    }

    /** Apply this transform, then {@code after}. */
    public Transform then(Transform after) {
        Point imageX = after.orient(orient(1, 0));
        Point imageY = after.orient(orient(0, 1));
        Point origin = after.applyHalf(dx2, dy2);
        for (int mirror = 0; mirror < 2; mirror++) {
            for (int turn = 0; turn < 4; turn++) {
                Transform candidate = new Transform(turn, mirror == 1, origin.x(), origin.y());
                if (candidate.orient(1, 0).equals(imageX) && candidate.orient(0, 1).equals(imageY)) {
                    return candidate;
                }
            }
        }
        throw new IllegalStateException("D4 composition failed");
    }

    public Transform inverse() {
        for (int mirror = 0; mirror < 2; mirror++) {
            for (int turn = 0; turn < 4; turn++) {
                Transform candidate = new Transform(turn, mirror == 1);
                Point origin = candidate.orient(-dx2, -dy2);
                candidate = candidate.translatedBy(origin.x(), origin.y());
                if (then(candidate).equals(new Transform(0, false))) return candidate;
            }
        }
        throw new IllegalStateException("D4 inverse failed");
    }

    private Point orient(Point point) {
        return orient(point.x(), point.y());
    }

    private Point orient(int x, int y) {
        if (mirrored) x = -x;
        return switch (quarterTurns) {
            case 0 -> new Point(x, y);
            case 1 -> new Point(-y, x);
            case 2 -> new Point(-x, -y);
            default -> new Point(y, -x);
        };
    }

    public record Point(int x, int y) { }
}
