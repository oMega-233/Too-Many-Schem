package io.github.schematiclibrary.mod;

import arc.Core;
import arc.util.Log;
import io.github.schematiclibrary.files.ArchiveMode;
import io.github.schematiclibrary.files.StoredPaths;
import io.github.schematiclibrary.files.LibraryFilesStore;
import io.github.schematiclibrary.files.LibraryFilesStore.Change;
import io.github.schematiclibrary.mod.manage.Management;
import io.github.schematiclibrary.mod.manage.ReviewSession;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.game.Schematic;
import mindustry.type.Category;
import mindustry.world.Block;
import mindustry.world.meta.BuildVisibility;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.Features.Feature.*;

/** One profile, one disk queue and one immutable revision of the active library visible to the UI. */
public final class Library implements AutoCloseable {
    static final String ARCHIVE_METHOD = "schematic-library-archive-extension";
    private final Features features;
    private final Path root = Vars.schematicDirectory.file().toPath().toAbsolutePath().normalize();
    private final GameSchematics host;
    private final OrderedWork work = new OrderedWork(Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4));
    private final FileIndex index = new FileIndex(root, work);
    private SoftReference<ReviewSession> reviews = new SoftReference<>(null);
    private final LibraryFilesStore store = new LibraryFilesStore(
        Vars.dataDirectory.child("schematic-library").file().toPath(), root);
    private final ThreadPoolExecutor disk = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(), Thread.ofPlatform().name("schematic-library-files").daemon(true).factory());
    private final ExecutorService workers = Executors.newFixedThreadPool(2, Thread.ofPlatform()
        .priority(Thread.MIN_PRIORITY).name("schematic-library-work-", 1).daemon(true).factory());
    private final Set<Runnable> listeners = new LinkedHashSet<>();
    private FileIndex.Snapshot current = FileIndex.Snapshot.EMPTY;
    private boolean recovered, closed;
    private LibraryFilesStore.Item nextUndo;

    public LibraryFilesStore.Item nextUndo() { return nextUndo; }

    private void refreshUndo() {
        read(LibraryFilesStore::latest, item -> nextUndo = item);
    }

    Library(Features features) {
        this.features = features;
        host = new GameSchematics(root, features);
    }

    public String t(String en, String zh) { return Features.text(en, zh); }
    public boolean browser() { return features.enabled(BROWSER); }
    public float badgeAlpha() { return features.badgeAlpha(); }
    public boolean filters() { return features.enabled(FILTERS); }
    public boolean displays() { return features.enabled(DISPLAYS); }
    public boolean editor() { return features.enabled(EDITOR); }
    public boolean history() { return features.enabled(HISTORY); }
    public Path root() { return root; }
    public BlockCatalog catalog() { return BlockCatalog.loadDefault(); }
    public OrderedWork work() { return work; }

    /** Comparison views identify the schematic by its embedded name and show its source separately. */
    public String schematicTitle(SchematicInput input) {
        return input.schematic().map(s -> s.tags.get("name")).filter(name -> !name.isBlank())
            .orElseGet(() -> t("Untitled schematic", "未命名蓝图"));
    }

    /** Display only. File identity and comparison never depend on a rendered path. */
    public static String relativePath(Path root, SchematicInput file) {
        return file.source().map(path -> relativePath(root, path)).orElse("");
    }

    public static String relativePath(Path root, Path path) {
        return root.relativize(path).toString().replace("[", "[[");
    }

    public String categoryName(Category category) {
        return Core.bundle.get("database-tag." + category.name());
    }

    /** Include sandbox and campaign tools across maps, but exclude editor and world-logic privileges. */
    public static boolean playerBlock(Block block) {
        return block.placeablePlayer && block.canBeBuilt()
            && block.buildVisibility != BuildVisibility.editorOnly
            && block.buildVisibility != BuildVisibility.worldProcessorOnly;
    }

    /** The full build menu in content order, independent of research and the current map. */
    public List<Block> blocks(Category category, int planet) {
        var selected = planet == 2 ? null : planet == 0 ? Planets.serpulo : Planets.erekir;
        List<Block> result = new ArrayList<>();
        for (Block block : Vars.content.blocks()) {
            if (!playerBlock(block)) continue;
            if (category != null && block.category != category) continue;
            if (!block.isOnPlanet(selected)) continue;
            result.add(block);
        }
        return result;
    }

    /** Called on the UI thread. Closed reviews can yield their eight-orientation cache to the GC. */
    public ReviewSession reviews() {
        var session = reviews.get();
        if (session == null) {
            session = new ReviewSession(catalog(), work);
            reviews = new SoftReference<>(session);
        }
        return session;
    }

    public List<SchematicInput> inputs() { return current.ordered(); }
    public boolean ready() { return current != FileIndex.Snapshot.EMPTY; }
    public Path localPath(Schematic s) { return host.path(s); }
    public SchematicInput input(Schematic s) {
        Path path = localPath(s);
        return path == null ? null : current.files().get(path);
    }
    public Schematic nativeFor(SchematicInput input) { return host.registered(input); }
    public Schematic decode(SchematicInput input) { return host.decode(input); }
    public void disposePreview(Schematic s) { host.disposePreview(s); }
    public boolean writable(SchematicInput input) {
        return input.source().filter(GameSchematics::binary).filter(current.files()::containsKey).isPresent();
    }
    public void onChange(Runnable listener) { listeners.add(listener); }
    public void removeListener(Runnable listener) { listeners.remove(listener); }

    void start() {
        if (browser()) {
            refresh();
        } else if (Vars.dataDirectory.child("schematic-library").exists()) {
            // Stock browsing needs no startup index. Still settle interrupted operations
            // before the player can act on files left over from a previous session.
            submit(disk, () -> {
                var change = recover();
                return change.changed().isEmpty() ? null : new Update(index.changed(change.changed()), change, null);
            }, result -> {
                if (result != null) {
                    publish(result);
                    refreshUndo();
                }
            }, this::error);
        }
    }

    private Change recover() throws IOException {
        if (recovered) return new Change(List.of(), null);
        Files.createDirectories(root);
        Change recovery = store.reconcile();
        recovered = true;
        return recovery;
    }

    public void refresh() { refresh(() -> {}); }

    public void refresh(Runnable done) { refresh(done, this::error); }

    public void refresh(Runnable done, Consumer<Throwable> failure) {
        scan(false, done, failure);
    }

    public void reopen() { scan(true, () -> {}, this::error); }

    private void scan(boolean reopen, Runnable done, Consumer<Throwable> failure) {
        submit(disk, () -> {
            Change recovery = recover();
            return new Update(index.scan(reopen), recovery, null);
        }, result -> {
            if (!ready()) refreshUndo();
            if (!reopen || !ready() || !current.ordered().equals(result.snapshot().ordered())) publish(result);
            done.run();
        }, failure);
    }

    private record Update(FileIndex.Snapshot snapshot, Change change, Exception failure) {}

    private void publish(Update result) {
        FileIndex.Snapshot previous = current;
        current = result.snapshot();
        try {
            // On startup the host may already hold a file removed by journal recovery.
            host.reconcile(previous, current, Set.copyOf(result.change().changed()));
        } catch (RuntimeException failure) {
            error(failure);
        }
        for (Runnable listener : List.copyOf(listeners)) listener.run();
        if (result.change().warning() != null) Vars.ui.showInfo(result.change().warning());
    }

    @FunctionalInterface
    public interface StoreTask<T> {
        T run(LibraryFilesStore store) throws IOException;
    }

    public <T> void read(StoreTask<T> task, Consumer<T> done) { read(task, done, this::error); }

    public <T> void read(StoreTask<T> task, Consumer<T> done, Consumer<Throwable> failure) {
        submit(disk, () -> task.run(store), done, failure);
    }

    public void write(StoreTask<Change> task, Runnable done) { write(task, done, this::error); }

    public void write(StoreTask<Change> task, Runnable done, Consumer<Throwable> failure) {
        mutate(task, ignored -> done.run(), failure);
    }

    private void mutate(StoreTask<Change> task, Consumer<Change> done, Consumer<Throwable> failure) {
        submit(disk, () -> {
            try {
                Change change = task.run(store);
                return new Update(index.changed(change.changed()), change, null);
            } catch (IOException | RuntimeException e) {
                // A failed batch can still have published files. Re-read before showing the error.
                try {
                    return new Update(index.scan(), new Change(List.of(), null), e);
                } catch (IOException scanError) {
                    e.addSuppressed(scanError);
                    throw e;
                }
            }
        }, result -> {
            publish(result);
            refreshUndo();
            if (result.failure() == null) done.accept(result.change());
            else failure.accept(result.failure());
        }, failure);
    }

    public ArchiveMode archiveMode() {
        return Core.settings.getBool(ARCHIVE_METHOD, false) ? ArchiveMode.APPEND_ARCHIVED_EXTENSION
            : ArchiveMode.MOVE_TO_ARCHIVE_FOLDER;
    }
    public void archiveMode(ArchiveMode mode) {
        Core.settings.put(ARCHIVE_METHOD, mode == ArchiveMode.APPEND_ARCHIVED_EXTENSION);
    }

    /** The stock list has no file index. Check just the clicked plan before archiving its original bytes. */
    public void archiveNative(Schematic row) {
        Path path = localPath(row);
        read(files -> {
            StoredPaths.requireUnlinked(path);
            return SchematicInput.read(Files.readAllBytes(path), path);
        }, input -> {
            Schematic fresh = host.decode(input);
            if (fresh == null || !GameSchematics.samePreview(row, fresh)) {
                Vars.ui.showInfo(t("The file no longer matches the preview.", "文件与预览不符。"));
                return;
            }
            archive(input, () -> {});
        });
    }

    public void archive(SchematicInput input, Runnable done) {
        ArchiveMode mode = archiveMode();
        write(files -> files.archive(List.of(input), root, mode), () -> {
            done.run();
            Vars.ui.showInfoFade(t("Archived. Ctrl+Z to undo.", "已归档，按 Ctrl+Z 撤销。"));
        });
    }

    public void undo(Runnable done) { Management.undo(this, done); }

    public void save(SchematicInput original, byte[] bytes, String name, boolean copy, Consumer<SchematicInput> done) {
        save(original, bytes, name, copy, done, null);
    }

    public void save(SchematicInput original, byte[] bytes, String name, boolean copy, Consumer<SchematicInput> done,
                     Runnable conflict) {
        boolean create = copy || original == null;
        save(create ? null : original, files -> create ? files.save(SchematicInput.read(bytes, null), root, name)
            : files.edit(original, bytes), done, conflict);
    }

    public void saveLabels(SchematicInput original, String labels, Consumer<SchematicInput> done, Runnable conflict) {
        save(original, files -> files.updateLabels(original, labels), done, conflict);
    }

    private void save(SchematicInput original, StoreTask<Change> task, Consumer<SchematicInput> done, Runnable conflict) {
        mutate(task,
            change -> done.accept(change.changed().isEmpty() ? original : current.files().get(change.changed().getFirst())),
            failure -> {
                if (original != null && conflict != null) {
                    SchematicInput actual = original.source().map(current.files()::get).orElse(null);
                    if (actual == null || !Arrays.equals(actual.sourceBytes(), original.sourceBytes())) {
                        conflict.run();
                        return;
                    }
                }
                error(failure);
                done.accept(null);
            });
    }

    public <T> void async(Callable<T> work, Consumer<T> done, Consumer<Throwable> failed) {
        submit(workers, work, done, failed);
    }

    private <T> void submit(Executor executor, Callable<T> work, Consumer<T> done, Consumer<Throwable> failed) {
        executor.execute(() -> {
            try {
                T value = work.call();
                Core.app.post(() -> { if (!closed) done.accept(value); });
            } catch (Exception e) {
                Core.app.post(() -> { if (!closed) failed.accept(e); });
            }
        });
    }

    public void error(Throwable error) {
        Log.err(error);
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        if (error instanceof java.nio.file.AtomicMoveNotSupportedException) {
            message = t("This drive cannot safely replace the original. Save a copy.",
                "此磁盘不支持安全替换原文件，请另存为。") + "\n" + message;
        }
        Vars.ui.showInfo(message.replace("[", "[["));
    }

    @Override public void close() {
        closed = true;
        disk.shutdown();
        workers.shutdownNow();
        work.close();
        reviews.clear();
        listeners.clear();
    }
}
