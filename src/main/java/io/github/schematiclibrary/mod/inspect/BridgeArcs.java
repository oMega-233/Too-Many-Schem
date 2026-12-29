package io.github.schematiclibrary.mod.inspect;

import arc.Core;
import arc.Events;
import arc.graphics.Blending;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.ScissorStack;
import arc.graphics.gl.FrameBuffer;
import arc.math.Mat;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.math.geom.Vec2;
import mindustry.game.EventType;
import mindustry.game.Schematic;
import mindustry.game.Schematic.Stile;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.ItemBridge;

import java.util.*;

/** Arc equivalent of BridgeLinkRenderer. Topology and colors belong to one immutable preview. */
public final class BridgeArcs {
    private static final Color[] colors = {
        Color.valueOf("64dcff"), Color.valueOf("ffc55b"), Color.valueOf("d397ff"), Color.valueOf("7de79c")
    };
    private static final Color outline = Color.valueOf("0c1219e6"), liquid = Color.valueOf("7eddef"),
        phase = Color.valueOf("f3c7ff"), item = Color.valueOf("dffaff");

    static final class Node {
        final Stile tile;
        final List<Node> incoming = new ArrayList<>();
        final List<Color> arms = new ArrayList<>();
        Node next;
        Color color;

        Node(Stile tile) { this.tile = tile; }
    }

    private final Map<Integer, Node> cells = new HashMap<>();
    private final List<Node> nodes = new ArrayList<>();
    private final Set<Node> focused = new HashSet<>();
    private final Vec2 screen = new Vec2();
    private final BridgeStroke stroke = new BridgeStroke();
    private Node focus;

    public BridgeArcs(Schematic schematic) {
        for (var tile : schematic.tiles) {
            if (!(tile.block instanceof ItemBridge || tile.block instanceof DirectionBridge)) continue;
            var node = new Node(tile);
            nodes.add(node);
            cells.put(Point2.pack(tile.x, tile.y), node);
        }
        // Desktop screen coordinates increase downwards. Keep its edge order and handedness.
        nodes.sort(Comparator.comparingInt((Node n) -> -n.tile.y).thenComparingInt(n -> n.tile.x));
        for (Node node : nodes) {
            node.next = target(node.tile);
            if (node.next != null) node.next.incoming.add(node);
        }
        colorChains();
        for (Node node : nodes) {
            if (node.next != null) continue;
            for (Node source : node.incoming) if (!node.arms.contains(source.color)) node.arms.add(source.color);
            if (node.arms.isEmpty()) node.arms.add(node.tile.block.hasLiquids ? liquid :
                node.tile.block.name.equals("phase-conveyor") ? phase : item);
        }
    }

    Node at(int x, int y) { return cells.get(Point2.pack(x, y)); }

    private Node target(Stile tile) {
        if (tile.block instanceof DirectionBridge bridge) {
            int dx = Geometry.d4x(tile.rotation), dy = Geometry.d4y(tile.rotation);
            for (int i = 1; i <= bridge.range; i++) {
                Node found = at(tile.x + i*dx, tile.y + i*dy);
                if (found != null && found.tile.block == bridge) return found;
            }
            return null;
        }
        Node found = endpoint(tile);
        if (found == null) return null;
        Stile to = found.tile;
        return BridgeLinks.valid((ItemBridge)tile.block, tile.x, tile.y, to.block, to.x, to.y,
            endpoint(to) == at(tile.x, tile.y)) ? found : null;
    }

    private Node endpoint(Stile tile) {
        if (tile.config instanceof Point2 p) return at(tile.x + p.x, tile.y + p.y);
        if (tile.config instanceof Integer packed) return cells.get(packed); // v0 absolute coordinates
        return null;
    }

    /** A chain continues through exactly one incoming edge. Orthogonal spans intersect
     * iff they share a lattice point, including ends. Count each older chain only once. */
    private void colorChains() {
        Map<Integer, List<Integer>> crossings = new HashMap<>();
        var palette = new ArrayList<Integer>();
        for (Node start : nodes) {
            if (start.next == null || start.color != null) continue;
            var chain = new HashSet<Node>();
            var pending = new ArrayDeque<Node>();
            pending.add(start);
            while (!pending.isEmpty()) {
                var n = pending.removeFirst();
                if (!chain.add(n)) continue;
                if (n.incoming.size() == 1) pending.add(n.incoming.getFirst());
                if (n.next.next != null && n.next.incoming.size() == 1) pending.add(n.next);
            }
            var points = new HashSet<Integer>();
            for (Node n : chain) {
                var from = n.tile;
                var to = n.next.tile;
                int dx = Integer.signum(to.x - from.x), dy = Integer.signum(to.y - from.y);
                int length = Math.max(Math.abs(to.x - from.x), Math.abs(to.y - from.y));
                for (int i = 0; i <= length; i++) points.add(Point2.pack(from.x + i*dx, from.y + i*dy));
            }
            int id = palette.size();
            int[] conflicts = new int[colors.length];
            var seen = new HashSet<Integer>();
            for (int point : points) {
                var previous = crossings.computeIfAbsent(point, k -> new ArrayList<>());
                for (int other : previous) if (seen.add(other)) conflicts[palette.get(other)]++;
                previous.add(id);
            }
            int chosen = id % colors.length;
            for (int i = 0; i < colors.length; i++) if (conflicts[i] < conflicts[chosen]) chosen = i;
            palette.add(chosen);
            for (Node node : chain) node.color = colors[chosen];
        }
    }

    Set<Node> focus(int x, int y) {
        Node next = at(x, y);
        if (next == focus) return focused;
        focus = next;
        focused.clear();
        if (focus == null) return focused;
        var pending = new ArrayDeque<Node>();
        pending.add(focus);
        while (!pending.isEmpty()) {
            Node n = pending.removeFirst();
            if (focused.add(n)) pending.addAll(n.incoming);
        }
        // Never follow another input backwards from a downstream merge.
        for (Node n = focus.next; n != null && focused.add(n); n = n.next) { }
        return focused;
    }

    public void draw(float ox, float oy, float scale, int hoverX, int hoverY, boolean showAll) {
        if (nodes.isEmpty()) return;
        focus(hoverX, hoverY);
        if (!showAll && focus == null) return;
        float color = Draw.getColorPacked(), mix = Draw.getMixColorPacked();
        var blend = Draw.getBlend();
        stroke.begin();
        try {
            Draw.mixcol();
            if (blend != Blending.normal) {
                Draw.flush();
                Draw.blend();
            }
            if (showAll && focused.size() < nodes.size()) {
                Layer.begin();
                try {
                    paint(ox, oy, scale, false);
                } finally {
                    Layer.end();
                }
            }
            if (focus != null) paint(ox, oy, scale, true);
        } finally {
            Draw.color(color);
            Draw.mixcol(mix);
            if (blend != Blending.normal) {
                Draw.flush();
                Draw.blend(blend);
            }
        }
    }

    private void paint(float ox, float oy, float scale, boolean highlight) {
        for (Node node : nodes) {
            if (node.next == null || focused.contains(node) != highlight) continue;
            link(ox + (node.tile.x+.5f)*scale, oy + (node.tile.y+.5f)*scale,
                ox + (node.next.tile.x+.5f)*scale, oy + (node.next.tile.y+.5f)*scale, scale, node.color);
        }
        for (Node node : nodes) {
            if (node.next != null || focused.contains(node) != highlight) continue;
            endpoint(ox + (node.tile.x+.5f)*scale, oy + (node.tile.y+.5f)*scale, scale*node.tile.block.size, node.arms);
        }
    }

    private boolean visible(float x, float y) {
        screen.set(x, y).mul(Draw.trans());
        return ScissorStack.getViewport().contains(screen);
    }

    private void link(float x, float y, float tx, float ty, float tile, Color color) {
        float dx = tx-x, dy = ty-y, length = (float)Math.hypot(dx, dy);
        float bow = Math.min(tile*1.7f, length*.8f) / length;
        float mx = (x+tx)/2, my = (y+ty)/2;
        if (!visible(mx + dy*bow/2, my - dx*bow/2) && visible(mx - dy*bow/2, my + dx*bow/2)) bow = -bow;
        float cx = mx + dy*bow, cy = my - dx*bow;
        float end = (float)Math.hypot(tx-cx, ty-cy);
        float ux = (tx-cx)/end, uy = (ty-cy)/end;
        float ex = tx - ux*tile*.3f, ey = ty - uy*tile*.3f;
        int steps = Math.clamp((int)Math.ceil(Math.sqrt(tile*4)), 6, 48);
        float head = tile*.2f;
        for (int pass = 0; pass < 2; pass++) {
            stroke.style(tile/10 + (pass == 0 ? tile/16 : 0), pass == 0 ? outline : color);
            stroke.curve(x, y, cx, cy, ex, ey, steps);
            stroke.cap(ex, ey);
            stroke.arm(ex, ey, ex - ux*head - uy*head*.65f, ey - uy*head + ux*head*.65f);
            stroke.arm(ex, ey, ex - ux*head + uy*head*.65f, ey - uy*head - ux*head*.65f);
        }
        stroke.style(tile/5, color);
        stroke.cap(x, y);
    }

    private void endpoint(float x, float y, float size, List<Color> arms) {
        float r = size * 5/32;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < 4; i++) {
                if (pass == 0) stroke.style(size/8, outline);
                else stroke.style(size/16, arms.get(i % arms.size()));
                stroke.arm(x, y, x + (i == 0 || i == 3 ? -r : r), y + (i < 2 ? r : -r));
            }
        }
    }

    /** Composite the complete dim layer once, so crossing strokes, dots and outlines
     * never build up alpha. One screen-sized scratch texture serves all open views. */
    private static final class Layer {
        private static final FrameBuffer buffer = new FrameBuffer();
        private static final Blending premultiplied = new Blending(Gl.one, Gl.oneMinusSrcAlpha);
        private static final Mat transform = new Mat(), projection = new Mat(), identity = new Mat();
        static { Events.on(EventType.DisposeEvent.class, e -> buffer.dispose()); }

        static void begin() {
            buffer.resize(Core.graphics.getWidth(), Core.graphics.getHeight());
            buffer.begin(Color.clear);
        }

        static void end() {
            buffer.end();
            transform.set(Draw.trans());
            projection.set(Draw.proj());
            int w = buffer.getWidth(), h = buffer.getHeight();
            try {
                Draw.trans(identity);
                Draw.proj(0, 0, w, h);
                // RGB already contains coverage from the first pass. Do not apply alpha twice.
                Draw.blend(premultiplied);
                Draw.color(.5f, .5f, .5f, .5f);
                Draw.rect(Draw.wrap(buffer.getTexture()), w/2f, h/2f, w, -h);
                Draw.flush(); // SpriteBatch does not flush when changing the blend mode.
            } finally {
                Draw.blend();
                Draw.proj(projection);
                Draw.trans(transform);
            }
        }
    }
}
