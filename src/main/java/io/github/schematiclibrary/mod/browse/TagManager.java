package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.func.Cons;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WrapTable;
import arc.struct.Seq;
import arc.util.Reflect;
import arc.util.Time;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.schematic.SchematicPayload;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

/** Compact editor for the game's ordered list. Creation still uses the stock dialogs. */
final class TagManager extends BaseDialog {
    private final Library lib;
    private final SchematicsDialog stock;
    private final Seq<String> tags;
    private final HiddenFilters hidden;
    private final TagBar bar;
    private final List<BrowseEntry> rows;
    private final WrapTable cards = new WrapTable();
    private final ScrollPane pane;
    private final Vec2 cursor = new Vec2();
    private String dragging;
    private int insertion = -1;

    TagManager(SchematicsDialog stock, Library lib, TagBar bar, HiddenFilters hidden, List<BrowseEntry> rows) {
        super("@schematic.edittags");
        this.lib = lib;
        this.stock = stock;
        this.hidden = hidden;
        this.bar = bar;
        this.rows = rows;
        tags = Reflect.get(SchematicsDialog.class, stock, "tags");
        cont.table(actions -> {
            actions.defaults().height(42).pad(3);
            actions.button("@schematic.texttag", Icon.addSmall, () -> create("showNewTag")).name("new-text-tag");
            actions.button("@schematic.icontag", Icon.addSmall, () -> create("showNewIconTag")).name("new-icon-tag");
        }).row();
        if (Vars.mobile) cont.add(lib.t("Hold to reorder · Tap count to filter", "长按拖动排序 · 点击数量筛选"))
            .color(Pal.lightishGray).fontScale(.85f).pad(6).row();
        else cont.add(lib.t("Drag to reorder · Click a count to filter · Hold right-click to hide by default",
            "拖动排序 · 点击数量筛选 · 长按右键切换默认隐藏")).color(Pal.lightishGray).fontScale(.85f).pad(6).row();
        pane = cont.pane(cards.top().left()).grow().scrollX(false).pad(8).get();
        pane.setFlickScroll(Vars.mobile);
        pane.update(this::scrollDrag);
        addCloseButton();
        rebuild();
    }

    private void create(String method) {
        Cons<String> created = name -> rebuild();
        Reflect.invoke(SchematicsDialog.class, stock, method, new Object[]{created}, Cons.class);
    }

    private void edit(String name, String replacement) {
        if (name.equals(replacement)) return;
        if (replacement != null && tags.contains(replacement)) {
            Vars.ui.showInfo("@schematic.tagexists");
            return;
        }
        var edits = BatchTags.rename(rows, lib::writable, name, replacement);
        if (edits.isEmpty()) {
            bar.finishEdit(tags, name, replacement);
            rebuild();
            return;
        }
        var pending = new BaseDialog("@loading");
        pending.setFillParent(false);
        pending.show();
        lib.write(store -> {
            var changes = new LinkedHashMap<SchematicInput, byte[]>();
            for (var entry : edits.entrySet()) {
                changes.put(entry.getKey(), SchematicPayload.withLabels(entry.getKey(), entry.getValue()));
            }
            return store.editAll(changes);
        }, () -> {
            pending.hide();
            bar.finishEdit(tags, name, replacement);
            rebuild();
        }, error -> {
            pending.hide();
            rebuild();
            lib.error(error);
        });
    }

    private void rebuild() {
        var counts = new HashMap<String, Integer>();
        for (var row : rows) {
            for (String label : row.tags) counts.merge(label, 1, Integer::sum);
        }
        cards.clearChildren();
        for (int i = 0; i < tags.size; i++) {
            String name = tags.get(i);
            var card = new TagCard(i, name);
            var handle = card.handle;
            var drag = new Drag(name);
            if (Vars.mobile) handle.addListener(new HoldDrag() {
                @Override boolean start(float x, float y) {
                    dragging = name;
                    drag(x, y);
                    return true;
                }
                @Override void drag(float x, float y) {
                    handle.localToStageCoordinates(cursor.set(x, y));
                    insertion = target();
                }
                @Override void end(float x, float y, boolean cancel) {
                    if (!cancel) drag(x, y);
                    drop(name, cancel);
                }
            });
            else handle.addListener(drag);
            var label = handle.add(name).ellipsis(true).maxWidth(230).padLeft(10).padRight(6).left().get();
            FilterButtons.mark(label, () -> hidden.contains(name));
            Dialogs.showOverflow(label);
            card.button(Icon.pencilSmall, Styles.emptyi, () -> Vars.ui.showTextInput("@schematic.renametag",
                "@name", name, result -> edit(name, result))).size(32).disabled(b -> !lib.ready()).tooltip("@schematic.renametag");
            card.button(Icon.trashSmall, Styles.emptyi, () -> Vars.ui.showConfirm("@schematic.tagdelconfirm",
                () -> edit(name, null))).size(32).padRight(3).disabled(b -> !lib.ready()).tooltip("@save.delete");
            card.row();
            int total = counts.getOrDefault(name, 0);
            String suffix = lib.t(total == 1 ? " schematic" : " schematics", " 个蓝图");
            var count = card.add(total + suffix).colspan(3).growX().pad(0, 10, 5, 10).fontScale(.85f)
                .name("tag-count-" + name).get();
            if (Vars.mobile) count.clicked(() -> { hide(); bar.showTag(name); });
            else count.addListener(drag);
            count.update(() -> count.setColor(count.hasMouse() ? Pal.accent : Pal.lightishGray));
            new HoldClick(card, KeyCode.mouseRight, () -> {}, () -> bar.toggle(name));
            cards.add(card).minWidth(150).height(72).pad(4);
        }
    }

    private final class TagCard extends Table {
        final int index;
        final Table handle;

        TagCard(int index, String tag) {
            super(Tex.button);
            this.index = index;
            name = tag;
            margin(0);
            handle = table().name("move-tag-" + tag).grow().left().get();
            update(() -> setBackground(tag.equals(dragging) || hasMouse() ? Tex.buttonDown : Tex.button));
        }

        @Override public void draw() {
            super.draw();
            if (insertion != index && !(insertion == tags.size && index == tags.size - 1)) return;
            Draw.color(Pal.accent);
            Fill.crect(insertion == index ? x : x + getWidth(), y + getHeight()/2, Scl.scl(3), getHeight());
            Draw.reset();
        }
    }

    private void scrollDrag() {
        if (dragging == null) return;
        var point = pane.stageToLocalCoordinates(cursor.cpy());
        float edge = Scl.scl(28);
        int direction = point.y < edge ? 1 : point.y > pane.getHeight() - edge ? -1 : 0;
        if (direction != 0) {
            pane.setScrollY(pane.getScrollY() + direction * Scl.scl(7) * Time.delta);
            pane.updateVisualScroll();
        }
        insertion = target();
    }

    private int target() {
        var point = pane.stageToLocalCoordinates(cursor.cpy());
        if (point.y < 0 || point.y > pane.getHeight()) return -1;
        cards.stageToLocalCoordinates(point.set(cursor));
        if (point.x < 0 || point.x > cards.getWidth()) return -1;
        for (var element : cards.getChildren()) {
            var card = (TagCard)element;
            if (point.y > card.y + card.getHeight()) return card.index;
            if (point.y >= card.y && point.x < card.x + card.handle.getWidth() / 2) return card.index;
        }
        return tags.size;
    }

    static boolean move(Seq<String> tags, String name, int slot) {
        int from = tags.indexOf(name);
        if (slot < 0 || slot == from || slot == from + 1) return false;
        tags.remove(from);
        tags.insert(slot > from ? slot - 1 : slot, name);
        return true;
    }

    private final class Drag extends InputListener {
        final String name;
        boolean count;

        Drag(String name) { this.name = name; }

        @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
            if (button != KeyCode.mouseLeft) return false;
            count = ("tag-count-" + name).equals(event.targetActor.name);
            cursor.set(event.stageX, event.stageY);
            return true;
        }

        @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
            if (dragging == null && cursor.dst(event.stageX, event.stageY) < Scl.scl(5)) return;
            dragging = name;
            cursor.set(event.stageX, event.stageY);
            insertion = target();
        }

        @Override public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
            if (dragging == null && count && !event.isTouchFocusCancel()) {
                hide();
                bar.showTag(name);
            } else if (dragging != null) {
                cursor.set(event.stageX, event.stageY);
                drop(name, event.isTouchFocusCancel());
            }
        }
    }

    private void drop(String name, boolean cancel) {
        dragging = null;
        insertion = -1;
        if (cancel || !move(tags, name, target())) return;
        Reflect.invoke(SchematicsDialog.class, stock, "tagsChanged", new Object[0]);
        rebuild();
    }
}
