package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Pixmap;
import arc.graphics.Pixmaps;
import arc.graphics.Texture;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.graphics.g2d.TextureRegion;
import arc.input.KeyCode;
import arc.math.geom.Bresenham2;
import arc.math.geom.Geometry;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.layout.Scl;
import arc.struct.IntSeq;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.FileChooser;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.blocks.logic.CanvasBlock;

import java.util.Arrays;
import java.util.function.Consumer;

/** CanvasEditDialog gestures and palette without a CanvasBuild or its periodic configure RPC. */
final class DraftCanvasDialog extends BaseDialog {
    private final CanvasBlock block;
    private final int size;
    private final Pixmap pixels;
    private final Texture texture;
    private boolean grid = true, fill;
    private int brush;

    DraftCanvasDialog(CanvasBlock block, Object value, Consumer<byte[]> apply) {
        super("");
        this.block = block;
        size = block.canvasSize;
        int length = (size*size*block.bitsPerPixel + 7)/8;
        byte[] before = value == null ? new byte[length] : (byte[]) value;
        if (before.length != length) throw new IllegalArgumentException("Invalid canvas data / 画板数据长度错误");
        pixels = block.makePixmap(before, new Pixmap(size, size));
        texture = new Texture(pixels);
        brush = block.palette[0];
        // CanvasEditDialog intentionally omits the title and puts the palette below the image.
        titleTable.remove();
        closeOnBack();
        hidden(() -> {
            texture.dispose();
            pixels.dispose();
        });

        var board = cont.table(Tex.pane, t -> t.add(new Board()).name("canvas-pixels")).colspan(3).get();
        resized(true, () -> {
            float space = Core.scene.getHeight()/Scl.scl() - 160 - 44*Math.ceilDiv(block.palette.length, 8);
            board.getCells().first().size(Math.clamp(space, 96, 480));
            board.invalidateHierarchy();
        });
        cont.row();
        cont.table(Tex.button, t -> t.button(Icon.grid, Styles.clearNoneTogglei, () -> grid = !grid)
            .size(44).checked(b -> grid));
        cont.table(Tex.button, t -> {
            for (int i = 0; i < block.palette.length; i++) {
                if (i != 0 && i % 8 == 0) t.row();
                int rgba = block.palette[i];
                var button = t.button(Tex.whiteui, Styles.squareTogglei, 30, () -> brush = rgba)
                    .name("canvas-color-" + i).size(44).checked(b -> brush == rgba).get();
                button.getStyle().imageUpColor = new Color(rgba);
            }
        });
        cont.table(Tex.button, t -> t.button(Icon.fill, Styles.clearNoneTogglei, () -> fill = !fill)
            .name("canvas-fill").size(44).checked(b -> fill));
        buttons.defaults().size(160, 64);
        buttons.button("@cancel", Icon.cancel, this::hide).name("canvas-cancel");
        buttons.button("@import", Icon.image, () -> FileChooser.open("png", "jpeg").submit(this::importFrom));
        buttons.button("@export", Icon.export, () -> FileChooser.export("canvas", "png", file -> {
            if (isShown()) file.writePng(pixels);
        }));
        buttons.button("@ok", Icon.ok, () -> {
            byte[] after = encodePixels();
            if (!Arrays.equals(before, after)) apply.accept(after);
            hide();
        }).name("canvas-apply");
    }

    private byte[] encodePixels() {
        int bits = block.bitsPerPixel;
        byte[] data = new byte[(size*size*bits + 7)/8];
        for (int i = 0; i < size*size; i++) {
            int index = block.colorToIndex.get(pixels.get(i%size, i/size));
            for (int bit = 0; bit < bits; bit++) {
                int pos = i*bits + bit;
                data[pos >>> 3] |= (byte)(((index >>> bit) & 1) << (pos & 7));
            }
        }
        return data;
    }

    private void importFrom(Fi file) {
        if (!isShown()) return;
        try {
            Pixmap source = new Pixmap(file);
            try {
                float ratio = Math.max(1f, Math.max(source.width, source.height)/(float)size);
                int w = Math.max(1, (int)(source.width/ratio)), h = Math.max(1, (int)(source.height/ratio));
                pixels.fill(block.palette[0]);
                pixels.draw(source, 0, 0, source.width, source.height, (size-w)/2, (size-h)/2, w, h);
                Color sample = new Color(), candidate = new Color();
                for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
                    int c = pixels.get(x, y);
                    sample.set(Color.ai(c) < 255 ? Pixmap.blend(block.palette[0], c) : c);
                    float best = Float.POSITIVE_INFINITY;
                    for (int value : block.palette) {
                        float distance = sample.dst(candidate.set(value));
                        if (distance < best) {
                            pixels.set(x, y, value);
                            best = distance;
                        }
                    }
                }
                texture.draw(pixels);
            } finally {
                source.dispose();
            }
        } catch (RuntimeException e) {
            Vars.ui.showException("@editor.errorload", e);
        }
    }

    private final class Board extends Element {
        private final TextureRegion image = new TextureRegion(texture);
        private int lastX, lastY;

        Board() {
            addListener(new InputListener() {
                @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    lastX = column(x);
                    lastY = row(y);
                    if (!pixels.in(lastX, lastY)) return false;
                    if (button == KeyCode.mouseMiddle) brush = pixels.get(lastX, lastY);
                    if (button != KeyCode.mouseLeft) return false;
                    if (fill) {
                        flood(lastX, lastY);
                        texture.draw(pixels);
                    } else paint(lastX, lastY);
                    return !fill;
                }

                @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    int cx = column(x), cy = row(y);
                    Bresenham2.line(lastX, lastY, cx, cy, Board.this::paint);
                    lastX = cx;
                    lastY = cy;
                }
            });
        }

        private int column(float x) { return (int)Math.floor(x*size/width); }
        private int row(float y) { return size - 1 - (int)Math.floor(y*size/height); }

        private void paint(int x, int y) {
            if (!pixels.in(x, y) || pixels.get(x, y) == brush) return;
            pixels.set(x, y, brush);
            Pixmaps.drawPixel(texture, x, y, brush);
        }

        private void flood(int x, int y) {
            int source = pixels.get(x, y);
            if (source == brush) return;
            IntSeq queue = new IntSeq();
            queue.add(y*size + x);
            pixels.set(x, y, brush);
            while (!queue.isEmpty()) {
                int index = queue.pop();
                for (int i = 0; i < 4; i++) {
                    int nx = index%size + Geometry.d4x(i), ny = index/size + Geometry.d4y(i);
                    if (pixels.in(nx, ny) && pixels.get(nx, ny) == source) {
                        pixels.set(nx, ny, brush);
                        queue.add(ny*size + nx);
                    }
                }
            }
        }

        @Override public void draw() {
            Draw.alpha(parentAlpha);
            Draw.rect(image, x+width/2, y+height/2, width, height);
            float step = width/size;
            if (grid) {
                int jump = Math.max(1, (int)(10 / step));
                for (int i = 0; i <= size; i += jump) {
                    Fill.crect((int)(x + i*step - 1), y - 1, 2, height);
                    Fill.crect(x - 1, (int)(y + i*step - 1), width, 2);
                }
            }
            var pointer = screenToLocalCoordinates(Core.input.mouse());
            int cx = column(pointer.x), cy = row(pointer.y);
            if (pixels.in(cx, cy)) {
                Lines.stroke(Scl.scl(6));
                Draw.color(Pal.accent);
                Lines.rect(x+cx*step, y+(size-1-cy)*step, step, step, Lines.getStroke()-1);
            }
            Draw.reset();
        }
    }
}
