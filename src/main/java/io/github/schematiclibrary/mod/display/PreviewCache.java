package io.github.schematiclibrary.mod.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.display.DisplayLayout;
import io.github.schematiclibrary.display.DisplayPreview;
import io.github.schematiclibrary.display.LogicDisplayPreview;
import io.github.schematiclibrary.display.DisplayStills;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;
import static io.github.schematiclibrary.RuntimeSupport.threads;

/**
 * Render-thread cache by immutable input revision. Only individual tasks run off-thread.
 * Requests are pulled by visible actors, so a late result never posts into a closed dialog.
 */
final class PreviewCache {
    private static final int MAX_BYTES = (Vars.mobile ? 4 : 16) * 1024 * 1024, MAX_ENTRIES = 256;
    private static final Map<Object, Task<Still>> pending = new HashMap<>();
    private static final DisplayStills files = diskCache();
    private static final LinkedHashMap<Object, Entry> ready = new LinkedHashMap<>(64, .75f, true);
    private static int bytes;
    private static long sequence;
    // Priority ordering cannot preempt a raster already running. A second slot lets a
    // visible detail or a short card make progress alongside one expensive drawing.
    static final int WORKERS = Vars.mobile || Runtime.getRuntime().availableProcessors() <= 4 ? 1 : 2;
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(WORKERS, WORKERS, 20, TimeUnit.SECONDS,
        new PriorityBlockingQueue<>(), threads("schematic-display", Thread.MIN_PRIORITY));

    static { worker.allowCoreThreadTimeOut(true); }

    private static DisplayStills diskCache() {
        if (Vars.dataDirectory == null || Vars.mods == null) return null;
        var mod = Vars.mods.getMod("schematic-library");
        if (mod == null) return null;
        return new DisplayStills(Vars.dataDirectory.file().toPath().resolve("cache/schematic-library"), mod.meta.version);
    }

    private static final class Entry {
        final Still still;
        int users;
        Entry(Still still) { this.still = still; }
    }

    record Still(DisplayPreview preview, List<ScreenGeometry> geometry, ScreenTextures textures) {
        static Still evaluate(MschSchematic source) {
            return prepare(source, LogicDisplayPreview.evaluate(source));
        }

        static Still prepare(MschSchematic source, DisplayPreview preview) {
            List<ScreenGeometry> geometry = preview.frames().isEmpty() ? List.of() :
                DisplayLayout.build(source).stream().map(screen -> ScreenGeometry.build(source, screen)).collect(immutableList());
            return new Still(preview, geometry, new ScreenTextures());
        }

        DisplayPreview.Frame frame() { return preview.frames().isEmpty() ? null : preview.frames().get(0); }
        int bytes() { return frame() == null ? 0 : frame().bytes(); }
    }

    static final class Task<T> extends FutureTask<T> implements Comparable<Task<?>> {
        private final long order = ++sequence;
        private boolean priority;
        private int subscribers;

        Task(boolean priority, Callable<T> action) {
            super(action);
            this.priority = priority;
            worker.execute(this);
        }

        @Override public int compareTo(Task<?> other) {
            return priority == other.priority ? Long.compare(order, other.order) : priority ? -1 : 1;
        }

        // Called only after isDone() on the render thread.
        T result() throws ExecutionException {
            try {
                return get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(interrupted);
            }
        }

        void stop() {
            worker.remove(this);
            cancel(true);
        }
    }

    private final Object key;
    private final SchematicInput saved;
    private Task<Still> task;
    private Entry active;

    PreviewCache(SchematicInput input) {
        key = input == null ? new Object() : input.id();
        saved = input != null && input.source().isPresent() ? input : null;
    }

    static void rekey(String previous, String next) {
        if (ready.containsKey(next)) return;
        var entry = ready.remove(previous);
        if (entry != null) ready.put(next, entry);
    }

    boolean available() { return active != null || ready.containsKey(key); }

    private Still acquire(Entry entry) {
        active = entry;
        entry.users++;
        return entry.still;
    }

    Still poll(MschSchematic source, boolean priority, boolean oneShot) {
        if (active != null) return active.still;
        var entry = ready.get(key);
        if (entry != null) {
            task = null;
            return acquire(entry);
        }
        if (task == null || task.isCancelled()) {
            task = pending.get(key);
            if (task == null) {
                if (!priority && pending.size() >= 32) return null;
                task = new Task<>(priority, () -> saved == null || files == null ? Still.evaluate(source)
                    : Still.prepare(source, files.evaluate(saved)));
                pending.put(key, task);
            } else if (priority && !task.priority && worker.remove(task)) {
                task.priority = true;
                worker.execute(task);
            }
            task.subscribers++;
        }
        if (!task.isDone()) return null;
        Still still;
        try {
            still = task.result();
        } catch (ExecutionException failure) {
            Throwable error = failure.getCause();
            var failed = new DisplayPreview(DisplayPreview.Status.UNSUPPORTED, List.of(),
                List.of(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
            still = new Still(failed, List.of(), new ScreenTextures());
        }
        pending.remove(key, task);
        task = null;
        if (oneShot) return still;
        entry = new Entry(still);
        ready.put(key, entry);
        bytes += still.bytes();
        acquire(entry);
        trim();
        return still;
    }

    // A screen in use must not flicker between eviction and re-evaluation when several
    // large images are visible together. Reclaim its slot as soon as it leaves the scene.
    private static void trim() {
        var entries = ready.values().iterator();
        while ((bytes > MAX_BYTES || ready.size() > MAX_ENTRIES) && entries.hasNext()) {
            var entry = entries.next();
            if (entry.users != 0) continue;
            entries.remove();
            bytes -= entry.still.bytes();
            entry.still.textures.dispose();
        }
    }

    void detach() {
        if (active != null) {
            active.users--;
            active = null;
            trim();
        }
        if (task != null && --task.subscribers == 0 && pending.remove(key, task)) task.stop();
        task = null;
    }

    static void clear() {
        pending.values().forEach(Task::stop);
        pending.clear();
        ready.values().forEach(entry -> entry.still.textures.dispose());
        ready.clear();
        bytes = 0;
    }
}
