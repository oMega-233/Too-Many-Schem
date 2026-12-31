package io.github.schematiclibrary.compare;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import static io.github.schematiclibrary.RuntimeSupport.threads;

/** Independent per-file or per-group work. Only the coordinator publishes results in input order. */
public final class OrderedWork implements AutoCloseable {
    public static final OrderedWork SERIAL = new OrderedWork(1);
    private final int lanes;
    private final ThreadPoolExecutor pool;

    public OrderedWork(int lanes) {
        this.lanes = lanes;
        if (lanes == 1) {
            pool = null;
        } else {
            pool = new ThreadPoolExecutor(lanes, lanes, 15, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                threads("schematic-compare", Thread.MIN_PRIORITY));
            pool.allowCoreThreadTimeOut(true);
        }
    }

    /** The caller runs outside the pool. Cancellation stops new claims and returns the completed prefix. */
    public <T> List<T> map(int size, BooleanSupplier cancelled, IntConsumer progress, IntFunction<T> compute) {
        if (pool == null || size < 32) {
            var results = new ArrayList<T>(size);
            for (int i = 0; i < size && !cancelled.getAsBoolean(); i++) {
                results.add(compute.apply(i));
                progress.accept(i + 1);
            }
            return results;
        }

        var results = new ArrayList<T>(Collections.nCopies(size, null));
        var next = new AtomicInteger();
        class Lane implements Callable<Void> {
            int completed;

            @Override public Void call() {
                while (!cancelled.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                    int i = next.getAndIncrement();
                    if (i >= size) break;
                    T value = compute.apply(i);
                    synchronized (this) {
                        results.set(i, value);
                        progress.accept(++completed);
                    }
                }
                return null;
            }
        }
        var lane = new Lane();
        try {
            for (var future : pool.invokeAll(Collections.nCopies(lanes, lane))) future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            if (e.getCause() instanceof Error cause) throw cause;
            throw new CompletionException(e.getCause());
        }
        return results.subList(0, lane.completed);
    }

    @Override public void close() {
        if (pool != null) pool.shutdown();
    }
}
