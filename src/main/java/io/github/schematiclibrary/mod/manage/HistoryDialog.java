package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import io.github.schematiclibrary.files.ArchiveStatus;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.files.LibraryFilesStore.Item;
import io.github.schematiclibrary.files.OperationLog;
import io.github.schematiclibrary.files.StoredPaths;
import io.github.schematiclibrary.schematic.SchematicInput;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.Library;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.manage.Management.literal;

final class HistoryDialog extends BaseDialog {
    private static final ZoneId zone = ZoneId.systemDefault();
    private static final DateTimeFormatter localTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone);
    private static final DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm:ss");
    private final Library lib;
    private final Table content = new Table();
    private final Table next = new Table();
    private boolean logs, undoing;
    private Item latest;

    static String summary(Library lib, boolean full) {
        var item = lib.nextUndo();
        if (item == null) return lib.t("No operation to undo", "没有可撤销的操作");
        String title = title(lib, item, displayName(item, item.schematicName()));
        if (!full) return clock.format(Instant.parse(item.timestamp()).atZone(zone)) + "  " + title;
        String path = item.paths().isEmpty() ? "" : "\n" + literal(item.paths().get(0));
        return lib.t("Undo ", "撤销") + label(lib, item.kind()) + "  " + time(item.timestamp()) + "\n" + title + path;
    }

    static Cell<TextButton> undoButton(Library lib, Table buttons, Runnable undo) {
        var cell = buttons.button(lib.t("Undo", "撤销"), Icon.undo, undo);
        Management.undoHint(lib, cell.get());
        buttons.label(() -> summary(lib, false)).width(270).padLeft(8).ellipsis(true)
            .labelAlign(Align.left).name("next-undo").with(Dialogs::showOverflow);
        return cell;
    }

    HistoryDialog(Library lib) {
        super(lib.t("Operation history", "操作历史"));
        this.lib = lib;
        cont.add(next).growX().row();
        cont.table(t -> {
            t.defaults().height(40f);
            t.button(lib.t("Recovery", "恢复记录"), Styles.flatTogglet, () -> view(false)).checked(b -> !logs).growX();
            t.button(lib.t("Permanent log", "永久日志"), Styles.flatTogglet, () -> view(true)).checked(b -> logs).growX();
        }).growX().pad(4f).row();
        cont.pane(content.top()).scrollX(false).grow();
        addCloseButton();
        if (Vars.mobile) {
            float size = Math.min(210, (Core.scene.getWidth()/Scl.scl()-36)/3);
            buttons.getCells().first().width(size);
            buttons.defaults().width(size);
        }
        buttons.button(lib.t("Undo", "撤销"), Icon.undo, this::undoLatest).disabled(b -> latest == null || undoing);
        buttons.button(lib.t("Clear history", "清空撤销记录"), Icon.trash, this::clearRecords).disabled(b -> undoing);
        Dialogs.shortcuts(this, this::undoLatest, () ->
            ReviewDialog.paste(lib, Management.target(lib), ReviewDialog.Mode.CLIPBOARD, changed -> { if (changed) reload(); }));
        shown(this::reload);
    }

    private void view(boolean log) {
        if (log == logs) return;
        logs = log;
        reload();
    }

    private record Snapshot(Item latest, List<Item> entries, List<OperationLog.Entry> events, Map<String, String> names) {}

    // Earlier standalone archive journals store paths only. Resolve their names on the file worker
    // when history opens, never during normal library indexing or undo availability checks.
    private static String name(Item item) {
        String name = item.schematicName();
        if (name == null && item.archived() != null) {
            Path file = item.status() == ArchiveStatus.UNDONE ? item.paths().get(item.paths().size() - 1) : item.archived();
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                name = SchematicInput.read(file).schematic().map(s -> s.tags.get("name")).orElse(null);
            }
        }
        return displayName(item, name);
    }

    private static String displayName(Item item, String name) {
        if (name == null || name.isBlank()) {
            if (item.paths().isEmpty()) return "";
            String leaf = item.paths().get(0).getFileName().toString();
            name = leaf.replaceFirst("(?i)\\.(msch|txt)$", "");
        }
        return name.replace('\n', ' ').replace('\r', ' ');
    }

    private void reload() {
        // Arc's shown callback runs before Scene.add. Check visibility on completion only.
        boolean log = logs;
        latest = null;
        next.clear();
        content.clear();
        next.add("@loading");
        lib.read(store -> {
            var entries = store.history();
            var last = entries.stream().filter(item -> item.status() == ArchiveStatus.APPLIED).findFirst().orElse(null);
            var names = new LinkedHashMap<String, String>();
            for (var item : entries) if (!log || item == last) names.put(item.id(), name(item));
            return new Snapshot(last, entries, log ? store.log() : List.of(), names);
        }, snapshot -> {
            if (logs != log || !isShown()) return;
            next.clear();
            content.clear();
            latest = snapshot.latest;
            if (latest == null) next.add(lib.t("No operation to undo", "没有可撤销的操作"));
            else {
                next.add("[accent]" + lib.t("Next undo", "下次撤销") + "[]").padRight(8);
                describe(next, latest, snapshot.names.get(latest.id()), time(latest.timestamp()));
                next.button(Icon.info, Styles.emptyi, () -> details(latest)).name("next-details").size(36f);
            }
            if (log ? snapshot.events.isEmpty() : snapshot.entries.isEmpty()) {
                content.add(log ? lib.t("No operations recorded", "暂无操作日志")
                    : lib.t("No recovery records", "暂无恢复记录")).pad(16);
            } else if (log) {
                for (int i = snapshot.events.size() - 1; i >= 0; i--) {
                    var entry = snapshot.events.get(i);
                    content.add("[accent]" + time(entry.timestamp()) + "[]  " + describe(entry))
                        .wrap().growX().left().pad(6f).row();
                }
            } else {
                LocalDate previous = null;
                for (var item : snapshot.entries) {
                    var stamp = Instant.parse(item.timestamp()).atZone(zone);
                    var day = stamp.toLocalDate();
                    if (!day.equals(previous)) {
                        content.table(header -> {
                            header.add(day.toString()).color(Pal.accent).name("recovery-day").padRight(12);
                            header.image().color(Pal.gray).height(2).growX();
                        }).growX().padLeft(8).padRight(8).padTop(previous == null ? 4 : 12).padBottom(6).row();
                        previous = day;
                    }
                    content.table(Styles.black6, t -> {
                        describe(t, item, snapshot.names.get(item.id()), clock.format(stamp));
                        if (item.archived() != null && item.status() == ArchiveStatus.APPLIED) {
                            t.button(lib.t("Restore", "恢复"), Icon.undo, () -> restore(item))
                                .name("restore-archive").height(36).disabled(b -> undoing);
                        }
                        t.button(item.error() == null ? Icon.info : Icon.warning, Styles.emptyi, () -> details(item))
                            .size(36f).tooltip(label(lib, item.kind()) + " · " + status(item.status()));
                    }).growX().padBottom(2f).row();
                }
            }
        });
    }

    private String describe(OperationLog.Entry entry) {
        var args = entry.arguments();
        String name = label(lib, entry.messageKey());
        if (entry.messageKey().equals("logMerge") && args.size() == 4) {
            return name + "  " + lib.t("Added", "新增") + " " + literal(args.get(0))
                + "  " + lib.t("Identical", "相同") + " " + literal(args.get(1))
                + "  " + lib.t("Kept incoming", "保留传入") + " " + literal(args.get(2))
                + "  " + lib.t("Kept original", "保留原库") + " " + literal(args.get(3));
        }
        return name + "  " + literal(String.join("  ·  ", args));
    }

    private static String time(String raw) {
        try {
            return localTime.format(Instant.parse(raw));
        } catch (DateTimeParseException invalid) {
            return literal(raw);
        }
    }

    private static String title(Library lib, Item item, String name) {
        String count = item.archived() == null && item.paths().size() > 1 ? "  × " + item.paths().size() : "";
        return (name.isBlank() ? label(lib, item.kind()) : literal(name)) + count;
    }

    private void describe(Table row, Item item, String name, String when) {
        row.add(when).minWidth(96).labelAlign(Align.left).color(arc.graphics.Color.lightGray).padLeft(8).padRight(12);
        var text = row.add(title(lib, item, name)).name("recovery-name").minWidth(0).growX().ellipsis(true)
            .labelAlign(Align.left).get();
        if (item.status() == ArchiveStatus.UNDONE) text.setColor(arc.graphics.Color.gray);
    }

    private void details(Item item) {
        var text = new StringJoiner("\n");
        if (item.schematicName() != null) text.add(literal(item.schematicName()));
        text.add(status(item.status()) + "  " + time(item.timestamp()));
        var archives = item.batchArchives();
        item.standalonePaths().forEach(path -> text.add(literal(path)));
        for (var archive : archives) {
            text.add(status(archive.status()) + "  " + literal(StoredPaths.resolve(archive.originalPath())));
            String location = item.kind().equals("RENAME") ? lib.t("Renamed to", "重命名为") : lib.t("Archive location", "归档位置");
            text.add(location + "  " + literal(StoredPaths.resolve(archive.archivedPath())));
            if (archive.restorePath() != null)
                text.add(lib.t("Restore location", "恢复位置") + "  " + literal(StoredPaths.resolve(archive.restorePath())));
            if (archive.error() != null) text.add(literal(archive.error()));
        }
        if (item.archived() != null) text.add(lib.t("Archive location", "归档位置") + "  " + literal(item.archived()));
        if (item.error() != null) text.add(literal(item.error()));
        var dialog = new BaseDialog(label(lib, item.kind()));
        dialog.setFillParent(false);
        dialog.cont.pane(t -> t.add(text.toString()).name("history-details").wrap().growX().pad(8))
            .width(Math.min(620, Core.scene.getWidth()/Scl.scl()-60))
            .maxHeight(Core.scene.getHeight()/Scl.scl()-180).scrollX(false);
        dialog.addCloseButton();
        dialog.show();
    }

    private void undoLatest() {
        if (latest != null) restore(null);
    }

    private void restore(Item selected) {
        if (undoing) return;
        undoing = true;
        Runnable settled = () -> {
            undoing = false;
            if (isShown()) reload();
        };
        undo(lib, selected, settled, settled);
    }

    static void undo(Library lib, Runnable done) { undo(lib, done, () -> {}); }

    /** The review stays locked through the alternate-path prompt, including cancel and failure. */
    static void undo(Library lib, Runnable done, Runnable stopped) {
        undo(lib, null, done, stopped);
    }

    private static void undo(Library lib, Item selected, Runnable done, Runnable stopped) {
        Consumer<Throwable> failure = error -> {
            stopped.run();
            lib.error(error);
        };
        record Restore(Item item, Map<Path, Path> conflicts) {}
        lib.read(store -> {
            Item item = selected != null ? selected : store.latest();
            return new Restore(item, item == null ? Map.of() : item.restoreConflicts());
        }, restore -> {
            if (restore.item() == null) {
                stopped.run();
                Vars.ui.showInfoFade(lib.t("No operation to undo", "没有可撤销的操作"));
                return;
            }
            Consumer<Map<Path, Path>> submit = destinations -> lib.write(store -> {
                if (selected != null) return store.restoreArchive(selected.id(), destinations.get(selected.paths().get(0)));
                return store.undoTo(restore.item().id(), destinations);
            }, done, failure);
            if (restore.conflicts().isEmpty()) submit.accept(Map.of());
            else alternate(lib, restore.item(), restore.conflicts(), submit, stopped);
        }, failure);
    }

    private static void alternate(Library lib, Item item, Map<Path, Path> conflicts,
                                  Consumer<Map<Path, Path>> submit, Runnable stopped) {
        var dialog = new BaseDialog(lib.t("Restore conflicts", "恢复路径冲突") + "  × " + conflicts.size());
        dialog.setFillParent(false);
        float width = Math.min(640, Core.scene.getWidth()/Scl.scl()-60);
        dialog.cont.add(lib.t("Choose a different folder or name. Existing files will be kept.",
            "原路径不可用，请确认新文件夹或文件名。已有文件会保留。")).wrap().width(width).pad(6).row();
        var rows = new ArrayList<RestoreRow>();
        dialog.cont.pane(list -> conflicts.forEach((original, suggested) -> {
            list.table(Styles.black6, row -> rows.add(new RestoreRow(lib, row, original, suggested)))
                .growX().padBottom(4).row();
        })).width(width).maxHeight(Core.scene.getHeight()/Scl.scl()-230).scrollX(false);
        boolean[] accepted = {false};
        dialog.closeOnBack();
        dialog.buttons.defaults().size(170, 50).pad(4);
        dialog.buttons.button("@cancel", dialog::hide);
        dialog.buttons.button(lib.t("Restore", "恢复"), Icon.undo, () -> {
            var destinations = new LinkedHashMap<Path, Path>();
            var reserved = new HashSet<>(item.pendingRestores());
            for (var row : rows) {
                Path path = row.folder.resolve(row.file.getText());
                if (!reserved.add(path)) {
                    Vars.ui.showInfoFade(lib.t("Duplicate restore destination  ", "恢复位置重复  ") + literal(path.getFileName()));
                    Core.scene.setKeyboardFocus(row.file);
                    row.file.selectAll();
                    return;
                }
                destinations.put(row.original, path);
            }
            accepted[0] = true;
            dialog.hide();
            submit.accept(destinations);
        }).disabled(b -> {
            for (var row : rows) if (!row.file.isValid()) return true;
            return false;
        });
        dialog.hidden(() -> { if (!accepted[0]) stopped.run(); });
        dialog.show();
        TextField file = rows.get(0).file;
        Core.scene.setKeyboardFocus(file);
        file.selectAll();
    }

    private static final class RestoreRow {
        final Path original;
        final TextField file;
        Path folder;

        RestoreRow(Library lib, Table row, Path original, Path suggested) {
            this.original = original;
            folder = suggested.getParent();
            boolean changeFolder = original.equals(suggested);
            row.margin(6);
            ReviewPanel.rootLabel(row, () -> original, "").row();
            row.table(target -> {
                target.image(Icon.rightSmall).size(20).padRight(4);
                ReviewPanel.rootLabel(target, () -> folder, "");
                if (changeFolder) target.label(() -> folder.equals(original.getParent())
                    ? "[scarlet]" + lib.t("Change folder", "请更换文件夹") + "[]" : "").padRight(6);
                target.button(Icon.folder, () -> new FolderDialog(lib, lib.t("Restore folder", "恢复位置"),
                    folder, path -> folder = path).show()).size(44);
            }).growX().row();
            file = row.field(suggested.getFileName().toString(), value -> {})
                .minWidth(0).growX().height(44).name("restore-name").get();
            file.setValidator(value -> {
                try {
                    if (changeFolder && folder.equals(original.getParent())) return false;
                    if (value.isBlank() || value.equals(".") || value.equals("..")) return false;
                    Path name = Paths.get(value);
                    return name.getRoot() == null && name.getNameCount() == 1 && !folder.resolve(name).equals(original);
                } catch (InvalidPathException invalid) { return false; }
            });
        }
    }

    private void clearRecords() {
        Vars.ui.showConfirm(lib.t("Clear undo records? The files and permanent log will remain.",
            "清空撤销记录？保留现有文件及永久日志。"), () -> lib.write(store -> {
                store.clearHistory();
                return new LibraryFilesStore.Change(List.of(), null);
            }, this::reload));
    }

    private String status(ArchiveStatus status) {
        return switch (status) {
            case PREPARED -> lib.t("Prepared", "已准备");
            case APPLIED -> lib.t("Applied", "已执行");
            case UNDO_PREPARED -> lib.t("Undo pending", "撤销待处理");
            case UNDONE -> lib.t("Undone", "已撤销");
            case FAILED -> lib.t("Failed", "失败");
            case NEEDS_REVIEW -> "[scarlet]" + lib.t("Needs review", "需要检查") + "[]";
        };
    }

    private static String label(Library lib, String key) {
        return switch (key) {
            case "logArchive", "ARCHIVE" -> lib.t("Archive", "归档");
            case "logArchiveBatch", "ARCHIVE_BATCH" -> lib.t("Batch archive", "批量归档");
            case "logUndoArchive" -> lib.t("Restore archive", "撤销归档");
            case "logUndoArchiveBatch" -> lib.t("Restore archive batch", "撤销批量归档");
            case "logImport" -> lib.t("Added", "加入");
            case "logSave", "SAVE" -> lib.t("Save copy", "保存副本");
            case "logUndoImport" -> lib.t("Remove saved file", "撤销加入");
            case "logRename" -> lib.t("Rename", "重命名");
            case "logRenameBatch", "RENAME" -> lib.t("Rename files", "批量重命名文件");
            case "logUndoRename" -> lib.t("Undo rename", "撤销重命名");
            case "logEdit", "EDIT" -> lib.t("Edit schematic", "编辑蓝图");
            case "logUndoEdit" -> lib.t("Undo edit", "撤销编辑");
            case "logMerge", "MERGE" -> lib.t("Merge", "合并");
            case "logUndoMerge" -> lib.t("Undo merge", "撤销合并");
            case "logClearUndo" -> lib.t("Clear undo records", "清空撤销记录");
            case "logFailure" -> lib.t("Operation failed", "操作失败");
            case "logUnreadableLines" -> lib.t("Unreadable log lines", "不可读的日志行");
            default -> literal(key);
        };
    }
}
