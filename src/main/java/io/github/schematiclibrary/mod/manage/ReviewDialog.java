package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.files.ArchiveMode;
import io.github.schematiclibrary.files.ImportHistory.PartialWrite;
import io.github.schematiclibrary.files.MergeTargetException;
import io.github.schematiclibrary.files.LibraryFilesStore.Change;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.merge.MergePlan.Decision;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.manage.ReviewSession.Job;
import io.github.schematiclibrary.mod.manage.ReviewSession.Report;
import io.github.schematiclibrary.mod.manage.ReviewSession.Source;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Bar;
import mindustry.ui.FileChooser;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.manage.Management.literal;
import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** One dialog owns its roots, cancellation token, comparison report and any uncommitted choices. */
final class ReviewDialog extends BaseDialog {
    enum Mode {
        DUPLICATES, MERGE, CLIPBOARD, MERGE_CLIPBOARD;

        Mode pasteMode() { return this == MERGE ? MERGE_CLIPBOARD : CLIPBOARD; }
        boolean persistentUndo() { return this == DUPLICATES; }
        boolean canWrite(Report report) { return this != MERGE_CLIPBOARD && report != null && report.complete(); }
    }

    // Child clipboard comparisons share the parent review's orientation lease.
    private static int mobileReviews;
    private final Library lib;
    private final ReviewSession session;
    private final ReviewPanel panel;
    private final MergeReview merge;
    private final SchematicInput clipboard;
    private final Mode mode;
    private final Table rules = new Table(), limit = new Table();
    private boolean targetChanged;
    private Source target, incoming;
    private IncomingZip archive;
    private Profile profile = Profile.load();
    private Report report;
    private Job job;
    private String message = "";
    private boolean writing, hasExact;

    static void open(Library lib, Mode mode) {
        var dialog = new ReviewDialog(lib, Management.target(lib), null, mode, ignored -> {});
        dialog.show();
        if (mode == Mode.MERGE) dialog.changeFolder(false);
    }

    static void paste(Library lib, Source target, Mode mode, Consumer<Boolean> closed) {
        Dialogs.readClipboard(lib, input -> clipboard(lib, target, input, mode, closed));
    }

    static void clipboard(Library lib, Source target, SchematicInput input, Mode mode,
                          Consumer<Boolean> closed) {
        new ReviewDialog(lib, target, input, mode, closed).show();
    }

    private ReviewDialog(Library lib, Source target, SchematicInput clipboard, Mode mode,
                         Consumer<Boolean> closed) {
        super(mode == Mode.MERGE ? lib.t("Merge libraries", "合并蓝图库") :
            clipboard == null ? lib.t("Find duplicates", "蓝图查重") : lib.t("Compare clipboard", "剪贴板比较"));
        this.lib = lib;
        this.target = target;
        this.clipboard = clipboard;
        this.mode = mode;
        boolean merging = mode == Mode.MERGE;
        session = lib.reviews();
        merge = merging ? new MergeReview(lib, this::showResults) : null;
        Table tasks = new Table(), right = new Table();
        profile.controls(rules, limit, lib, this::changeProfile);
        for (var group : List.of(rules, limit)) {
            group.touchable(() -> rulesLocked() ? Touchable.disabled : Touchable.childrenOnly);
            group.update(() -> group.color.a = rulesLocked() ? .55f : 1f);
        }
        tasks.add(limit).growX().padBottom(4).row();
        tasks.table(row -> {
            row.button(lib.t("Compare", "开始查重"), this::compare).height(40).padRight(4).growX().name("run-comparison")
                .disabled(b -> rulesLocked() || job != null || merging && incoming == null);
            if (clipboard == null) {
                row.button(lib.t("Clipboard", "剪贴板"), Icon.paste, 18f, this::paste)
                    .height(40).growX().name("compare-clipboard").disabled(b -> writing || job != null);
            }
        }).growX();
        right.marginLeft(6).marginRight(4);
        right.table(this::header).growX().row();
        if (clipboard == null) right.table(this::archiveControls).growX().padTop(7).row();
        panel = new ReviewPanel(lib, this::archiveAction, this::mergeActions, merge, rules, tasks, right);
        panel.touchable(() -> writing ? Touchable.disabled : Touchable.childrenOnly);
        panel.progress.visible(() -> job != null);
        panel.progress.label(this::stage).color(Pal.accent).padBottom(10).colspan(2).row();
        var bar = new Bar(this::count, () -> Pal.accent, () -> job == null ? 0f : job.progress.fraction());
        panel.progress.add(bar).name("compare-progress").height(32).minWidth(0).maxWidth(480).growX().padLeft(30);
        panel.progress.button(Icon.cancel, Styles.cleari, this::cancel).size(42).padLeft(6).padRight(30).name("cancel-comparison");
        if (Vars.mobile) {
            var rotate = new Table(Styles.black);
            rotate.add(lib.t("Rotate to landscape", "请横屏使用")).color(Pal.accent);
            rotate.visible(Core.graphics::isPortrait);
            rotate.touchable = Touchable.enabled;
            panel.visible(() -> !Core.graphics.isPortrait());
            cont.stack(panel, rotate).grow().row();
            shown(() -> {
                if (++mobileReviews == 1 && !Core.settings.getBool("landscape")) Vars.platform.beginForceLandscape();
            });
            hidden(() -> {
                if (--mobileReviews == 0 && !Core.settings.getBool("landscape")) Vars.platform.endForceLandscape();
            });
        } else cont.add(panel).grow().row();
        cont.table(status -> {
            status.label(() -> writing ? lib.t("Writing files…", "正在写入文件…") : job == null ? message : "")
                .minWidth(0).growX().wrap().with(l -> { if (Vars.mobile) l.setEllipsis(true); });
            status.button(Icon.warning, Styles.cleari, this::issues).size(34).tooltip(lib.t("Read issues", "读取问题"))
                .visible(() -> report != null && !report.issues().isEmpty());
        }).growX().padLeft(8).padRight(8).row();
        keyDown(key -> {
            if ((key == KeyCode.escape || key == KeyCode.back) && Dialogs.top() == this) leave();
        });
        buttons.defaults().size(156, 46);
        buttons.button("@back", Icon.left, this::leave).name("review-back").disabled(b -> writing);
        if (mode == Mode.DUPLICATES) {
            HistoryDialog.undoButton(lib, buttons, this::undo).disabled(b -> writing || job != null || lib.nextUndo() == null);
        } else if (merging) {
            merge.undoButton(buttons, this::undo).width(184).disabled(b -> !canWrite() || !merge.dirty());
            buttons.button(lib.t("Preview merge", "预览合并"), Icon.zoom,
                () -> merge.preview(report, this::commit))
                .name("preview-merge").width(206).disabled(b -> !canWrite());
        } else if (mode == Mode.CLIPBOARD) {
            buttons.button(lib.t("Save copy", "保存副本"), Icon.save, this::save).disabled(b -> !canWrite());
        }
        ReviewPanel.compact(cont);
        ReviewPanel.compact(buttons);
        Dialogs.shortcuts(this, clipboard == null ? this::undo : null, clipboard == null ? this::paste : null,
            key -> !writing && job == null && panel.navigate(key));
        shown(this::compare);
        hidden(() -> {
            cancel();
            job = null;
            panel.dispose();
            releaseArchive();
            closed.accept(targetChanged);
        });
    }

    private void leave() {
        if (writing || panel.closeDrawer()) return;
        if (merge != null && merge.dirty()) {
            Vars.ui.showConfirm(lib.t("Discard merge choices?", "放弃合并选择？"),
                lib.t("Leave without merging? Your choices will be lost.", "退出后将丢弃已做出的选择，不会执行合并。"),
                this::hide);
        } else hide();
    }

    private void header(Table header) {
        header.table(roots -> {
            roots.table(t -> folder(t, true)).growX().row();
            if (merge != null) roots.table(t -> folder(t, false)).growX().padTop(4);
        }).growX().padRight(6);
        if (mode == Mode.DUPLICATES) {
            header.button(Icon.book, () -> new TargetBrowser(lib, report.target(), this::returned).show())
                .name("browse-target").size(44f).padRight(4).disabled(b -> locked() || report == null || job != null)
                .tooltip(lib.t("Browse target library", "浏览目标库"));
        }
        if (clipboard == null) {
            header.button(Icon.refresh, this::reload).size(44f).disabled(b -> locked())
                .tooltip(lib.t("Refresh files", "刷新文件"));
        }
    }

    private void archiveControls(Table row) {
        // The mobile bulk action on the next row must not widen the Archive label column.
        Table selector = Vars.mobile ? row.table().growX().get() : row;
        selector.add(lib.t("Archive", "归档")).color(Pal.accent).padRight(8);
        selector.table(options -> {
            for (var method : ArchiveMode.values()) {
                boolean suffix = method == ArchiveMode.APPEND_ARCHIVED_EXTENSION;
                options.button(suffix ? lib.t(".archived", "追加 .archived") : lib.t("_archive/", "移至 _archive"),
                    Styles.flatTogglet, () -> lib.archiveMode(method))
                    .name(suffix ? "archive-suffix" : "archive-folder").checked(b -> lib.archiveMode() == method)
                    .height(38).growX().padRight(3).disabled(b -> writing)
                    .tooltip(suffix ? lib.t("Append .archived to the file name", "在原文件名后追加 .archived 后缀")
                        : lib.t("Move into the sibling _archive folder", "移至蓝图库旁的 _archive 文件夹"))
                    .get().margin(1);
            }
        }).growX().maxWidth(330).left().padRight(6);
        if (Vars.mobile) row.row();
        if (merge != null) {
            row.button(lib.t("Keep exact originals", "完全重复组全留库内"), merge::keepExactOriginals)
                .height(40).width(216).name("keep-all-original").disabled(b -> !canWrite() || !hasExact)
                .tooltip(lib.t("Includes hidden matches. Undo as one choice.",
                    "包含筛选隐藏的未决项，可一次撤销。")).get().margin(4);
        } else {
            row.button(lib.t("Keep right for exact", "完全重复组全留右图"), this::bulk)
                .height(40).width(216).name("keep-all-right").disabled(b -> !canWrite() || !hasExact)
                .tooltip(lib.t("Includes groups hidden by filters.",
                    "包含筛选隐藏的重复组。")).get().margin(4);
        }
    }

    private boolean rulesLocked() {
        return mode == Mode.MERGE_CLIPBOARD || writing || unpacking();
    }

    private void changeProfile(Profile next) {
        if (next.equals(profile)) return;
        profile = next;
        profile.save();
        panel.results.reset();
        compare();
    }

    private void folder(Table row, boolean original) {
        String name = original ? lib.t("Target", "目标库") : lib.t("Incoming", "传入库");
        if (Vars.mobile) {
            if (original) row.add(lib.t("Game library", "游戏蓝图库"));
            else {
                row.button("ZIP", Icon.folder, 20f, this::chooseZip).height(38).width(136)
                    .name("choose-zip").disabled(b -> locked() || job != null);
                row.label(() -> archive == null ? lib.t("Choose ZIP", "选择 ZIP") : literal(archive.root.getFileName()))
                    .minWidth(0).growX().ellipsis(true).padLeft(10f);
            }
            return;
        }
        if (mode != Mode.MERGE_CLIPBOARD) {
            row.button(name, Icon.folder, 20f, () -> changeFolder(original)).height(38)
                .width(136).disabled(b -> locked());
        } else row.add(name);
        ReviewPanel.rootLabel(row, () -> original ? target.root() : incoming == null ? null : incoming.root(),
            lib.t("Choose a folder", "请选择文件夹")).padLeft(10f);
    }

    private void changeFolder(boolean original) {
        if (Vars.mobile) {
            if (!original) chooseZip();
            return;
        }
        Path initial = original ? target.root() : incoming == null ? target.root().getParent() : incoming.root();
        new FolderDialog(lib, original ? lib.t("Target library", "目标蓝图库") : lib.t("Incoming library", "传入蓝图库"),
            initial == null ? target.root() : initial, directory -> {
                if (original) {
                    target = Management.select(directory);
                    targetChanged = true;
                } else incoming = new Source(directory);
                panel.results.reset();
                compare();
            }).show();
    }

    private void chooseZip() {
        FileChooser.open("zip").submit(file -> {
            if (!isShown() || locked() || job != null) return;
            Job request = job = new Job();
            request.start(ReviewSession.Stage.UNPACKING, 0);
            var cache = Management.zipCache();
            lib.read(store -> IncomingZip.open(cache, file.name(), file.read(), request), next -> {
                if (!isShown() || request.cancelled) {
                    discard(next);
                    failed(request, new CancellationException());
                    return;
                }
                releaseArchive();
                archive = next;
                incoming = new Source(next.root);
                panel.results.reset();
                job = null;
                compare();
            }, error -> failed(request, error));
        });
    }

    private void releaseArchive() {
        if (archive != null) discard(archive);
        archive = null;
    }

    private void discard(IncomingZip files) {
        lib.read(store -> { files.close(); return null; }, ignored -> {}, arc.util.Log::err);
    }

    private boolean unpacking() { return job != null && job.progress.stage() == ReviewSession.Stage.UNPACKING; }
    private boolean locked() { return writing || unpacking() || merge != null && merge.dirty(); }
    private boolean canWrite() { return !writing && !unpacking() && mode.canWrite(report); }

    private void paste() {
        if (!writing && job == null) paste(lib, target, mode.pasteMode(), this::returned);
    }

    private void changed() {
        returned(true);
    }

    /** A nested clipboard comparison can change the rules without writing a file. */
    private void returned(boolean refreshTarget) {
        if (!isShown()) return;
        var saved = Profile.load();
        if (!saved.equals(profile)) {
            profile = saved;
            rules.clearChildren();
            limit.clearChildren();
            profile.controls(rules, limit, lib, this::changeProfile);
            ReviewPanel.compact(rules);
            ReviewPanel.compact(limit);
            panel.results.reset();
        } else if (!refreshTarget) return;
        if (refreshTarget) {
            var next = Management.target(lib);
            if (!next.root().equals(target.root())) panel.results.reset();
            target = next.root().equals(lib.root()) ? Management.current(lib) : next;
        }
        compare();
    }

    private void reload() {
        target = new Source(target.root());
        if (incoming != null) incoming = new Source(incoming.root());
        compare();
    }

    private void cancel() {
        if (job != null) job.cancelled = true;
    }

    private void compare() {
        cancel();
        report = null;
        panel.loading();
        if (merge != null) {
            if (incoming == null) {
                message = lib.t("Choose the incoming library.", "请选择传入蓝图库。");
                return;
            }
        }
        Job request = job = new Job();
        if (target.root().equals(lib.root()) && target.files() == null) {
            lib.refresh(() -> {
                if (job != request || !isShown()) return;
                if (request.cancelled) {
                    failed(request, new CancellationException());
                    return;
                }
                target = Management.current(lib);
                submit(request);
            }, failure -> failed(request, failure));
        } else submit(request);
    }

    private void submit(Job request) {
        var original = target;
        var added = incoming;
        var rules = profile;
        lib.async(() -> session.run(request, original, added, clipboard, rules.rules(), rules.allowance()), result -> {
            if (!isShown() || job != request) return;
            if (request.cancelled && result.complete()) {
                failed(request, new CancellationException());
                return;
            }
            job = null;
            report = result;
            if (result.complete()) {
                target = result.target();
                incoming = result.incoming();
            }
            if (merge != null && merge.load(result.plan(), result.complete())) {
                Vars.ui.showInfoFade(lib.t("Matches changed. Review affected replacements again.",
                    "匹配范围已改变，相关替换已取消，请重新核对。"));
            }
            showResults();
        }, failure -> failed(request, failure));
    }

    private void failed(Job request, Throwable error) {
        if (!isShown() || job != request) return;
        job = null;
        if (error instanceof CancellationException) message = lib.t("Cancelled", "已取消");
        else {
            message = literal(error.getMessage());
            lib.error(error);
        }
    }

    private String stage() {
        if (job == null) return "";
        if (job.cancelled) return lib.t("Cancelling…", "正在取消…");
        return switch (job.progress.stage()) {
            case UNPACKING -> lib.t("Reading ZIP…", "读取 ZIP…");
            case SCANNING -> lib.t("Scanning files…", "扫描文件…");
            case READING -> lib.t("Reading schematics", "读取蓝图");
            case IDENTITY -> lib.t("Checking identical files", "核对相同蓝图");
            case PREPARING -> lib.t("Preparing schematics", "准备比较");
            case EXACT -> lib.t("Comparing exact matches", "比较完全重复组");
            case NEAR -> lib.t("Comparing near matches", "比较近似候选");
            case RESULTS -> lib.t("Collecting results…", "整理结果…");
        };
    }

    private String count() {
        if (job == null) return "";
        var p = job.progress;
        return p.total() == 0 ? "" : Math.round(100 * p.fraction()) + "%    " + p.completed() + " / " + p.total();
    }

    private void showResults() {
        var rows = merge == null ? report.rows() : merge.pending();
        panel.replace(rows, report);
        long empty = report.issues().stream().filter(i -> i.status() == ProjectionBuilder.Status.EMPTY).count();
        long failed = report.issues().stream().filter(i -> !i.input().structurallyReadable()).count();
        long unsupported = report.issues().size() - empty - failed;
        String readErrors = lib.t("Unreadable", "不可读") + " " + failed;
        if (merge != null) {
            long targetErrors = failed - merge.files(MergeReview.Tab.FAILED).size();
            readErrors = targetErrors == 0 ? "" : lib.t("Target unreadable", "目标库不可读") + " " + targetErrors;
        }
        long exact = rows.stream().filter(row -> row.extra() == 0 && !row.right().isEmpty()).count();
        hasExact = exact > 0;
        long near = report.rows().stream().filter(row -> row.extra() > 0).count();
        message = (report.complete() ? "" : "[accent]" + lib.t("Partial results", "部分结果") + "[]   ")
            + (clipboard != null && exact == 0 && near == 0 && report.complete() &&
                report.issues().stream().noneMatch(i -> i.input() == clipboard)
                ? lib.t("No matches for the clipboard", "没有匹配剪贴板蓝图的候选")
                : merge == null ? lib.t("Exact", "完全匹配") + " " + exact + "   " + lib.t("Near", "近似") + " " + near
                : merge.summary())
            + "   " + readErrors
            + "   " + lib.t("Unsupported", "无法比较") + " " + unsupported
            + "   " + lib.t("Empty", "空投影") + " " + empty;
    }

    private void issues() {
        var dialog = new BaseDialog(lib.t("Read issues", "读取问题"));
        dialog.setFillParent(false);
        float width = Math.min(720, Core.scene.getWidth()/Scl.scl()-64);
        float height = Math.min(500, Core.scene.getHeight()/Scl.scl()-160);
        dialog.cont.pane(t -> {
            t.top();
            for (var issue : report.issues()) {
                var input = issue.input();
                String path = input.source().isEmpty() ? lib.t("Clipboard", "剪贴板") : report.relativePath(input);
                if (report.incoming() != null) {
                    path = (report.isIncoming(input) ? lib.t("Incoming", "传入库") : lib.t("Target", "目标库")) + "  " + path;
                }
                t.add("[accent]" + path + "[]").wrap().growX().pad(6f).row();
                if (issue.status() == ProjectionBuilder.Status.EMPTY) {
                    t.add(lib.t("No participating buildings.", "没有参与比较的方块。")).growX().row();
                }
                for (var detail : issue.details()) {
                    t.add(literal(detail.code() + "  " + detail.detail())).wrap().growX().row();
                }
            }
        }).scrollX(false).width(width).maxHeight(height).pad(8);
        dialog.addCloseButton();
        dialog.show();
    }

    private void archiveAction(Table actions, boolean first) {
        if (clipboard != null) return;
        var file = panel.results.side(first).file();
        actions.button(first ? lib.t("Archive left", "归档左图") : lib.t("Archive right", "归档右图"),
            Icon.trash, () -> archive(List.of(file)))
            .disabled(b -> !canWrite()).growX().height(46f);
    }

    private void mergeActions(Table actions) {
        var file = panel.results.side(false).file();
        actions.defaults().growX().uniformX().height(46f).pad(2f);
        actions.button(lib.t("Keep old", "保留原库"), () -> merge.choose(file, Decision.EXCLUDE))
            .disabled(b -> !canWrite());
        actions.button(lib.t("Add directly", "直接加入"), () -> merge.choose(file, Decision.ADD))
            .name("merge-add").disabled(b -> !canWrite())
            .tooltip(lib.t("Add on merge without replacing any originals. Changing rules keeps this choice.",
                "合并时加入这张蓝图，不替换原件。更改规则后仍保留此选择。"));
        actions.button(lib.t("Keep new", "保留传入"), () -> merge.choose(file, Decision.REPLACE))
            .disabled(b -> !canWrite());
    }

    private void undo() {
        if (writing || job != null) return;
        if (mode.persistentUndo()) {
            writing = true;
            Runnable settled = () -> {
                writing = false;
                changed();
            };
            HistoryDialog.undo(lib, settled, settled);
        } else if (mode == Mode.MERGE && canWrite()) merge.undo();
    }

    private void archive(List<SchematicInput> files) {
        var mode = lib.archiveMode();
        var root = target.root();
        write(store -> store.archive(files, root, mode), () -> {
            if (!isShown()) return;
            // Retain immutable revisions and their projections when archiving from external folders.
            var removed = Set.copyOf(files);
            target = root.equals(lib.root()) ? Management.current(lib)
                : new Source(root, target.files().stream().filter(file -> !removed.contains(file)).collect(immutableList()));
            compare();
            lib.notifyUndoable(lib.t("Archived", "已归档"));
        });
    }

    private void bulk() {
        if (!canWrite()) return;
        var active = panel.results.current();
        var files = report.archiveExceptRight(active, panel.results.right());
        if (files.isEmpty()) {
            Vars.ui.showInfo(lib.t("No exact groups.", "没有完全匹配组。"));
            return;
        }
        var groups = report.rows().stream().filter(ReviewSession.Row::group).count();
        String scope = active != null && active.group()
            ? lib.t("Keep the second in every other group. Keep this file on the right",
                "其余组保留第二张。当前组保留右侧文件") + "\n" + report.relativePath(panel.results.side(false).file())
            : lib.t("Keep the second member of every exact group. No exact group is selected.",
                "未选中完全匹配组。每个完全匹配组均保留第二张。");
        if (active != null && active.extra() > 0) {
            for (var side : List.of(panel.results.side(true), panel.results.side(false))) {
                if (files.contains(side.file())) scope += "\n[accent]" + lib.t("Shown here and scheduled for archive",
                    "当前近似对比中将归档的文件") + "[]  " + report.relativePath(side.file());
            }
        }
        Vars.ui.showConfirm(lib.t("Keep one per exact group?", "每个完全匹配组保留一张？"),
            scope + "\n" + lib.t("Includes skipped and filtered-out groups.", "包含已跳过及筛选隐藏的组。")
                + "\n" + lib.t("Keep", "保留") + " " + groups + "   " + lib.t("Archive", "归档") + " " + files.size(),
            () -> archive(files));
    }

    private void commit(MergePlan plan) {
        Path root = target.root();
        var mode = lib.archiveMode();
        write(store -> store.merge(plan, root, mode), () -> {
            Vars.ui.showInfoFade(lib.t("Merge complete", "合并完成"));
            if (isShown()) hide();
        });
    }

    private void save() {
        Path root = target.root();
        var initial = clipboard.schematic().orElseThrow().tags.getOrDefault("name", "schematic");
        Vars.ui.showTextInput(lib.t("Save copy", "保存副本"), literal(root), 128, initial, name ->
            write(store -> store.save(clipboard, root, name), () -> {
                Vars.ui.showInfoFade(lib.t("Saved", "已保存"));
                targetChanged = true;
                if (isShown()) hide();
            }));
    }

    private void write(Library.StoreTask<Change> command, Runnable done) {
        if (!canWrite()) return;
        writing = true;
        lib.write(command, () -> {
            writing = false;
            done.run();
        }, failure -> {
            writing = false;
            if (failure instanceof PartialWrite progress) showPartial(progress);
            else lib.error(failure);
            if (failure instanceof MergeTargetException) return;
            // A failed publication may have changed both pending conflicts and additions.
            if (merge != null) {
                merge.clear();
                incoming = new Source(incoming.root());
                Vars.ui.showInfoFade(lib.t("Merge stopped. Reloading both libraries for review.",
                    "合并已停止。正在重新读取两侧蓝图库，请核对结果。"));
            }
            changed();
        });
    }

    private void showPartial(PartialWrite progress) {
        var dialog = new BaseDialog(lib.t("Operation stopped", "操作中断"));
        dialog.setFillParent(false);
        float width = Math.min(640, Core.scene.getWidth()/Scl.scl()-60);
        dialog.cont.add(literal(progress.getMessage())).color(Pal.remove).wrap().width(width).row();
        dialog.cont.add(lib.t("Added", "已新增") + "  " + progress.added.size() + " / " + progress.plannedAdditions
            + "    " + lib.t("Archived", "已归档") + "  " + progress.archived.size() + " / " + progress.plannedArchives)
            .pad(8).row();
        dialog.cont.pane(list -> {
            for (String path : progress.added)
                list.add(lib.t("Added", "已新增") + "  " + literal(path)).wrap().growX().row();
            for (String name : progress.archived)
                list.add(lib.t("Archived", "已归档") + "  " + literal(name)).wrap().growX().row();
        }).width(width).maxHeight(Core.scene.getHeight()/Scl.scl()-300).scrollX(false).row();
        dialog.cont.add(lib.t("The completed changes can be undone together.", "已完成的变更可一起撤销。")).pad(6);
        dialog.addCloseButton();
        dialog.show();
    }
}
