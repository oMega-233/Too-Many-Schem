package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.BlockPalette;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.edit.BatchLayouts;
import io.github.schematiclibrary.mod.edit.BatchLayouts.Corner;
import io.github.schematiclibrary.mod.edit.BatchLayouts.LongSide;
import io.github.schematiclibrary.mod.edit.StorageRotation;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.util.List;
import java.util.Set;

import static io.github.schematiclibrary.mod.browse.BatchProgress.Phase.*;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Configuration owns a fixed selection. Returning from preview keeps the draft intact. */
final class BatchDialog extends BaseDialog {
    private final Library lib;
    private final BatchAction action;
    private final Runnable done;
    private final BrowseQuery blocks = new BrowseQuery();
    private final BatchProgress progress = new BatchProgress();
    private final int total;
    private int skipped;
    private List<SchematicInput> files = List.of();
    private BatchTags tags;
    private Corner corner = Corner.BOTTOM_LEFT;
    private LongSide side = LongSide.KEEP;
    private boolean busy;
    private volatile boolean closed;

    BatchDialog(Library lib, BatchAction action, List<BrowseEntry> selected, List<BrowseEntry> rows, Runnable done) {
        super(action.title(lib) + "  × " + selected.size());
        this.lib = lib;
        this.action = action;
        this.done = done;
        total = selected.size();
        setFillParent(false);
        addCloseButton();
        cont.touchable(() -> busy ? Touchable.disabled : Touchable.childrenOnly);
        hidden(() -> closed = true);
        progress.button(lib, buttons, "batch-preview", lib.t("Preview", "预览"), Icon.zoom,
            () -> files.isEmpty() || action == BatchAction.ERASE && blocks.blocks.isEmpty(), this::prepare);

        var local = selected.stream().filter(row -> row.input != null && row.input.structurallyReadable()
            && (action == BatchAction.RENAME || lib.writable(row.input)) && (action != BatchAction.TAGS || row.validLabels)).collect(immutableList());
        skipped = total - local.size();
        // Rotation settings do not depend on the permission scan. Non-storage rows are no-ops.
        var candidates = action == BatchAction.ROTATE ? local.stream()
            .filter(row -> StorageRotation.hasStorage(row.counts().keySet(), lib.catalog())).collect(immutableList()) : local;
        if (action == BatchAction.ROTATE && !candidates.isEmpty()) configure(candidates, rows);
        var paths = candidates.stream().map(row -> row.input.source().orElseThrow()).collect(immutableList());
        progress.show(CHECK, 0, paths.size());
        lib.read(store -> store.writableEditTargets(paths, lib.work(), () -> closed,
            n -> progress.show(CHECK, n, paths.size())), writable -> {
            if (closed) return;
            progress.clear();
            var targets = candidates.stream().filter(row -> writable.contains(row.input.source().orElseThrow())).collect(immutableList());
            files = targets.stream().map(row -> row.input).collect(immutableList());
            skipped += candidates.size() - files.size();
            if (action == BatchAction.ROTATE && candidates.isEmpty() && !local.isEmpty()) {
                cont.add(lib.t("No storage blocks in selection", "选中的蓝图中没有储存方块")).pad(8).row();
            }
            if (skipped > 0) {
                cont.add("[lightgray]" + lib.t("Read-only or unreadable", "只读或无法读取") + "  × " + skipped).pad(8).row();
            }
            if (action != BatchAction.ROTATE && !targets.isEmpty()) configure(targets, rows);
            pack();
        }, this::failed);
    }

    private void configure(List<BrowseEntry> targets, List<BrowseEntry> rows) {
        float width = Math.min(550, Core.scene.getWidth() / Scl.scl() - 60);
        float height = Core.scene.getHeight() / Scl.scl() - 190;
        switch (action) {
            case TAGS -> {
                tags = new BatchTags(targets, rows);
                cont.pane(p -> p.wrapTable(tags::build).growX()).scrollX(false).width(width).maxHeight(height);
            }
            case ROTATE -> {
                cont.add(lib.t("Storage corner", "储存方块位置")).pad(6).row();
                cont.table(t -> {
                    corner(t, Corner.TOP_LEFT, lib.t("Top left", "左上"));
                    corner(t, Corner.TOP_RIGHT, lib.t("Top right", "右上"));
                    t.row();
                    corner(t, Corner.BOTTOM_LEFT, lib.t("Bottom left", "左下"));
                    corner(t, Corner.BOTTOM_RIGHT, lib.t("Bottom right", "右下"));
                }).growX().row();
                cont.add(lib.t("Long side", "长边方向")).pad(8).row();
                cont.table(t -> {
                    side(t, LongSide.KEEP, lib.t("No mirror", "不镜像"));
                    side(t, LongSide.HORIZONTAL, lib.t("Horizontal", "水平"));
                    side(t, LongSide.VERTICAL, lib.t("Vertical", "竖直"));
                }).width(width).row();
            }
            case RENAME -> cont.add(lib.t("Use the schematic title in the same folder. Name conflicts get a number.",
                "用蓝图名重命名原目录中的文件，遇到重名自动加编号。")).wrap().width(width).pad(12);
            case ERASE -> {
                cont.add(lib.t("Select blocks to erase. Empty results are skipped.", "多选要擦除的方块，删空则跳过。"))
                    .wrap().width(BlockPalette.panelWidth).padBottom(6).row();
                var picker = BlockPicker.removal(lib, blocks, targets);
                if (Vars.mobile) cont.pane(p -> p.add(picker).width(BlockPalette.panelWidth).height(380))
                    .width(BlockPalette.panelWidth + 26).height(Math.min(380, height)).scrollX(false);
                else cont.add(picker).width(BlockPalette.panelWidth).height(Math.min(402, height - 55));
            }
        }
    }

    private void corner(Table row, Corner value, String text) {
        row.button(text, Styles.flatTogglet, () -> corner = value).name("corner-" + value)
            .checked(b -> corner == value).height(54).uniformX().growX();
    }

    private void side(Table row, LongSide value, String text) {
        row.button(text, Styles.flatTogglet, () -> side = value).name("side-" + value)
            .checked(b -> side == value).height(46).uniformX().growX();
    }

    private void prepare() {
        busy = true;
        progress.show(PREVIEW, 0, action == BatchAction.RENAME ? 0 : files.size());
        switch (action) {
            case RENAME -> lib.read(store -> BatchPlan.rename(store.planRenames(files), skipped), this::preview, this::failed);
            case TAGS -> prepareEdit(tags.snapshot());
            case ERASE -> {
                var layouts = BatchLayouts.capture(lib.catalog());
                var names = Set.copyOf(blocks.blocks.keySet());
                prepareEdit(file -> layouts.erase(file, names));
            }
            case ROTATE -> {
                var layouts = BatchLayouts.capture(lib.catalog());
                var target = corner;
                var axis = side;
                prepareEdit(file -> layouts.rotate(file, target, axis));
            }
        }
    }

    private void prepareEdit(BatchPlan.Edit edit) {
        lib.async(() -> BatchPlan.edit(action, files, skipped, edit, lib.work(), () -> closed,
            n -> progress.show(PREVIEW, n, files.size())), this::preview, this::failed);
    }

    private void failed(Throwable error) {
        busy = false;
        progress.clear();
        if (!closed) lib.error(error);
    }

    private void preview(BatchPlan plan) {
        busy = false;
        progress.clear();
        if (closed) return;
        if (plan.before().isEmpty()) {
            Vars.ui.showInfoFade(lib.t("No schematics to change", "没有需要更改的蓝图")
                + (plan.skipped() == 0 ? "" : lib.t(" · Skipped ", " · 已跳过 ") + plan.skipped()));
            return;
        }
        new BatchPreview(lib, plan, total, () -> {
            hide();
            done.run();
        }).show();
    }
}
