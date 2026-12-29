package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.Graphics.Cursor.SystemCursor;
import arc.graphics.Color;
import arc.graphics.Texture;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.display.DisplayOverlay;
import io.github.schematiclibrary.mod.inspect.Inspection;
import io.github.schematiclibrary.mod.inspect.ReadOnlyConfig;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.core.UI;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog.SchematicImage;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** Each framebuffer covers just its own occupied bounds. The camera uses the union of both frames. */
public final class ReviewCanvas extends Element {
    private static final Color difference = Color.valueOf("ff4637dc");

    record Pair(Side left, Side right) {
        Markers differences(BlockCatalog catalog) {
            if (right == null) return new Markers(Set.of(), Set.of());
            var a = ProjectionBuilder.alignedKeys(left.file(), catalog, left.transform());
            var b = ProjectionBuilder.alignedKeys(right.file(), catalog, right.transform());
            var onlyLeft = new HashSet<Integer>();
            a.forEach((key, index) -> {
                if (b.remove(key) == null) onlyLeft.add(index);
            });
            return new Markers(onlyLeft, new HashSet<>(b.values()));
        }
    }

    record Markers(Set<Integer> left, Set<Integer> right) {}

    /** Desktop SchematicViewLayout.storageRotation. Only aligned pairs share this display turn.
     * The four rotated lower-left corners are the original lower-left, upper-left,
     * upper-right and lower-right. One bounds pass is enough to compare distances. */
    static Pair align(Side left, Side right, BlockCatalog catalog) {
        if (right == null) return new Pair(left, null);
        int turn = storageTurn(left, catalog);
        if (turn < 0) turn = storageTurn(right, catalog);
        if (turn <= 0) return new Pair(left, right);
        var rotation = new Transform(turn, false);
        return new Pair(new Side(left.file(), left.transform().then(rotation), left.prepared()),
            new Side(right.file(), right.transform().then(rotation), right.prepared()));
    }

    private static int storageTurn(Side side, BlockCatalog catalog) {
        Transform.Point storage = null;
        var bounds = new Camera();
        for (var tile : side.file().schematic().orElseThrow().tiles) {
            var block = catalog.find(tile.block).orElse(null);
            var center = side.transform().applyHalf(2 * tile.x + (block == null ? 0 : block.centerOffsetX2()),
                2 * tile.y + (block == null ? 0 : block.centerOffsetY2()));
            bounds.include(center.x(), center.y(), block == null ? 1 : block.size());
            if (storage == null && block != null && block.category() == BlockCatalog.Category.STORAGE) storage = center;
        }
        if (storage == null) return -1;
        boolean right = bounds.right - storage.x() < storage.x() - bounds.left;
        boolean upper = bounds.top - storage.y() < storage.y() - bounds.bottom;
        if (!right) return upper ? 1 : 0;
        // The desktop loop takes the first minimum, hence top-right wins a vertical tie.
        return bounds.top - storage.y() <= storage.y() - bounds.bottom ? 2 : 3;
    }

    /** Origin and pointer are local to this pane, even when the camera spans a pair. */
    record Viewport(float ox, float oy, float scale) {
        int tileX(float x) { return (int)Math.floor((x - ox) / scale); }
        int tileY(float y) { return (int)Math.floor((y - oy) / scale); }
    }

    static final class Camera {
        float zoom = 1, panX, panY;
        float fitWidth, fitHeight;
        boolean showBridges = true, showDifferences = true;
        int left, bottom, right, top;

        Camera() { clear(); }

        void clear() {
            reset();
            fitWidth = fitHeight = Float.POSITIVE_INFINITY;
            left = bottom = Integer.MAX_VALUE;
            right = top = Integer.MIN_VALUE;
        }

        void include(int x2, int y2, int size) {
            left = Math.min(left, x2 - size);
            bottom = Math.min(bottom, y2 - size);
            right = Math.max(right, x2 + size);
            top = Math.max(top, y2 + size);
        }

        void reset() {
            zoom = 1;
            panX = panY = 0;
        }

        private float fit(float width, float height) {
            width = Math.min(width, fitWidth);
            height = Math.min(height, fitHeight);
            float scale = Math.min((width - 32f) * 2 / (right - left), (height - 32f) * 2 / (top - bottom));
            // Only paired panes share a finite fit width. Leave a margin even for tiny layouts.
            float fit = Math.clamp(scale, 1f, 96f);
            return Float.isFinite(fitWidth) ? Math.max(1f, fit * .90f) : fit;
        }

        void scroll(float amount, float width, float height) {
            float scale = fit(width, height);
            float previous = zoom;
            zoom = Math.clamp((float)(scale * zoom * Math.pow(1.12, -amount)), 1f, 96f) / scale;
            panX *= zoom / previous;
            panY *= zoom / previous;
        }

        Viewport viewport(int frameLeft, int frameBottom, float width, float height) {
            float scale = zoom * fit(width, height);
            return new Viewport(width / 2 + panX + (frameLeft * 2 - left - right) * scale / 4,
                height / 2 + panY + (frameBottom * 2 - bottom - top) * scale / 4, scale);
        }

        void controls(Table tools, Library lib) {
            tools.check(lib.t("Hide arcs", "隐藏桥连线"), !showBridges, hide -> showBridges = !hide)
                .name("review-bridges").tooltip(lib.t("Hide bridge arcs but keep hover highlights", "悬停桥时仍高亮所在链"));
            tools.button(Icon.resize, this::reset).size(40f).padLeft(10).tooltip(lib.t("Fit", "适应窗口"));
        }
    }

    /** Single-file merge and clipboard previews use the same inspection and camera as either side of a pair. */
    public static void addSingle(BaseDialog dialog, Library lib, SchematicInput input) {
        var canvas = new ReviewCanvas(lib, Side.single(input), Set.of(), new Camera(), false);
        dialog.hidden(canvas::dispose);
        input.source().ifPresent(path -> dialog.cont.add(Management.literal(path.getFileName()))
            .color(Color.lightGray).minWidth(0).ellipsis(true).growX().tooltip(Management.literal(path)).row());
        input.schematic().ifPresent(data -> canvas.addSummary(dialog.cont, data));
        if (canvas.available()) {
            dialog.cont.add(canvas).grow().row();
            dialog.cont.table(tools -> {
                canvas.camera.controls(tools, lib);
                tools.label(canvas::status).wrap().growX().padLeft(8);
            }).growX().row();
        } else if (canvas.nativeCopy != null && !canvas.nativeCopy.tiles.isEmpty()) {
            // The host omitted unknown blocks. Tile indices no longer identify the source.
            dialog.cont.add(new SchematicImage(canvas.nativeCopy)).grow().row();
            dialog.cont.add(lib.t("Partial preview · missing blocks", "预览不完整 · 缺失方块")).row();
        } else dialog.cont.add(lib.t("Preview unavailable", "无法预览")).row();
    }

    String dimensions(MschSchematic data) {
        return data.width + "×" + data.height + lib.t(" tiles", " 格") + " · "
            + data.tiles.size() + lib.t(data.tiles.size() == 1 ? " block" : " blocks", " 个方块");
    }

    private void addSummary(Table header, MschSchematic data) {
        String description = data.tags.getOrDefault("description", "");
        String tags = labels();
        header.table(info -> {
            info.add(dimensions(data))
                .color(Color.lightGray);
            if (!tags.isBlank()) info.add(Dialogs.fittedLabel(tags)).padLeft(12).minWidth(0).ellipsis(true).tooltip(tags);
        }).growX().padBottom(4).row();
        if (!description.isBlank()) {
            header.pane(Styles.smallPane, pane -> pane.add(description).wrap().growX())
                .scrollX(false).maxHeight(76).growX().padBottom(4).row();
        }
    }

    private final Library lib;
    private final Side side;
    private final Camera camera;
    private final Schematic nativeCopy;
    private final Map<Integer, MschSchematic.Tile> transformed = new HashMap<>();
    private final Set<Integer> markers;
    private DisplayOverlay overlay;
    private Inspection inspection;
    private Texture image;
    private int left, bottom;
    private float mouseX, mouseY;
    private boolean hovering, dragged;
    private final GlyphLayout message = new GlyphLayout();
    private Schematic.Stile messageTile;
    private float messageWidth;

    ReviewCanvas(Library lib, Side side, Set<Integer> markers, Camera camera, boolean participating) {
        this.lib = lib;
        this.side = side;
        this.camera = camera;
        nativeCopy = lib.decode(side.file());
        this.markers = markers;
        if (nativeCopy == null || nativeCopy.tiles.isEmpty()) return;
        var saved = side.file().schematic().orElseThrow();
        if (nativeCopy.tiles.size != saved.tiles.size()) return;
        var visible = participating ? new HashSet<>(centers(side).values()) : Set.<Integer>of();
        var frame = new Camera();
        for (int i = 0; i < nativeCopy.tiles.size; i++) {
            if (participating && side.prepared() != null && !visible.contains(i)) continue;
            var tile = nativeCopy.tiles.get(i);
            int size = tile.block.size, offset = (size + 1) % 2;
            var center = side.transform().applyHalf(2 * tile.x + offset, 2 * tile.y + offset);
            frame.include(center.x(), center.y(), size);
            camera.include(center.x(), center.y(), size);
        }
        left = frame.left;
        bottom = frame.bottom;
        nativeCopy.width = (frame.right - left) / 2;
        nativeCopy.height = (frame.top - bottom) / 2;
        var original = new IdentityHashMap<Schematic.Stile, Integer>();
        for (int i = nativeCopy.tiles.size - 1; i >= 0; i--) {
            if (participating && side.prepared() != null && !visible.contains(i)) {
                nativeCopy.tiles.remove(i);
                continue;
            }
            var tile = nativeCopy.tiles.get(i);
            int offset = (tile.block.size + 1) % 2;
            var transform = side.transform();
            var center = transform.applyHalf(2 * tile.x + offset, 2 * tile.y + offset);
            tile.x = (short)((center.x() - left - 1 - offset) / 2);
            tile.y = (short)((center.y() - bottom - 1 - offset) / 2);
            if (tile.block.rotate) {
                tile.rotation = (byte)transform.applyRotation(tile.rotation & 3, tile.block.invertFlip);
            }
            tile.config = BuildPlan.pointConfig(tile.block, tile.config, point -> {
                var rotated = transform.applyPointConfig(point.x, point.y, offset);
                point.set(rotated.x(), rotated.y());
            });
            var source = saved.tiles.get(i);
            original.put(tile, i);
            transformed.put(i, MschSchematic.tile(source.block, tile.x, tile.y, source.config, source.configType, tile.rotation));
        }
        inspection = new Inspection(nativeCopy, tile ->
            ReadOnlyConfig.open(this, tile.block, saved, original.get(tile), lib.catalog()), this::showMessage);
        image = Inspection.texture(nativeCopy);
        if (lib.displays()) overlay = new DisplayOverlay(side.file(), null, false);
        touchable = Touchable.enabled;
        addListener(new InputListener() {
            private float lastX, lastY;

            @Override public void enter(InputEvent event, float x, float y, int pointer, Element from) {
                if (pointer != -1) return;
                hovering = true;
                mouseMoved(event, x, y);
                Core.scene.setScrollFocus(ReviewCanvas.this);
            }

            @Override public void exit(InputEvent event, float x, float y, int pointer, Element to) {
                if (pointer != -1) return;
                hovering = false;
                clearFocus();
            }

            @Override public boolean mouseMoved(InputEvent event, float x, float y) {
                mouseX = x;
                mouseY = y;
                if (hovering) {
                    var view = camera.viewport(left, bottom, width, height);
                    if (!dragged && inspection.inspectable(view.tileX(x), view.tileY(y))) Core.graphics.cursor(SystemCursor.hand);
                    else Core.graphics.restoreCursor();
                }
                return true;
            }

            @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (button != KeyCode.mouseLeft) return false;
                dragged = false;
                lastX = x;
                lastY = y;
                return true;
            }

            @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
                if (!dragged && Math.abs(x - lastX) + Math.abs(y - lastY) <= Scl.scl(3)) return;
                dragged = true;
                camera.panX += x - lastX;
                camera.panY += y - lastY;
                lastX = x;
                lastY = y;
                mouseMoved(event, x, y);
            }

            @Override public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                boolean panned = dragged;
                dragged = false;
                if (event.isTouchFocusCancel() || button != KeyCode.mouseLeft || hit(x, y, true) == null) return;
                mouseMoved(event, x, y);
                if (panned) return;
                var view = camera.viewport(left, bottom, width, height);
                inspection.open(view.tileX(x), view.tileY(y));
            }

            @Override public boolean scrolled(InputEvent event, float x, float y, float amountX, float amountY) {
                camera.scroll(amountY, width, height);
                mouseMoved(event, x, y);
                return true;
            }
        });
    }

    static Map<Transform.Point, Integer> centers(Side side) {
        var result = new HashMap<Transform.Point, Integer>();
        if (side.prepared() != null) {
            for (var tile : side.prepared().variants().getFirst().buildings()) {
                result.put(side.transform().applyHalf(tile.x2(), tile.y2()), tile.sourceIndex());
            }
        }
        return result;
    }

    boolean available() { return image != null; }
    String labels() { return nativeCopy == null ? "" : String.join("  ", nativeCopy.labels); }
    String status() { return overlay == null || overlay.status() == null ? "" : overlay.status(); }

    @Override public void draw() {
        if (image == null || !clipBegin()) return;
        try {
            var view = camera.viewport(left, bottom, width, height);
            float x0 = x + view.ox(), y0 = y + view.oy(), scale = view.scale();
            Draw.color();
            Draw.alpha(parentAlpha);
            Draw.rect(Draw.wrap(image), x0 + nativeCopy.width * scale / 2, y0 + nativeCopy.height * scale / 2,
                (nativeCopy.width + 2) * scale, (nativeCopy.height + 2) * scale);
            if (overlay != null) overlay.drawAt(x0, y0, scale, transformed::get, i -> side.transform());
            boolean inspect = hovering && !dragged;
            inspection.draw(x0, y0, scale, inspect ? view.tileX(mouseX) : -1,
                inspect ? view.tileY(mouseY) : -1, camera.showBridges);
            if (!camera.showDifferences) return;
            Draw.color(difference);
            Lines.stroke(Math.max(2f, scale * .08f));
            for (int index : markers) {
                var tile = transformed.get(index);
                if (tile == null) continue; // Hidden by the participating-only view.
                int size = lib.catalog().require(tile.block).size();
                Lines.rect(x0 + (tile.x - (size - 1) / 2) * scale, y0 + (tile.y - (size - 1) / 2) * scale,
                    size * scale, size * scale);
            }
        } finally {
            Draw.reset();
            Lines.stroke(1f);
            clipEnd();
        }
    }

    /** Read-only review panes are often too small for the game's world-scaled message below a tile. */
    private void showMessage(Schematic.Stile tile) {
        float pad = Scl.scl(8), gap = Scl.scl(14), w = Math.min(Scl.scl(360), width - 2 * pad);
        if (w <= 2 * pad) return;
        if (tile != messageTile || w != messageWidth) {
            messageTile = tile;
            messageWidth = w;
            String text = tile.config instanceof String value && !value.isEmpty()
                ? UI.formatIcons(value) : lib.t("Empty message", "空信息板");
            message.setText(Fonts.outline, text, Color.white, w - 2 * pad, Align.left, true);
        }
        float h = Math.min(height - 2 * pad, message.height + 2 * pad);
        if (h <= 0) return;
        float px = x + inset(mouseX, w, width, gap, pad);
        float py = y + height - inset(height - mouseY, h, height, gap, pad);
        Styles.black9.draw(px, py - h, w, h);
        Fonts.outline.draw(message, px + pad, py - pad);
    }

    static float inset(float pointer, float length, float extent, float gap, float pad) {
        float position = pointer + gap;
        if (position + length > extent - pad) position = pointer - gap - length;
        return Math.clamp(position, pad, extent - length - pad);
    }

    private void clearFocus() {
        if (Core.scene.getScrollFocus() == this) {
            Core.scene.setScrollFocus(null);
            Core.graphics.restoreCursor();
        }
    }

    void dispose() {
        clearFocus();
        if (inspection != null) inspection.close();
        if (overlay != null) overlay.dispose();
        if (nativeCopy != null) lib.disposePreview(nativeCopy);
        image = null;
    }
}
