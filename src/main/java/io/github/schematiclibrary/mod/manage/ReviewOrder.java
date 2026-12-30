package io.github.schematiclibrary.mod.manage;

import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.mod.manage.ReviewSession.Job;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.mod.manage.ReviewSession.RowKey;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import io.github.schematiclibrary.mod.manage.ReviewSession.Stage;
import io.github.schematiclibrary.schematic.BlockCatalog;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Rank the initially displayed pair. Never change group membership or the default survivor. */
final class ReviewOrder {
    private final BlockCatalog catalog;
    private final OrderedWork work;
    private final Job job;
    private final Map<Side, Map<String, Integer>> aligned = new ConcurrentHashMap<>();
    private final Map<RowKey, Integer> ignoredCounts = new HashMap<>();

    ReviewOrder(BlockCatalog catalog, OrderedWork work, Job job) {
        this.catalog = catalog;
        this.work = work;
        this.job = job;
    }

    // Merge choices rebuild the visible rows, preserving their keys.
    Map<RowKey, Integer> ignoredCounts() { return Map.copyOf(ignoredCounts); }

    private record Score(RowKey key, int ignored, int extra, int metadata) {
        boolean near() { return extra > 0; }
    }

    private static final Comparator<Score> priority = Comparator.comparing(Score::near)
        .thenComparingInt(Score::ignored).thenComparingInt(Score::extra).thenComparingInt(Score::metadata);

    <T> Comparator<T> comparator(List<T> items, Function<T, Row> preview) {
        if (items.isEmpty() || job.cancelled) return (a, b) -> 0;
        job.start(Stage.RESULTS, items.size());
        var scores = work.map(items.size(), () -> job.cancelled, job::completed, i -> {
            Row row = preview.apply(items.get(i));
            Side left = row.left().getFirst(), right = row.right().get(row.defaultRight());
            int ignored = markers(left, right) - row.extra();
            return new Score(row.key(), ignored, row.extra(), ProjectionBuilder.metadataDifferences(left.file(), right.file()));
        });
        if (job.cancelled) return (a, b) -> 0;
        // Avoid hashing group members and long canonical keys on every comparison.
        var byItem = new IdentityHashMap<T, Score>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Score score = scores.get(i);
            byItem.put(items.get(i), score);
            if (score.ignored() > 0) ignoredCounts.put(score.key(), score.ignored());
        }
        return Comparator.comparing(byItem::get, priority);
    }

    // Count the same unmatched buildings as the two red overlays, without allocating marker sets.
    private int markers(Side left, Side right) {
        var a = keys(left);
        var b = keys(right);
        int count = a.size() + b.size();
        for (var key : a.keySet()) if (b.containsKey(key)) count -= 2;
        return count;
    }

    private Map<String, Integer> keys(Side side) {
        return aligned.computeIfAbsent(side, s -> ProjectionBuilder.alignedKeys(s.file(), catalog, s.transform()));
    }
}
