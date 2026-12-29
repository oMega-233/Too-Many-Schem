package io.github.schematiclibrary.mod.browse;

import arc.func.Boolp;
import arc.scene.style.Drawable;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.mod.Library;
import mindustry.graphics.Pal;
import mindustry.ui.Bar;

/** The worker publishes counts only. The game thread owns the button and its progress bar. */
final class BatchProgress {
    enum Phase {
        CHECK("Checking files", "检查文件"), PREVIEW("Preparing preview", "生成预览"),
        VERIFY("Verifying files", "校验文件"), WRITE("Writing files", "写入文件"), REFRESH("Refreshing library", "刷新蓝图库");

        final String en, zh;
        Phase(String en, String zh) { this.en = en; this.zh = zh; }
    }

    private record Status(Phase phase, int done, int total) {}
    private volatile Status status;

    void show(Phase phase, int done, int total) { status = new Status(phase, done, total); }
    void clear() { status = null; }

    void button(Library lib, Table row, String name, String title, Drawable icon, Boolp disabled, Runnable run) {
        var action = new Table();
        action.button(title, icon, run).name(name).grow().disabled(b -> disabled.get() || status != null);
        action.visible(() -> status == null);
        var progress = new Table();
        progress.visible(() -> status != null);
        progress.label(() -> {
            var p = status;
            return p == null ? "" : lib.t(p.phase.en, p.phase.zh);
        }).fontScale(.85f).padBottom(3).row();
        progress.add(new Bar(this::count, () -> Pal.accent, this::fraction))
            .name(name + "-progress").height(28).growX().padLeft(6).padRight(6);
        row.stack(action, progress);
    }

    private String count() {
        var p = status;
        return p == null || p.total == 0 ? "" : p.done + " / " + p.total;
    }

    private float fraction() {
        var p = status;
        return p == null || p.total == 0 ? 0 : (float)p.done / p.total;
    }
}
