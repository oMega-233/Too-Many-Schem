package io.github.schematiclibrary.mod.manage;

import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.mod.manage.ReviewSession.*;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;

/** Read-only comparison of two library copies. Emit timings and ordered results independently of random revision IDs. */
public final class ReviewBenchmark {
    private final MessageDigest digest = MessageDigest.getInstance("SHA-256");
    private final ReviewSession session;
    private final Path root;

    public static void main(String[] args) throws Exception {
        try (var work = new OrderedWork(Integer.parseInt(args[2]))) {
            var session = new ReviewSession(BlockCatalog.loadDefault(), work);
            new ReviewBenchmark(session, Path.of(args[0]).toAbsolutePath()).run(Path.of(args[1]).toAbsolutePath());
        }
    }

    private ReviewBenchmark(ReviewSession session, Path root) throws Exception {
        this.session = session;
        this.root = root;
    }

    private void run(Path copy) throws Exception {
        System.out.println("case\tms\tinputs\trows\tissues\tidentical\tconflicts\tsha256");
        long start = System.nanoTime();
        var target = session.load(new Source(root), new Job());
        System.out.printf(Locale.ROOT, "read\t%.2f\t%d\t0\t0\t0\t0\t-%n", (System.nanoTime() - start)/1e6,
            target.files().size());
        var incoming = session.load(new Source(copy), new Job());
        compare("exact", target, null, null, 0);
        compare("cached", target, null, null, 0);
        compare("near20", target, null, null, 20);
        compare("reopen", new Source(root), null, null, 0);
        compare("clipboard", target, null, incoming.files().getFirst(), 20);
        compare("merge", target, incoming, null, 0);
        compare("merge-repeat", target, incoming, null, 0);
        var left = new ArrayList<SchematicInput>();
        var right = new ArrayList<SchematicInput>();
        for (int i = 0; i < target.files().size(); i += 2) left.add(target.files().get(i));
        for (int i = 1; i < incoming.files().size(); i += 2) right.add(incoming.files().get(i));
        compare("merge-split", new Source(root, left), new Source(copy, right), null, 20);
    }

    private void compare(String label, Source original, Source incoming, SchematicInput clipboard, int limit)
        throws Exception {
        long start = System.nanoTime();
        Report report = session.run(new Job(), original, incoming, clipboard, Rules.defaults(), limit);
        double milliseconds = (System.nanoTime() - start) / 1e6;
        if (!report.complete()) throw new AssertionError("Incomplete comparison");
        for (var issue : report.issues()) add(path(issue.input()), issue.status(), issue.details());
        for (var row : report.rows()) {
            add(row.extra());
            for (var side : row.left()) add("L", path(side.file()), side.transform());
            for (var side : row.right()) add("R", path(side.file()), side.transform());
        }
        var plan = report.plan();
        if (plan != null) {
            for (var same : plan.identical()) add("same", path(same));
            for (var pair : plan.pending()) add("pair", path(pair.original()), pair.originalTransform(),
                path(pair.incoming()), pair.incomingTransform(), pair.extraBuildings());
            for (var file : plan.keepAllExactOriginals().additions()) add("add", path(file));
        }
        System.out.printf(Locale.ROOT, "%s\t%.2f\t%d\t%d\t%d\t%d\t%d\t%s%n", label, milliseconds,
            report.target().files().size(), report.rows().size(), report.issues().size(),
            plan == null ? 0 : plan.identical().size(), plan == null ? 0 : plan.pending().size(),
            HexFormat.of().formatHex(digest.digest()));
    }

    private Path path(SchematicInput input) { return root.relativize(input.source().orElseThrow()); }

    private void add(Object... fields) {
        for (var field : fields) {
            digest.update(field.toString().getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
        }
    }
}
