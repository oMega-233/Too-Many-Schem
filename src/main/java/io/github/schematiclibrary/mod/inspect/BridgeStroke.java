package io.github.schematiclibrary.mod.inspect;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.math.geom.Bezier;
import arc.math.geom.Vec2;

/** Solid ribbon with a one-screen-pixel alpha ramp along each edge, including round caps. */
final class BridgeStroke {
    private final Vec2 from = new Vec2(), control = new Vec2(), to = new Vec2();
    private final Bezier<Vec2> path = new Bezier<>(from, control, to);
    private final Vec2 a = new Vec2(), b = new Vec2(), na = new Vec2(), nb = new Vec2();
    private final Color center = new Color(), edge = new Color();
    private float pixel, inner, outer, solid, clear;

    void begin() {
        pixel = 1f / Draw.trans().getScale(a).x;
    }

    void style(float width, Color color) {
        inner = Math.max(0, (width - pixel) / 2);
        outer = inner + pixel;
        // Preserve integrated coverage for strokes narrower than a pixel.
        solid = center.set(color).mulA(Math.min(1f, width / pixel)).toFloatBits();
        clear = edge.set(color).a(0).toFloatBits();
    }

    void curve(float x, float y, float cx, float cy, float ex, float ey, int steps) {
        from.set(x, y);
        control.set(cx, cy);
        to.set(ex, ey);
        a.set(from);
        na.set(control).sub(from).nor().rotate90(1);
        for (int i = 1; i <= steps; i++) {
            float t = (float)i / steps;
            path.valueAt(b, t);
            path.derivativeAt(nb, t).nor().rotate90(1);
            segment();
            a.set(b);
            na.set(nb);
        }
    }

    void arm(float x, float y, float tx, float ty) {
        a.set(x, y);
        b.set(tx, ty);
        na.set(b).sub(a).nor().rotate90(1);
        nb.set(na);
        segment();
        cap(tx, ty);
    }

    private void segment() {
        band(-outer, clear, -inner, solid);
        if (inner > 0) band(-inner, solid, inner, solid);
        band(inner, solid, outer, clear);
    }

    private void band(float left, float lc, float right, float rc) {
        Fill.quad(a.x+na.x*left, a.y+na.y*left, lc, b.x+nb.x*left, b.y+nb.y*left, lc,
            b.x+nb.x*right, b.y+nb.y*right, rc, a.x+na.x*right, a.y+na.y*right, rc);
    }

    void cap(float x, float y) {
        int sides = Math.max(8, (int)Math.ceil(6*Math.sqrt(outer / pixel)));
        if (inner > 0) {
            Draw.color(solid);
            Fill.poly(x, y, sides, inner);
        }
        Fill.lightInner(x, y, sides, inner, outer, 0, center, edge);
    }
}
