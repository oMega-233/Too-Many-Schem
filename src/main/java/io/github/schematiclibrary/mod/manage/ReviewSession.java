package io.github.schematiclibrary.mod.manage;

import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.Prepared;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.SearchOptions;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.merge.MergePlan;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.LibraryFiles;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Worker-owned comparison state. UI requests carry immutable snapshots, never live game objects. */
public final class ReviewSession {
    record Source(Path root, List<SchematicInput> files) {
        Source(Path root) { this(root, null); }
    }

    synchronized Source load(Source source, Job job) throws IOException {
        if (source.files != null) return source;
        job.start(Stage.SCANNING, 0);
        var paths = LibraryFiles.discover(source.root, () -> !job.cancelled);
        job.start(Stage.READING, paths.size());
        var inputs = work.map(paths.size(), () -> job.cancelled, job::completed, i -> {
            var path = paths.get(i);
            return SchematicInput.read(path, external.get(path));
        });
        return new Source(source.root, List.copyOf(inputs));
    }

    enum Stage { UNPACKING, SCANNING, READING, IDENTITY, PREPARING, EXACT, NEAR, RESULTS }

    record Progress(Stage stage, int completed, int total) {
        float fraction() { return total == 0 ? 0f : (float)completed / total; }
    }

    static final class Job implements MatchIndex.Progress {
        volatile boolean cancelled;
        volatile Progress progress = new Progress(Stage.SCANNING, 0, 0);

        void start(Stage stage, int total) { progress = new Progress(stage, 0, total); }
        void completed(int count) {
            var p = progress;
            progress = new Progress(p.stage, count, p.total);
        }

        @Override public void update(MatchIndex.Phase phase, int completed, int total) {
            progress = new Progress(phase == MatchIndex.Phase.EXACT ? Stage.EXACT : Stage.NEAR, completed, total);
        }
    }

    record Issue(SchematicInput input, ProjectionBuilder.Status status, List<ProjectionBuilder.Issue> details) {}

    record Side(SchematicInput file, Transform transform, Prepared prepared) {
        static Side single(SchematicInput input) {
            return new Side(input, new Transform(0, false), null);
        }

        String identity() { return file.source().map(Path::toString).orElse(file.id()); }
    }

    // Group keys identify a comparison row, never a file to archive. Merge rows are individual file pairs.
    record RowKey(String left, String right) {}

    /** Exact local groups share the same member list. Near rows keep independent alternatives. */
    record Row(List<Side> left, List<Side> right, int extra, RowKey key, boolean group) {
        static Row group(List<Side> members, RowKey key) {
            return new Row(members, members, 0, key, true);
        }

        static Row pair(List<Side> left, List<Side> right, int extra, RowKey key) {
            return new Row(left, right, extra, key, false);
        }

        int defaultRight() { return group() ? 1 : 0; }

        static Row conflict(MergePlan.Conflict pair) {
            var original = new Side(pair.original(), pair.originalTransform(), pair.originalMember().input());
            var incoming = new Side(pair.incoming(), pair.incomingTransform(), pair.incomingMember().input());
            return Row.pair(List.of(original), List.of(incoming), pair.extraBuildings(),
                new RowKey(original.identity(), incoming.identity()));
        }

        static Row single(SchematicInput file) {
            return new Row(List.of(Side.single(file)), List.of(), 0, new RowKey(file.id(), null), false);
        }
    }

    record Report(Source target, Source incoming, List<Row> rows, List<Issue> issues,
                  MergePlan plan, Map<RowKey, Integer> ignoredCounts, boolean complete) {
        int ignored(Row row) { return ignoredCounts.getOrDefault(row.key(), 0); }

        // The selected roots never overlap. In clipboard and local comparisons both sides use the target.
        boolean isIncoming(SchematicInput file) {
            return incoming != null && file.source().orElseThrow().startsWith(incoming.root);
        }

        String relativePath(SchematicInput file) {
            return Library.relativePath(isIncoming(file) ? incoming.root : target.root, file);
        }

        /** Search and review skips cannot change the scope of a confirmed bulk operation. */
        List<SchematicInput> archiveExceptRight(Row active, int right) {
            if (!complete || plan != null) throw new IllegalStateException("Incomplete or non-local comparison");
            var files = new ArrayList<SchematicInput>();
            for (Row row : rows) {
                if (!row.group()) continue;
                int retained = row == active ? right : row.defaultRight();
                for (int i = 0; i < row.left.size(); i++) {
                    if (i != retained) files.add(row.left.get(i).file);
                }
            }
            return List.copyOf(files);
        }
    }

    private final BlockCatalog catalog;
    private final OrderedWork work;
    private final MatchIndex matcher;
    private final MergePlan.Identities identities = new MergePlan.Identities();
    private final Map<Path, SchematicInput> external = new HashMap<>();
    private final Map<String, ProjectionBuilder.Result> projections = new HashMap<>();
    private Rules rules;

    ReviewSession(BlockCatalog catalog) { this(catalog, OrderedWork.SERIAL); }

    public ReviewSession(BlockCatalog catalog, OrderedWork work) {
        this.catalog = catalog;
        this.work = work;
        matcher = new MatchIndex(work);
    }

    synchronized Report run(Job job, Source target, Source incoming, SchematicInput clipboard,
                            Rules profile, int allowance) throws IOException {
        if (incoming != null && LibraryFiles.rootsOverlap(target.root, incoming.root))
            throw new IOException("Overlapping schematic libraries");
        target = load(target, job);
        if (incoming != null) incoming = load(incoming, job);
        external.clear();
        for (var file : target.files) file.source().ifPresent(path -> external.put(path, file));
        if (incoming != null) for (var file : incoming.files) file.source().ifPresent(path -> external.put(path, file));
        if (!profile.equals(rules)) {
            rules = profile;
            projections.clear();
        }
        MergePlan plan = null;
        if (incoming != null) {
            job.start(Stage.IDENTITY, target.files.size() + incoming.files.size());
            plan = identities.plan(incoming.root, target.files, incoming.files, work, () -> job.cancelled, job::completed);
        }
        var candidates = plan == null ? List.<SchematicInput>of() : plan.incoming();
        var files = new HashMap<String, SchematicInput>();
        var issues = new ArrayList<Issue>();
        job.start(Stage.PREPARING, target.files.size() + (clipboard == null ? candidates.size() : 1));
        var original = prepare(job, target.files, files, issues);
        var added = prepare(job, clipboard == null ? candidates : List.of(clipboard), files, issues);
        projections.keySet().retainAll(files.keySet());

        var options = new SearchOptions(allowance);
        var result = clipboard != null && added.isEmpty() ? new MatchIndex.Result(List.of(), List.of(), true)
            : matcher.search(original, plan == null ? null : added, clipboard == null ? null : added.get(0),
                options, () -> job.cancelled, job);
        job.start(Stage.RESULTS, 0);
        var order = new ReviewOrder(catalog, work, job);
        var rows = new ArrayList<Row>();
        if (plan != null) {
            plan = plan.compared(result);
            plan = plan.inReviewOrder(order.comparator(plan.pending(), Row::conflict));
        } else {
            for (var group : result.exactGroups()) {
                var members = sides(group, files, MatchIndex.Member::toCanonical);
                var key = new RowKey(group.key(), null);
                if (clipboard == null) rows.add(Row.group(members, key));
                else clipboardRows(rows, members.get(0), members.subList(1, members.size()), 0);
            }
            for (var near : result.near()) {
                var small = sides(near.smaller(), files, near::alignSmaller);
                var large = sides(near.larger(), files, MatchIndex.Member::toCanonical);
                var key = new RowKey(near.smaller().key(), near.larger().key());
                if (clipboard == null) rows.add(Row.pair(small, large, near.additionalBlocks(), key));
                else if (small.get(0).file == clipboard)
                    clipboardRows(rows, small.get(0), large, near.additionalBlocks());
                else clipboardRows(rows, large.get(0), small, near.additionalBlocks());
            }
            rows.sort(order.comparator(rows, Function.identity()));
            if (clipboard != null && rows.isEmpty()) rows.add(Row.single(clipboard));
        }
        return new Report(target, incoming, List.copyOf(rows), List.copyOf(issues), plan,
            order.ignoredCounts(), result.complete() && !job.cancelled);
    }

    /** The temporary schematic stays on the left. Each library candidate gets its own selectable row. */
    private static void clipboardRows(List<Row> rows, Side pasted, List<Side> candidates, int extra) {
        for (Side candidate : candidates) {
            rows.add(Row.pair(List.of(pasted), List.of(candidate), extra, new RowKey(pasted.identity(), candidate.identity())));
        }
    }

    private List<Prepared> prepare(Job job, List<SchematicInput> inputs,
                                   Map<String, SchematicInput> files, List<Issue> issues) {
        var prepared = new ArrayList<Prepared>();
        int offset = job.progress.completed;
        var prepare = inputs.stream().allMatch(input -> projections.containsKey(input.id())) ? OrderedWork.SERIAL : work;
        var results = prepare.map(inputs.size(), () -> job.cancelled, n -> job.completed(offset + n), i -> {
            var input = inputs.get(i);
            var cached = projections.get(input.id());
            return cached == null ? ProjectionBuilder.prepare(input, catalog, rules) : cached;
        });
        for (int i = 0; i < results.size(); i++) {
            var input = inputs.get(i);
            var projection = results.get(i);
            files.put(input.id(), input);
            projections.put(input.id(), projection);
            if (projection.status() == ProjectionBuilder.Status.OK) prepared.add(projection.prepared());
            else issues.add(new Issue(input, projection.status(), projection.issues()));
        }
        return prepared;
    }

    private static List<Side> sides(MatchIndex.Group group, Map<String, SchematicInput> files,
                                    Function<MatchIndex.Member, Transform> alignment) {
        return group.members().stream().map(member -> new Side(files.get(member.input().id()),
            alignment.apply(member), member.input())).collect(immutableList());
    }
}
