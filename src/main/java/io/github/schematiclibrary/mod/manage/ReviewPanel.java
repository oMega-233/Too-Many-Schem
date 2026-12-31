package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.Graphics.Cursor.SystemCursor;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.GlyphLayout;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.manage.ReviewSession.Report;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

import static io.github.schematiclibrary.mod.manage.Management.literal;

/** Only the current pair owns native preview buffers. Bound list actors even for large result sets. */
final class ReviewPanel extends Table {
    private static final int ROW_HEIGHT = 36;
    private static final float TEXT_SCALE = .92f;

    /** Scale labels once when a review subtree is built. Never change the shared game font. */
    static void compact(Group group) {
        group.forEach(element -> {
            if (element instanceof Label label) label.setFontScale(TEXT_SCALE);
        });
    }

    private int firstBound = -1, endBound = -1;
    private final MergeReview merge;
    private final Table differences = new Table();
    private final Library lib;
    private final BiConsumer<Table, Boolean> archiveAction;
    private final Consumer<Table> mergeActions;
    private final Table list = new Table();
    private final ScrollPane scroll = new ScrollPane(list.top());
    private final List<ReviewCanvas> canvases = new ArrayList<>();
    final ResultList results = new ResultList();
    private boolean participating, shownParticipating;
    private Side shownLeft, shownRight;
    private Report report;
    private ViewKey previousView;
    private record ViewKey(String left, String right, ReviewSession.RowKey row, boolean participating) {}
    private final ReviewCanvas.Camera camera = new ReviewCanvas.Camera();
    private final Split pair = new Split(false);
    final Table progress = new Table();
    private Table drawer;

    ReviewPanel(Library lib, BiConsumer<Table, Boolean> archiveAction, Consumer<Table> mergeActions,
                MergeReview merge, Table rules, Table tasks, Table header) {
        this.lib = lib;
        this.archiveAction = archiveAction;
        this.mergeActions = mergeActions;
        this.merge = merge;
        boolean compact = Vars.mobile && (Math.max(Core.graphics.getWidth(), Core.graphics.getHeight()) < Scl.scl(1200)
            || Math.min(Core.graphics.getWidth(), Core.graphics.getHeight()) < Scl.scl(650));
        Table sidebar = new Table(Styles.black6, bar -> {
            bar.margin(6);
            if (!compact) bar.add(rules).growX().row();
            bar.field("", text -> {
                results.search(text);
                redraw();
            }).name("result-search").growX().height(36).get().setMessageText(lib.t("Search results", "在结果中搜索"));
            bar.row();
            bar.table(this::tabs).growX().padTop(3).padBottom(4).row();
            list.update(this::bind);
            bar.add(scroll).scrollX(false).grow().row();
            if (!compact) bar.add(tasks).growX().padTop(4);
        }) {
            @Override protected void sizeChanged() {
                super.sizeChanged();
                // Preserve room for at least one result on a short window.
                if (!compact) getCell(rules).height(Math.clamp(getHeight() / Scl.scl() / 4 + 126f, 238f, 308f));
            }
        };
        Table settings = new Table(Styles.black9);
        if (compact) {
            settings.margin(8);
            settings.pane(body -> {
                body.add(rules).height(246).growX().row();
                body.add(tasks).growX();
            }).grow().scrollX(false);
            sidebar.background(Styles.black9);
            header.background(Styles.black9);
        }
        Table review = new Table(right -> {
            if (!compact) right.add(header).growX().padBottom(6).row();
            right.table(tools -> {
                if (compact) {
                    drawerButton(tools, lib.t("Rules", "规则"), settings, "review-rules");
                    drawerButton(tools, lib.t("Results", "结果"), sidebar, "review-results");
                    drawerButton(tools, lib.t("Library", "蓝图库"), header, "review-library");
                }
                tools.check(compact ? lib.t("Only", "仅参与") : lib.t("Included only", "仅参与方块"), false, checked -> {
                    participating = checked;
                    preview();
                }).padRight(compact ? 4 : 14).height(40f).visible(this::paired);
                camera.controls(tools, lib);
                tools.button(lib.t("Diff", "红框"), Styles.flatTogglet,
                    () -> camera.showDifferences = !camera.showDifferences)
                    .name("review-diff").checked(b -> camera.showDifferences).visible(this::paired)
                    .width(68f).height(40f).padLeft(4).tooltip(lib.t(
                        "Highlight block and configuration differences, including ignored ones",
                        "用红框标出方块与配置差异，包括规则忽略的部分")).get().margin(3);
                tools.add().minWidth(6).growX();
                tools.button(lib.t("Skip", "跳过"), () -> {
                    results.skip();
                    redraw();
                }).name("review-skip").height(40f).width(64f).padRight(5).visible(this::paired).get().margin(3);
                tools.button(lib.t("Next", "下一组"), Icon.right, 20f, () -> {
                    results.next();
                    redraw();
                }).height(40f).width(compact ? 78 : 94).visible(this::paired).get().margin(3);
            }).growX().padLeft(6).padRight(4).padBottom(4).visible(() -> compact || results.current() != null).row();
            Table display = new Table();
            display.stack(pair, progress).grow().pad(3).row();
            display.add(differences).growX().row();
            if (compact) {
                var drawers = new Table().top().left();
                for (Table page : List.of(settings, sidebar, header)) {
                    page.visible(() -> drawer == page);
                    page.touchable = Touchable.enabled;
                }
                drawers.stack(settings, sidebar, header).width(374).growY();
                right.stack(display, drawers).grow().minHeight(0);
            } else right.add(display).grow();
        });
        if (compact) {
            add(review).grow().minWidth(0);
            return;
        }
        var body = new Split(true);
        body.show(sidebar, review);
        add(body).grow().padRight(4);
    }

    private void drawerButton(Table bar, String label, Table page, String name) {
        bar.button(label, Styles.flatTogglet, () -> drawer = drawer == page ? null : page)
            .name(name).checked(b -> drawer == page).height(42).width(80).padRight(4).get().margin(5);
    }

    boolean closeDrawer() {
        boolean open = drawer != null;
        drawer = null;
        return open;
    }

    // Let larger windows give names and controls more room. Preserve manual divider adjustments.
    private static float sidebarWidth(float available) {
        return Math.clamp(available / 3, 286f, 380f);
    }

    // The previews divide extra space equally and preserve the user's offset.
    static float splitPosition(boolean sidebar, float available, float offset) {
        if (sidebar) return Math.clamp(sidebarWidth(available) + offset, 286f, Math.max(286f, available - 532f));
        float minimum = Math.min(208f, available / 2);
        return Math.clamp(available / 2 + offset, minimum, available - minimum);
    }

    private final class Split extends WidgetGroup {
        private final boolean sidebar;
        private float offset;
        private final Element handle = new Element() {
            @Override public void draw() {
                Draw.color(hasMouse() ? Pal.accent : Pal.gray);
                Draw.alpha(parentAlpha);
                Fill.crect(x + width / 2 - Scl.scl(1), y, Scl.scl(2), height);
                Draw.reset();
            }
        };

        Split(boolean sidebar) {
            this.sidebar = sidebar;
            setTransform(false);
            handle.name = sidebar ? "review-sidebar-divider" : "review-pair-divider";
            handle.hovered(() -> Core.graphics.cursor(SystemCursor.horizontalResize));
            handle.exited(() -> Core.graphics.restoreCursor());
            handle.addListener(new InputListener() {
                private float start;

                @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    if (button != KeyCode.mouseLeft) return false;
                    start = event.stageX - handle.x;
                    return true;
                }

                @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    float available = getWidth() / Scl.scl() - 6;
                    float origin = sidebar ? sidebarWidth(available) : available / 2;
                    offset = splitPosition(sidebar, available, (event.stageX - start) / Scl.scl() - origin) - origin;
                    invalidate();
                }
            });
        }

        void show(Table left, Table right) {
            clearChildren();
            addChild(left);
            if (right != null) {
                addChild(handle);
                addChild(right);
            }
        }

        @Override public void layout() {
            if (children.isEmpty()) return;
            if (children.size == 1) {
                children.first().setBounds(0, 0, width, height);
                return;
            }
            float available = width - Scl.scl(6);
            float left = Math.round(Scl.scl(splitPosition(sidebar, available / Scl.scl(), offset)));
            children.first().setBounds(0, 0, left, height);
            handle.setBounds(left, 0, Scl.scl(6), height);
            children.peek().setBounds(left + handle.getWidth(), 0, available - left, height);
            if (!sidebar) {
                children.first().validate();
                children.peek().validate();
                camera.fitWidth = Math.min(left, available - left);
                camera.fitHeight = Float.POSITIVE_INFINITY;
                for (var canvas : canvases) if (canvas.available()) {
                    camera.fitHeight = Math.min(canvas.getHeight(), camera.fitHeight);
                }
            }
        }
    }

    /** The desktop folder strip keeps the final directory readable even for long common prefixes. */
    static Cell<Label> rootLabel(Table parent, Supplier<Path> root, String empty) {
        if (Vars.mobile) {
            return parent.label(() -> root.get() == null ? empty : literal(root.get().getFileName()))
                .name("review-root").minWidth(0).growX().ellipsis(true);
        }
        Label label = new Label("") {
            private Path last;
            private float lastWidth = -1;

            @Override public void act(float delta) {
                super.act(delta);
                var current = root.get();
                if (current == last && lastWidth == getWidth()) return;
                last = current;
                lastWidth = getWidth();
                if (current == null) setText(empty);
                else {
                    var measure = GlyphLayout.obtain();
                    setText(literal(fitPath(current.toString(), lastWidth, candidate -> {
                        measure.setText(getStyle().font, literal(candidate));
                        return measure.width * getFontScaleX();
                    })));
                    measure.free();
                }
            }
        };
        return parent.add(label).name("review-root").labelAlign(Align.left).minWidth(0f).growX().ellipsis(true)
            .with(l -> Dialogs.showOverflow(l, () -> root.get() == null ? empty : literal(root.get())));
    }

    static String fitPath(String path, float width, ToDoubleFunction<String> measure) {
        if (measure.applyAsDouble(path) <= width) return path;
        int leaf = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        int split = Math.max(0, leaf);
        String suffix = path.substring(split);
        if (measure.applyAsDouble("…" + suffix) > width) {
            do {
                split = path.offsetByCodePoints(split, 1);
                suffix = path.substring(split);
            } while (!suffix.isEmpty() && measure.applyAsDouble("…" + suffix) > width);
            return "…" + suffix;
        }
        int end = 0;
        while (end < split) {
            int next = path.offsetByCodePoints(end, 1);
            if (measure.applyAsDouble(path.substring(0, next) + "…" + suffix) > width) break;
            end = next;
        }
        return path.substring(0, end) + "…" + suffix;
    }

    boolean navigate(KeyCode key) {
        int page = Math.max(1, (int)(scroll.getHeight() / Scl.scl(ROW_HEIGHT)));
        if (!results.navigate(key, page)) return false;
        redraw();
        return true;
    }

    private boolean paired() { return results.current() != null && !results.current().right().isEmpty(); }

    private void tabs(Table tabs) {
        for (boolean near : new boolean[]{false, true}) {
            String label = near ? lib.t("Near", "近似候选") : lib.t("Exact", "完全重复组");
            tabs.button("", Styles.flatTogglet, () -> {
                results.tab(near);
                redraw();
            }).growX().height(36).checked(b -> results.near() == near).name(near ? "near-tab" : "exact-tab")
                .get().getLabel().setText(() -> label + " " + results.count(near));
        }
    }

    void loading() {
        report = null;
        results.loading();
        list.clear();
        firstBound = endBound = -1;
        dispose();
        pair.clear();
        differences.clear();
    }

    void replace(List<Row> rows, Report report) {
        this.report = report;
        results.replace(rows);
        redraw();
    }

    private void redraw() {
        firstBound = endBound = -1;
        bind();
        if (results.current() != null) {
            scroll.validate();
            scroll.setScrollY(reveal(results.selected(), Scl.scl(ROW_HEIGHT),
                scroll.getHeight(), scroll.getScrollY()));
            scroll.updateVisualScroll();
            bind();
        }
        preview();
    }

    /** Native scrolling over the complete tab. Spacers preserve height without thousands of buttons. */
    private void bind() {
        int count = results.visible().size();
        float y = scroll.getVisualScrollY(), step = Scl.scl(ROW_HEIGHT);
        int start = Math.clamp((int)(y / step) - 1, 0, count);
        int end = Math.clamp((int)((y + scroll.getHeight()) / step) + 2, start, count);
        if (firstBound == start && endBound == end) return;
        firstBound = start;
        endBound = end;
        list.clear();
        if (start > 0) list.add().height(start * ROW_HEIGHT).row();
        for (int i = start; i < end; i++) {
            Row row = results.visible().get(i);
            int index = i;
            var button = list.button(b -> b.left().margin(6), Styles.flatTogglet, () -> {
                closeDrawer();
                results.select(index);
                preview();
            }).height(ROW_HEIGHT).minWidth(0f).growX().checked(b -> results.selected() == index).get();
            Side hit = results.match(row);
            Side left = row.left().contains(hit) ? hit : row.left().get(0);
            if (row.group() || row.right().isEmpty() || left.file().source().isEmpty()) {
                Side listed = left.file().source().isEmpty() && !row.right().isEmpty() ? row.right().get(0) : left;
                button.add(Dialogs.fittedLabel(lib.schematicTitle(listed.file()))).minWidth(0f).ellipsis(true).labelAlign(Align.left);
                if (row.group()) button.add("×" + row.left().size()).name("review-group-size").color(Pal.accent).padLeft(7);
            } else {
                Side right = left == hit ? row.right().get(0) : hit;
                button.table(names -> {
                    names.add(lib.schematicTitle(left.file())).minWidth(0f).growX().uniformX().ellipsis(true).labelAlign(Align.left);
                    names.image(Icon.rightSmall).size(16).padLeft(3).padRight(3);
                    names.add(lib.schematicTitle(right.file())).minWidth(0f).growX().uniformX().ellipsis(true).labelAlign(Align.left);
                }).minWidth(0f).growX();
            }
            int ignored = report.ignored(row);
            if (ignored > 0) {
                button.image(Icon.eyeOffSmall).size(16).color(Pal.lightishGray).padLeft(8);
                button.add(Integer.toString(ignored)).name("review-ignored").color(Pal.lightishGray).padLeft(3);
            }
            if (row.extra() > 0) button.add("+" + row.extra()).name("review-extra").color(Pal.accent).padLeft(6);
            list.row();
        }
        if (end < count) list.add().height((count - end) * ROW_HEIGHT).row();
        compact(list);
    }

    /** Scroll just enough to reveal the selection. */
    static float reveal(int row, float rowHeight, float viewport, float current) {
        float top = row * rowHeight;
        return Math.min(top, Math.max(current, top + rowHeight - viewport));
    }

    void dispose() {
        shownLeft = shownRight = null;
        canvases.forEach(ReviewCanvas::dispose);
        canvases.clear();
    }

    private void preview() {
        if (results.current() != null && results.side(true) == shownLeft
            && (results.current().right().isEmpty() ? null : results.side(false)) == shownRight
            && participating == shownParticipating) return;
        dispose();
        pair.clear();
        differences.clear();
        if (results.current() == null) {
            String empty = lib.t("No results to review", "没有待查看的结果");
            if (merge != null && merge.dirty() && merge.pending().isEmpty()) {
                empty = merge.canCommit() ? lib.t("Choices recorded. Merge has not run.", "已记录选择，尚未执行合并")
                    : lib.t("No changes to apply.", "没有需要写入的变更");
            }
            var placeholder = new Table();
            placeholder.add(empty).fontScale(TEXT_SCALE);
            pair.show(placeholder, null);
            return;
        }
        shownLeft = results.side(true);
        shownRight = results.current().right().isEmpty() ? null : results.side(false);
        shownParticipating = participating;
        var key = new ViewKey(shownLeft.identity(), shownRight == null ? null : shownRight.identity(),
            results.current().key(), participating);
        float zoom = camera.zoom, x = camera.panX, y = camera.panY;
        camera.clear();
        if (key.equals(previousView)) {
            camera.zoom = zoom;
            camera.panX = x;
            camera.panY = y;
        }
        previousView = key;
        var aligned = ReviewCanvas.align(shownLeft, shownRight, lib.catalog());
        var markers = aligned.differences(lib.catalog());
        pair.show(showSide(true, aligned.left(), markers.left()), aligned.right() == null ? null :
            showSide(false, aligned.right(), markers.right()));
        if (merge != null) differences.table(mergeActions::accept).growX().row();
        if (!smallHeight()) DifferenceSummary.show(differences, lib, aligned.left(), aligned.right(), merge, report);
        compact(pair);
        compact(differences);
    }

    private boolean smallHeight() {
        return Vars.mobile && Math.min(Core.graphics.getWidth(), Core.graphics.getHeight()) < Scl.scl(510);
    }

    private Table showSide(boolean first, Side side, Set<Integer> markers) {
        var members = first ? results.current().left() : results.current().right();
        var canvas = new ReviewCanvas(lib, side, markers, camera, participating);
        canvases.add(canvas);
        var schematic = side.file().schematic().orElseThrow();
        String description = schematic.tags.getOrDefault("description", "");
        String labels = canvas.labels();
        return new Table(Styles.black6, pane -> {
            pane.table(title -> {
                String name = lib.schematicTitle(side.file());
                String source = side.file().source().isEmpty() ? lib.t("Clipboard", "剪贴板")
                    : report.relativePath(side.file());
                title.table(names -> {
                    names.add(name).name(first ? "review-title-left" : "review-title-right").ellipsis(true)
                        .growX().minWidth(0f).labelAlign(Align.left).with(Dialogs::showOverflow).row();
                    if (!smallHeight()) names.add(source).name(first ? "review-file-left" : "review-file-right")
                        .color(Pal.lightishGray).ellipsis(true).growX().minWidth(0f).labelAlign(Align.left)
                        .with(Dialogs::showOverflow);
                }).growX().minWidth(0f);
                if (smallHeight()) title.button(Icon.info, Styles.emptyi, () -> {
                    var info = new BaseDialog(name);
                    info.setFillParent(false);
                    info.cont.add(source).width(440).wrap().row();
                    info.cont.add(canvas.dimensions(schematic) + " " + labels).width(440).wrap().row();
                    if (!description.isBlank()) info.cont.pane(t -> t.add(description).wrap().growX())
                        .width(440).maxHeight(70).scrollX(false).row();
                    if (results.current() != null && paired()) {
                        DifferenceSummary.show(info.cont, lib, results.side(true), results.side(false), merge, report);
                    }
                    info.addCloseButton();
                    info.show();
                }).size(40);
                title.button(Icon.copy, Styles.emptyi, () -> {
                    Core.app.setClipboardText(Base64.getEncoder().encodeToString(side.file().rawBytes()));
                    Vars.ui.showInfoFade("@copied");
                }).size(40f).name("review-copy").tooltip(lib.t("Copy original code", "复制原始蓝图码"));
                if (members.size() > 1) {
                    title.button("× " + members.size(), Icon.downOpen, 18f,
                        () -> choose(first, members)).height(40f).minWidth(76f).name("review-members");
                }
            }).growX().padLeft(6f).padRight(4f).row();
            if (!smallHeight()) pane.table(info -> {
                info.add(canvas.dimensions(schematic)).name("review-dimensions")
                    .color(arc.graphics.Color.lightGray).padRight(8);
                if (!labels.isBlank()) info.add(Dialogs.fittedLabel(labels)).name("review-tags").ellipsis(true).minWidth(0f)
                    .padRight(8f).with(Dialogs::showOverflow);
                // Description and preview status share what remains after the dimensions and tags.
                var extra = new Table() {
                    @Override public float getPrefWidth() { return 0; }
                };
                if (!description.isBlank()) extra.add(description.replace('\n', ' ')).color(arc.graphics.Color.lightGray)
                    .ellipsis(true).minWidth(0f).growX().labelAlign(Align.left)
                    .with(label -> Dialogs.showOverflow(label, () -> description));
                extra.label(canvas::status).ellipsis(true).minWidth(0f).right().expandX().fillX().labelAlign(Align.right)
                    .with(Dialogs::showOverflow);
                info.add(extra).growX().minWidth(0f);
            }).growX().height(24).padLeft(6).padRight(6).row();
            if (canvas.available()) pane.add(canvas).grow().row();
            else pane.add(lib.t("Preview unavailable", "无法预览")).grow().row();
            if (merge == null) pane.table(actions -> archiveAction.accept(actions, first)).growX().pad(2f);
        });
    }

    private void choose(boolean first, List<Side> members) {
        Row original = results.current();
        var dialog = new BaseDialog(lib.t("Select group member", "选择组内蓝图"));
        dialog.setFillParent(false);
        float width = Math.min(580f, Core.scene.getWidth() / Scl.scl() - 60f);
        float height = Math.min(Math.min(members.size(), 6) * 56f, Core.scene.getHeight() / Scl.scl() - 180f);
        dialog.cont.pane(t -> {
            t.top();
            for (int i = 0; i < members.size(); i++) {
                var side = members.get(i);
                int chosen = i;
                var path = report.relativePath(side.file());
                var choice = t.button(lib.schematicTitle(side.file()), Styles.flatTogglet, () -> {
                    dialog.hide();
                    // An archive/undo can finish while this popup is visible.
                    if (results.current() != original) {
                        Vars.ui.showInfoFade(lib.t("Results changed. Select a member again.", "结果已更新，请重新选择成员。"));
                        return;
                    }
                    results.member(first, chosen);
                    preview();
                }).checked(side == results.side(first)).growX().minWidth(0f).height(56f);
                choice.get().margin(6f);
                choice.get().row();
                choice.get().add(path).color(arc.graphics.Color.lightGray).minWidth(0f).growX()
                    .ellipsis(true).labelAlign(Align.left).with(Dialogs::showOverflow);
                choice.get().getLabelCell().minWidth(0f).growX().ellipsis(true).with(Dialogs::showOverflow);
                choice.get().getLabel().setAlignment(Align.left);
                choice.row();
            }
        }).size(width, height).scrollX(false);
        dialog.buttons.button("@back", Icon.left, dialog::hide).size(160f, 46f);
        dialog.closeOnBack();
        dialog.show();
    }
}
