package io.github.schematiclibrary.mod.inspect;

import arc.Core;
import arc.Graphics.Cursor.SystemCursor;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Dialog;
import arc.scene.ui.TextArea;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.BuildingInspector;
import io.github.schematiclibrary.schematic.BuildingInspector.Link;
import mindustry.Vars;
import mindustry.core.UI;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.blocks.logic.LogicBlock;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/** Inspect the untransformed tile. Neither the game world nor a draft is involved. */
public final class ReadOnlyConfig extends Dialog {
    private ReadOnlyConfig(String title) {
        super(title);
        name = "read-only-inspector";
        setModal(false);
        setMovable(true);
        setResizable(true);
        setResizeBorder(Math.round(Scl.scl(10)));
        background(Tex.button);
        // Arc moves dialogs by their top margin. Put the title in that area.
        setClip(false);
        margin(6).marginTop(50);
        getCell(titleTable).height(44).padTop(-46);
        titleTable.button(Icon.cancel, Styles.cleari, this::remove).size(44).tooltip("@close");
        addListener(new InputListener() {
            @Override public boolean keyDown(InputEvent event, KeyCode key) {
                event.stop();
                if (key == KeyCode.escape || key == KeyCode.back) remove();
                return true;
            }
        });
    }

    @Override protected void drawStageBackground(float x, float y, float width, float height) {}

    @Override public float getMinWidth() { return Math.min(Scl.scl(480), Core.scene.getWidth()); }
    @Override public float getMinHeight() { return Math.min(Scl.scl(320), Core.scene.getHeight()); }

    @Override public void act(float delta) {
        setSize(Math.min(width, Core.scene.getWidth()), Math.min(height, Core.scene.getHeight()));
        super.act(delta);
    }

    private static String t(String en, String zh) {
        return "zh".equals(Core.bundle.getLocale().getLanguage()) ? zh : en;
    }

    public static Dialog open(Element canvas, Block block, MschSchematic source, int index, BlockCatalog catalog) {
        var tile = source.tiles.get(index);
        boolean processor = block instanceof LogicBlock;
        var dialog = new ReadOnlyConfig(block.localizedName + "  (" + tile.x + ", " + tile.y + ")");
        var body = dialog.cont;
        if (processor) {
            try {
                processor(body, source, tile, catalog);
            } catch (IOException e) {
                body.add(t("Cannot decode processor", "无法解析处理器") + "\n" + e.getMessage()).wrap().growX();
            }
        } else if (tile.config == null || tile.config instanceof String || Integer.valueOf(0).equals(tile.config)) {
            message(body, tile.config instanceof String s ? s : "");
        } else {
            body.add(t("Cannot decode message", "无法解析信息板")).wrap().growX();
        }
        // A child of the owning preview stays above its canvas but below any subsequent modal.
        var owner = canvas.parent;
        while (!(owner instanceof Dialog)) owner = owner.parent;
        owner.addChild(dialog);
        dialog.setSize(Math.min(Scl.scl(processor ? 800 : 560), owner.getWidth()),
            Math.min(Scl.scl(processor ? 640 : 420), owner.getHeight()));
        var center = canvas.localToAscendantCoordinates(owner, new Vec2(canvas.getWidth()/2, canvas.getHeight()/2));
        dialog.setPosition(center.x, center.y, Align.center);
        dialog.keepInStage();
        Source code = dialog.find("mlogCode");
        Core.scene.setKeyboardFocus(code != null ? code : dialog);
        return dialog;
    }

    private static void message(Table body, String text) {
        Table formatted = new Table();
        String display = text.isEmpty() ? t("Empty message", "空信息板") : UI.formatIcons(text);
        formatted.pane(p -> p.top().left().labelWrap(() -> display)
            .growX().pad(10)).scrollX(false).grow();
        Source raw = new Source(text);
        raw.name = "rawText";
        raw.visible = false;
        body.table(tabs -> {
            tabs.defaults().height(44);
            tabs.button(t("Formatted", "格式化"), Styles.flatTogglet, () -> {
                formatted.visible = true;
                raw.visible = false;
                Core.scene.setKeyboardFocus(formatted);
            }).checked(b -> formatted.visible).growX();
            tabs.button(t("Raw text", "原始文本"), Styles.flatTogglet, () -> {
                formatted.visible = false;
                raw.visible = true;
                Core.scene.setKeyboardFocus(raw);
            }).checked(b -> raw.visible).growX();
            copyButton(tabs, raw, text);
        }).growX().row();
        body.stack(formatted, raw).grow();
    }

    private static void processor(Table body, MschSchematic source, MschSchematic.Tile tile,
                                  BlockCatalog catalog) throws IOException {
        var data = tile.config;
        if (data instanceof byte[] bytes) {
            var logic = MschSchematic.readLogicConfig(bytes);
            if (!logic.links.isEmpty()) {
                var targets = new LinkTable(BuildingInspector.links(source, catalog, tile, logic));
                body.add(new Split(targets, code(logic.code))).grow();
            } else body.add(code(logic.code)).grow();
        } else if (data == null || Integer.valueOf(0).equals(data)) {
            body.add(code("")).grow();
        } else throw new IOException("Invalid logic data");
    }

    private static final class LinkTable extends Table {
        private final List<Link> links;
        private final String missing = t("Missing target", "目标不存在");
        private Link selected;

        LinkTable(List<Link> links) {
            this.links = links;
            name = "logicLinks";
            table(header -> {
                header.add(t("Links", "链接") + " (" + links.size() + ")").growX().left();
                header.button(Icon.copy, Styles.cleari, this::copy).size(44).tooltip("@copy");
            }).growX().row();
            table(header -> columns(header, t("Name", "名称"), t("Offset", "偏移量"),
                t("Source tile", "源蓝图坐标"), t("Target", "目标方块"))).growX().height(26).row();
            pane(Styles.smallPane, rows -> {
                rows.top();
                for (var link : links) {
                    rows.button(row -> columns(row, link.name(), pair(link.relativeX(), link.relativeY()),
                        pair(link.targetX(), link.targetY()), target(link)), Styles.flatTogglet, () -> {
                            selected = selected == link ? null : link;
                            Core.scene.setKeyboardFocus(this);
                        }).checked(b -> selected == link).minWidth(0).growX().height(30).row();
                }
            }).scrollX(false).grow().minHeight(0);
            keyDown(KeyCode.c, () -> { if (Core.input.ctrl()) copy(); });
        }

        private void columns(Table row, String name, String offset, String position, String target) {
            row.margin(0);
            row.defaults().left().minWidth(0).padLeft(4);
            name = name.replace("[", "[[");
            target = target.replace("[", "[[");
            row.add(name).uniformX().growX().ellipsis(true).with(Dialogs::showOverflow);
            row.add(offset).width(88).ellipsis(true).with(Dialogs::showOverflow);
            row.add(position).width(134).ellipsis(true);
            row.add(target).uniformX().growX().ellipsis(true).with(Dialogs::showOverflow);
        }

        private static String pair(int x, int y) { return x + ", " + y; }
        private String target(Link link) { return link.targetIndex() < 0 ? missing : link.targetBlock(); }

        private void copy() {
            var rows = selected == null ? links : List.of(selected);
            Core.app.setClipboardText(rows.stream().map(link -> link.name() + "\t"
                + pair(link.relativeX(), link.relativeY()) + "\t" + pair(link.targetX(), link.targetY())
                + "\t" + target(link)).collect(Collectors.joining("\n")));
            Vars.ui.showInfoFade("@copied");
        }
    }

    private static Table code(String text) {
        var body = new Table();
        Source source = new Source(text);
        source.name = "mlogCode";
        body.table(header -> {
            header.add("mlog").growX().left();
            copyButton(header, source, text);
        }).growX().row();
        body.add(source).grow().minHeight(0);
        return body;
    }

    /** Keep both section headers and at least one line visible while dragging or resizing. */
    private static final class Split extends WidgetGroup {
        private final Table links, code;
        private float fraction = .3f;
        private final Element divider = new Element() {
            @Override public void draw() {
                Draw.color(hasMouse() ? Pal.accent : Pal.gray);
                Draw.alpha(parentAlpha);
                Fill.crect(x, y + height / 2 - Scl.scl(1), width, Scl.scl(2));
                Draw.reset();
            }
        };

        Split(Table links, Table code) {
            this.links = links;
            this.code = code;
            setTransform(false);
            addChild(links);
            addChild(divider);
            addChild(code);
            divider.name = "inspector-divider";
            divider.hovered(() -> Core.graphics.cursor(SystemCursor.verticalResize));
            divider.exited(() -> Core.graphics.restoreCursor());
            divider.addListener(new InputListener() {
                private float start;

                @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    start = event.stageY + links.getHeight();
                    return button == KeyCode.mouseLeft;
                }

                @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    float available = getHeight() - divider.getHeight();
                    fraction = clamp(start - event.stageY, available) / available;
                    invalidate();
                }
            });
        }

        private static float clamp(float value, float available) {
            float minimum = Math.min(Scl.scl(108), available / 2);
            return Math.clamp(value, minimum, available - minimum);
        }

        @Override public void layout() {
            float handle = Scl.scl(10), available = height - handle;
            float top = Math.round(clamp(available * fraction, available));
            links.setBounds(0, height - top, width, top);
            divider.setBounds(0, available - top, width, handle);
            code.setBounds(0, 0, width, available - top);
        }
    }

    private static void copyButton(Table row, Source source, String text) {
        row.button(Icon.copy, Styles.cleari, () -> {
            String selection = source.visible ? source.getSelection() : "";
            Core.app.setClipboardText(selection.isEmpty() ? text : selection);
            Vars.ui.showInfoFade("@copied");
        }).size(44).tooltip("@copy");
    }

    /** Keep Arc's native text selection, cursor motion and literal rendering without editing shortcuts. */
    private static final class Source extends TextArea {
        Source(String text) {
            super("");
            removeInputDialog();
            setOnlyFontChars(false);
            setText(text);
            hovered(() -> Core.scene.setScrollFocus(this));
            exited(() -> { if (hasScroll()) Core.scene.setScrollFocus(null); });
        }

        @Override protected InputListener createInputListener() {
            return new TextAreaListener() {
                @Override public boolean keyDown(InputEvent event, KeyCode key) {
                    return switch (key) {
                        case left, right, up, down, home, end, a, c -> super.keyDown(event, key);
                        default -> false;
                    };
                }

                @Override public boolean keyTyped(InputEvent event, char character) { return true; }

                @Override public boolean scrolled(InputEvent event, float x, float y, float ax, float ay) {
                    int last = Math.max(0, getLines() - Math.max(1, linesShowing));
                    firstLineShowing = Math.clamp(firstLineShowing + Math.round(ay * 3), 0, last);
                    return true;
                }
            };
        }
    }
}
