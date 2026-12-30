package io.github.schematiclibrary.mod.manage;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.merge.MergePlan.Decision;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.ProjectionBuilder;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.mod.manage.MergeReview.Tab;
import io.github.schematiclibrary.mod.manage.ReviewSession.Job;
import io.github.schematiclibrary.mod.manage.ReviewSession.Source;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.mindustrysim.MschSchematic.tile;
import static org.junit.jupiter.api.Assertions.*;

class ReviewSessionTest {
    @TempDir Path root;
    private static final BlockCatalog catalog = BlockCatalog.loadDefault();
    private final ReviewSession session = new ReviewSession(catalog);

    private SchematicInput file(String name, MschSchematic.Tile... tiles) throws IOException {
        Path path = root.resolve(name + ".msch");
        var schematic = MschSchematic.create(9, 9, Map.of("name", name), List.of(tiles));
        Files.write(path, MschSchematic.write(schematic));
        return SchematicInput.read(path);
    }

    private SchematicInput wall(String name, int x) throws IOException {
        return file(name, tile("copper-wall", x, 1, null, 0, 0));
    }

    @Test void ignoredDifferencesOrderGroupsWithoutChangingMembersOrBulkKeep() throws Exception {
        var battery = tile("battery", 6, 1, null, 0, 0);
        var a = wall("a", 1);
        var b = file("b", tile("copper-wall", 1, 1, null, 0, 0), battery);
        var c = wall("c", 3);
        var d = file("d", tile("titanium-wall", 2, 2, null, 0, 0));
        var e = file("e", tile("titanium-wall", 3, 2, null, 0, 0));
        var report = session.run(new Job(), new Source(root, List.of(a, b, c, d, e)), null, null, Rules.defaults(), 0);
        assertEquals(List.of(d, a), report.rows().stream().map(row -> row.left().getFirst().file()).toList());
        assertEquals(List.of(a, b, c), report.rows().getLast().left().stream().map(ReviewSession.Side::file).toList());
        assertEquals(List.of(0, 1), report.rows().stream().map(report::ignored).toList());
        assertEquals(List.of(d, a, c), report.archiveExceptRight(null, 0));
    }

    @Test void singleMatchStillCountsIgnoredDifferences() throws Exception {
        var a = wall("a", 1);
        var b = file("b", tile("copper-wall", 1, 1, null, 0, 0), tile("battery", 2, 1, null, 0, 0));
        var report = session.run(new Job(), new Source(root, List.of(a, b)), null, null, Rules.defaults(), 0);
        assertEquals(1, report.ignored(report.rows().getFirst()));
    }

    @Test void clipboardRanksFullConfigurationsAndSubtractsParticipatingExtras() throws Exception {
        var base = tile("router", 1, 1, null, 0, 0);
        var belt = tile("conveyor", 2, 1, null, 0, 0);
        var flipped = tile("conveyor", 2, 1, null, 0, 2);
        var wall = tile("copper-wall", 4, 1, null, 0, 0);
        var power = tile("power-node", 6, 1, null, 0, 0);
        var a = file("a", base, flipped);
        var b = file("b", base, belt, power);
        var c = file("c", base, belt);
        var d = file("d", base, belt, wall, power);
        var e = file("e", base, belt, wall, tile("copper-wall", 5, 1, null, 0, 0));
        var f = file("f", base, belt);
        var pasted = SchematicInput.read(c.rawBytes(), null);
        var source = new Source(root, List.of(a, b, f, c, d, e));
        var report = session.run(new Job(), source, null, pasted, Rules.defaults(), 2);
        var rows = report.rows();
        assertEquals(List.of(0, 0, 1, 2, 0, 1), rows.stream().map(report::ignored).toList());
        assertEquals(List.of(c, f, b, a, e, d), rows.stream().map(row -> row.right().getFirst().file()).toList());
        assertEquals(List.of(0, 0, 0, 0, 2, 1), rows.stream().map(ReviewSession.Row::extra).toList());
    }

    @Test void mergeReviewKeepsDifferenceOrderThroughDecisionAndUndo() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var a = wall("old/a", 1);
        var base = tile("copper-wall", 1, 1, null, 0, 0);
        var battery = tile("battery", 2, 1, null, 0, 0);
        var b = file("incoming/b", base, battery, tile("battery", 3, 1, null, 0, 0));
        var c = file("incoming/c", base, battery);
        var report = session.run(new Job(), new Source(old), new Source(incoming), null, Rules.defaults(), 0);
        var plan = report.plan();
        var review = new MergeReview(null, () -> {});
        review.load(plan);
        assertEquals(c.source(), review.pending().getFirst().right().getFirst().file().source());
        assertEquals(List.of(b.source(), c.source()), plan.additions().stream().map(SchematicInput::source).toList());
        review.choose(review.pending().getFirst().right().getFirst().file(), Decision.EXCLUDE);
        assertEquals(b.source(), review.pending().getFirst().right().getFirst().file().source());
        review.undo();
        assertEquals(List.of(1, 2), review.pending().stream().map(report::ignored).toList());
        assertEquals(c.source(), review.pending().getFirst().right().getFirst().file().source());
        assertEquals(a.source(), review.pending().getFirst().left().getFirst().file().source());
    }

    @Test void preparedReusedAcrossAllowanceAndAllMembersAlign() throws Exception {
        var a = file("a", tile("silicon-smelter", 1, 1, null, 0, 0), tile("conveyor", 4, 1, null, 0, 0));
        var b = file("b", tile("silicon-smelter", 3, 1, null, 0, 0), tile("conveyor", 4, 4, null, 0, 1));
        var c = file("c", tile("silicon-smelter", 1, 1, null, 0, 0), tile("conveyor", 4, 1, null, 0, 0),
            tile("copper-wall", 5, 1, null, 0, 0));
        var source = new Source(root, List.of(a, b, c));
        var exact = session.run(new Job(), source, null, null, Rules.defaults(), 0);
        var all = session.run(new Job(), source, null, null, Rules.defaults(), 1);
        assertEquals(1, exact.rows().size());
        assertEquals(2, all.rows().size());
        var near = all.rows().getLast();
        assertSame(exact.rows().getFirst().left().getFirst().prepared(), near.left().getFirst().prepared());
        for (var member : near.left()) {
            var unmatched = ReviewCanvas.centers(near.right().getFirst());
            ReviewCanvas.centers(member).keySet().forEach(unmatched::remove);
            assertEquals(List.of(2), List.copyOf(unmatched.values()));
            var diff = DifferenceSummary.additions(near.right().getFirst(), member);
            assertEquals(1, diff.size());
            assertTrue(diff.getFirst().startsWith("copper-wall @ (5, 1) → ("));
        }
    }

    @Test void parallelReloadUsesBytesAndRulesBeforeReusingPreparedData() throws Exception {
        for (int i = 0; i < 65; i++) wall("wall" + i, 1);
        try (var work = new OrderedWork(3)) {
            var shared = new ReviewSession(catalog, work);
            var first = shared.run(new Job(), new Source(root), null, null, Rules.defaults(), 1);
            var firstMember = first.rows().getFirst().left().getFirst();
            Path last = root.resolve("wall9.msch");
            var timestamp = Files.getLastModifiedTime(last);
            wall("wall9", 2);
            Files.setLastModifiedTime(last, timestamp);
            var reopened = shared.run(new Job(), new Source(root), null, null, Rules.defaults(), 0);
            var members = reopened.rows().getFirst().left();
            assertEquals(65, members.size());
            assertSame(firstMember.prepared(), members.getFirst().prepared());
            assertNotSame(first.rows().getFirst().left().getLast().prepared(), members.getLast().prepared());
            assertEquals(last, members.getLast().file().source().orElseThrow());
            var named = new Rules(true, false, false, false, false, false, Rules.InformationMode.IGNORE_CONTENT,
                false, false, false);
            assertTrue(shared.run(new Job(), new Source(root), null, null, named, 0).rows().isEmpty());
        }
    }

    @Test void bulkKeepsSelectedRightAndSecondElsewhereRegardlessOfSearch() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = wall("gamma", 3);
        var d = file("d", tile("titanium-wall", 2, 2, null, 0, 0));
        var e = file("e", tile("titanium-wall", 3, 2, null, 0, 0));
        var near = file("extra", tile("titanium-wall", 3, 2, null, 0, 0), tile("copper-wall", 4, 2, null, 0, 0));
        var report = session.run(new Job(), new Source(root, List.of(a, b, c, d, e, near)),
            null, null, Rules.defaults(), 1);
        var list = new ResultList();
        list.replace(report.rows());
        list.select(1);
        list.loading();
        assertNull(list.current());
        list.replace(report.rows());
        assertEquals(1, list.selected());
        list.search("GAMMA");
        assertSame(b, list.side(false).file());
        list.member(true, 0);
        list.member(false, 0);
        assertSame(a, list.side(false).file());
        assertSame(b, list.side(true).file());
        list.member(false, 2);
        assertEquals(List.of(a, b, d), report.archiveExceptRight(list.current(), list.right()));
        list.skip();
        assertEquals(1, list.visible().size());
        assertEquals(1, list.current().extra());
        assertEquals(List.of(a, c, d), report.archiveExceptRight(null, 0));
    }

    @Test void clipboardComparisonNeverPairsLibraryMembersWithEachOther() throws Exception {
        var a = wall("a", 1);
        var b = wall("b", 2);
        var c = file("c", tile("copper-wall", 3, 2, null, 0, 0), tile("copper-wall", 4, 2, null, 0, 0));
        var pasted = SchematicInput.read(a.rawBytes(), null);
        var source = new Source(root, List.of(a, b, c));
        var result = session.run(new Job(), source, null, pasted, Rules.defaults(), 1);
        assertEquals(List.of(a, b, c), result.rows().stream().map(row -> row.right().getFirst().file()).toList());
        assertEquals(List.of(0, 0, 1), result.rows().stream().map(ReviewSession.Row::extra).toList());
        for (var row : result.rows()) {
            assertSame(pasted, row.left().getFirst().file());
            assertEquals(1, row.right().size());
        }
        var reversed = SchematicInput.read(c.rawBytes(), null);
        var smaller = session.run(new Job(), source, null, reversed, Rules.defaults(), 1).rows();
        assertEquals(List.of(c, a, b), smaller.stream().map(row -> row.right().getFirst().file()).toList());
        assertTrue(smaller.stream().allMatch(row -> row.left().getFirst().file() == reversed));
        var alone = session.run(new Job(), new Source(root, List.of(c)), null, pasted, Rules.defaults(), 0);
        assertTrue(alone.rows().getFirst().right().isEmpty());
        assertSame(pasted, alone.rows().getFirst().left().getFirst().file());
    }

    @Test void loadingDistinguishesUnreadableEmptyAndUnsupportedAndPreventsPartialBulk() throws Exception {
        file("empty", tile("power-node", 2, 2, null, 0, 0));
        file("unknown", tile("invalid-mod-building", 2, 2, null, 0, 0));
        Files.writeString(root.resolve("broken.txt"), "bad-data");
        var report = session.run(new Job(), new Source(root), null, null, Rules.defaults(), 0);
        assertTrue(report.complete());
        assertEquals(3, report.issues().size());
        assertEquals(1, report.issues().stream().filter(i -> !i.input().structurallyReadable()).count());
        assertEquals(1, report.issues().stream().filter(i -> i.status() == ProjectionBuilder.Status.EMPTY).count());
        var cancelled = new Job();
        cancelled.cancelled = true;
        var partial = session.run(cancelled, report.target(), null, null, Rules.defaults(), 0);
        assertFalse(partial.complete());
        assertThrows(IllegalStateException.class, () -> partial.archiveExceptRight(null, 0));
    }

    @Test void onlyRotatableFacingCanBeComparedAndItDefaultsToIgnored() throws Exception {
        var first = file("first", tile("router", 0, 0, null, 0, 0), tile("conveyor", 1, 0, null, 0, 0));
        var fixed = file("fixed", tile("router", 0, 0, null, 0, 2), tile("conveyor", 1, 0, null, 0, 0));
        var reversed = file("reversed", tile("router", 0, 0, null, 0, 2), tile("conveyor", 1, 0, null, 0, 2));
        var source = new Source(root, List.of(first, fixed, reversed));
        var defaults = session.run(new Job(), source, null, null, Rules.defaults(), 0);
        assertEquals(3, defaults.rows().getFirst().left().size());
        var strict = new Rules(false, false, false, false, false, false, Rules.InformationMode.KEEP,
            false, true, false);
        var checked = session.run(new Job(), source, null, null, strict, 0);
        assertEquals(List.of(first, fixed), checked.rows().getFirst().left().stream()
            .map(ReviewSession.Side::file).toList());
    }

    @Test void relativePathsUseTheSelectedRootsForMergeLocalAndClipboardResults() throws Exception {
        var original = Files.createDirectory(root.resolve("original"));
        var incoming = Files.createDirectory(root.resolve("other"));
        Files.createDirectories(original.resolve("[red]"));
        Files.createDirectories(incoming.resolve("供电"));
        var a = wall("original/[red]/驱动（组）", 1);
        var b = wall("other/供电/驱动（组）", 2);

        var merge = session.run(new Job(), new Source(original), new Source(incoming), null, Rules.defaults(), 0);
        var pair = merge.plan().pending().getFirst();
        assertEquals(Path.of("[[red]", "驱动（组）.msch").toString(), merge.relativePath(pair.original()));
        assertEquals(Path.of("供电", "驱动（组）.msch").toString(), merge.relativePath(pair.incoming()));

        var combined = new Source(root, List.of(a, b));
        var local = session.run(new Job(), combined, null, null, Rules.defaults(), 0);
        assertEquals(Path.of("original", "[[red]", "驱动（组）.msch").toString(), local.relativePath(a));
        var pasted = SchematicInput.read(a.rawBytes(), null);
        var clipboard = session.run(new Job(), combined, null, pasted, Rules.defaults(), 0);
        assertEquals("", clipboard.relativePath(pasted));
        assertEquals(Path.of("other", "供电", "驱动（组）.msch").toString(), clipboard.relativePath(b));
    }

    @Test void filenamesNeverAffectComparisonOrMergeEvenWithMetadataEnabled() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var bytes = MschSchematic.write(MschSchematic.create(2, 2, Map.of("name", "质驱10布"),
            List.of(tile("copper-wall", 0, 0, null, 0, 0))));
        var first = SchematicInput.read(Files.write(old.resolve("10布（质驱）.msch"), bytes));
        var second = SchematicInput.read(Files.write(incoming.resolve("10布 质驱.msch"), bytes));
        var strict = new Rules(false, false, false, false, false, false, Rules.InformationMode.KEEP,
            false, false, false);
        var duplicates = session.run(new Job(), new Source(root, List.of(first, second)), null, null, strict, 0);
        assertEquals(1, duplicates.rows().size());
        var list = new ResultList();
        list.replace(duplicates.rows());
        list.search("10布 质驱");
        assertTrue(list.visible().isEmpty());
        list.search("质驱10布");
        assertEquals(1, list.visible().size());
        var merge = session.run(new Job(), new Source(old), new Source(incoming), null, strict, 0);
        assertEquals(1, merge.plan().identical().size());
        assertTrue(merge.plan().additions().isEmpty());
    }

    @Test void previewGroupsDescribeTheWholePlanAcrossChangesAndUndo() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var first = wall("old/first", 1);
        var second = wall("old/second", 2);
        var same = SchematicInput.read(Files.copy(first.source().orElseThrow(), incoming.resolve("same.msch")));
        var invalid = SchematicInput.read(Files.writeString(incoming.resolve("broken.msch"), "broken"));
        var add = wall("incoming/add", 3);
        var other = wall("incoming/other", 4);
        var plan = session.run(new Job(), new Source(old, List.of(first, second)),
            new Source(incoming, List.of(add, other, same, invalid)), null, Rules.defaults(), 0).plan();
        var review = new MergeReview(null, () -> {});
        review.load(plan);
        assertEquals(List.of(add, other), review.files(Tab.ADD));
        assertEquals(List.of(same), review.files(Tab.IDENTICAL));
        assertEquals(List.of(invalid), review.files(Tab.FAILED));
        assertEquals(4, review.pending().size());
        review.keepExactOriginals();
        assertEquals(List.of(add, other), review.files(Tab.EXCLUDE));
        assertFalse(review.canCommit());
        review.choose(other, Decision.ADD);
        assertEquals(List.of(add), review.files(Tab.EXCLUDE));
        assertEquals(List.of(other), review.files(Tab.ADD));
        assertTrue(review.files(Tab.ARCHIVE).isEmpty());
        review.undo();
        review.undo();
        var replacing = plan.withChoices(Map.of(add.id(), Decision.REPLACE, other.id(), Decision.REPLACE));
        assertEquals(List.of(first, second), replacing.replacements());
        assertEquals(List.of(add, other), replacing.additions());
        assertTrue(replacing.excluded().isEmpty());
        assertEquals(List.of(same), replacing.identical());
        assertEquals(List.of(invalid), replacing.unreadable());
        review.clear();
        for (var tab : Tab.values()) assertTrue(review.files(tab).isEmpty());
    }

    @Test void mergeIncludesUnmatchedAndUndoesChoicesWithoutTouchingFiles() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("new"));
        var a = wall("old/a", 1);
        var same = Files.copy(a.source().orElseThrow(), incoming.resolve("same.msch"));
        wall("new/b", 3);
        file("new/unmatched", tile("titanium-wall", 2, 2, null, 0, 0));
        var result = session.run(new Job(), new Source(old), new Source(incoming), null, Rules.defaults(), 0);
        assertEquals(1, result.plan().identical().size());
        assertEquals(2, result.plan().additions().size());
        var review = new MergeReview(null, () -> {});
        review.load(result.plan());
        assertEquals(1, review.pending().size());
        review.choose(review.pending().getFirst().right().getFirst().file(), Decision.REPLACE);
        assertTrue(review.dirty());
        assertTrue(review.pending().isEmpty());
        review.undo();
        assertEquals(1, review.pending().size());
        assertFalse(review.dirty());
        assertTrue(Files.exists(same));
        assertTrue(Files.exists(a.source().orElseThrow()));
        assertThrows(IOException.class, () -> session.run(new Job(), new Source(root), new Source(incoming),
            null, Rules.defaults(), 0));
    }

    @Test void keepLibraryForExactIsOneReversibleChoiceAndLeavesNearPairsForReview() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var first = wall("old/one", 1);
        var second = wall("old/two", 2);
        var exact = wall("incoming/three（小）", 3);
        wall("incoming/four", 4);
        var near = file("incoming/near", tile("copper-wall", 1, 1, null, 0, 0),
            tile("copper-wall", 2, 1, null, 0, 0));
        var unmatched = file("incoming/unmatched", tile("titanium-wall", 1, 1, null, 0, 0));
        var result = session.run(new Job(), new Source(old, List.of(first, second)),
            new Source(incoming), null, Rules.defaults(), 1);
        var plan = result.plan();
        var next = plan.keepAllExactOriginals();
        assertEquals(2, next.keptOldCount());
        assertEquals(2, next.pending().size());
        assertTrue(next.pending().stream().allMatch(p -> p.extraBuildings() == 1));
        assertEquals(List.of(near.source(), unmatched.source()), next.additions().stream().map(SchematicInput::source).toList());
        assertTrue(next.replacements().isEmpty());
        assertSame(next, next.keepAllExactOriginals());
        var review = new MergeReview(null, () -> {});
        review.load(plan);
        review.keepExactOriginals();
        assertTrue(review.dirty());
        assertTrue(review.canCommit());
        review.choose(review.pending().getFirst().right().getFirst().file(), Decision.EXCLUDE);
        assertTrue(review.pending().isEmpty());
        review.undo();
        assertEquals(2, review.pending().size());
        review.undo();
        assertFalse(review.dirty());
        assertEquals(6, review.pending().size());
        assertArrayEquals(exact.rawBytes(), Files.readAllBytes(exact.source().orElseThrow()));
        assertArrayEquals(first.rawBytes(), Files.readAllBytes(first.source().orElseThrow()));
    }

    @Test void directAdditionSurvivesNewMatchesAndBulkChoicesUntilUndone() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var a = wall("old/a", 1);
        var b = file("old/b", tile("copper-wall", 1, 1, null, 0, 0), tile("copper-wall", 2, 1, null, 0, 0));
        var add = wall("incoming/add", 3);
        var target = new Source(old, List.of(a, b));
        var source = new Source(incoming, List.of(add));
        var review = new MergeReview(null, () -> {});
        review.load(session.run(new Job(), target, source, null, Rules.defaults(), 0).plan());
        assertEquals(1, review.pending().size());
        review.choose(add, Decision.ADD);
        assertTrue(review.dirty());
        assertTrue(review.pending().isEmpty());
        var wider = session.run(new Job(), target, source, null, Rules.defaults(), 1).plan();
        assertFalse(review.load(wider, true));
        assertTrue(review.pending().isEmpty());
        review.keepExactOriginals();
        assertTrue(review.canCommit());
        review.choose(add, Decision.EXCLUDE);
        assertFalse(review.canCommit());
        review.undo();
        assertTrue(review.canCommit());
        assertTrue(review.pending().isEmpty());
        review.undo();
        assertFalse(review.dirty());
        assertEquals(2, review.pending().size());
    }

    @Test void recomparePreservesExclusionsAndNeverExpandsAnApprovedReplacement() throws Exception {
        var old = Files.createDirectory(root.resolve("old"));
        var incoming = Files.createDirectory(root.resolve("incoming"));
        var a = wall("old/one", 1);
        var b = file("old/two", tile("copper-wall", 1, 1, null, 0, 0), tile("copper-wall", 2, 1, null, 0, 0));
        var add = wall("incoming/one", 3);
        var skip = wall("incoming/two", 4);
        var target = new Source(old, List.of(a, b));
        var source = new Source(incoming, List.of(add, skip));
        var exact = session.run(new Job(), target, source, null, Rules.defaults(), 0).plan();
        var wider = session.run(new Job(), target, source, null, Rules.defaults(), 1).plan();
        var review = new MergeReview(null, () -> {});
        review.load(exact);
        review.choose(skip, Decision.EXCLUDE);
        review.choose(add, Decision.REPLACE);
        review.load(exact);
        assertTrue(review.pending().isEmpty());
        review.load(wider, false);
        review.load(exact);
        assertTrue(review.pending().isEmpty(), "cancelled comparison keeps approved decisions");
        review.load(wider);
        assertEquals(2, review.pending().size(), "both targets need review");
        assertTrue(review.pending().stream().allMatch(row -> row.right().getFirst().file() == add));
        review.undo();
        assertEquals(4, review.pending().size(), "undo uses the latest rules");
        assertFalse(review.dirty());
        assertArrayEquals(a.sourceBytes(), Files.readAllBytes(a.source().orElseThrow()));
    }

    @Test void filteringDoesNotResetTheMemberAboutToBeKept() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = wall("gamma", 3);
        var source = new Source(root, List.of(a, b, c));
        var report = session.run(new Job(), source, null, null, Rules.defaults(), 0);
        var list = new ResultList();
        list.replace(report.rows());
        list.member(false, 2);
        list.search("gamma");
        assertSame(c, list.side(false).file());
        list.search("nothing");
        list.search("");
        assertEquals(List.of(a, b), report.archiveExceptRight(list.current(), list.right()));
    }

    @Test void aSearchHitBeyondTheFirstPairIsVisible() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = wall("gamma", 3);
        var report = session.run(new Job(), new Source(root, List.of(a, b, c)), null, null, Rules.defaults(), 0);
        var list = new ResultList();
        list.replace(report.rows());
        list.search("gamma");
        assertSame(c, list.side(true).file());
        assertSame(b, list.side(false).file());
    }

    @Test void rescanKeepsTheSameFilesWhenEarlierGroupsAndMembersDisappear() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = wall("gamma", 3);
        var d = file("d", tile("titanium-wall", 3, 2, null, 0, 0));
        var e = file("e", tile("titanium-wall", 2, 2, null, 0, 0));
        var f = wall("delta", 4);
        var list = new ResultList();
        var initial = new Source(root, List.of(d, e, a, b, c, f));
        list.replace(session.run(new Job(), initial, null, null, Rules.defaults(), 0).rows());
        list.select(1);
        list.member(false, 2);
        list.loading();
        var refreshed = new Source(root, List.of(a, f, c).stream()
            .map(file -> SchematicInput.read(file.source().orElseThrow())).toList());
        var report = session.run(new Job(), refreshed, null, null, Rules.defaults(), 0);
        list.replace(report.rows());
        assertEquals(c.source(), list.side(false).file().source());
        assertEquals(0, list.selected());
        assertEquals(List.of(a.source(), f.source()), report.archiveExceptRight(list.current(), list.right())
            .stream().map(SchematicInput::source).toList());
    }

    @Test void nearMemberSearchAndSkipRemainSeparateFromExactRetention() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = file("extra", tile("copper-wall", 4, 4, null, 0, 0), tile("titanium-wall", 5, 4, null, 0, 0));
        var d = file("second-extra", tile("copper-wall", 5, 4, null, 0, 0), tile("titanium-wall", 6, 4, null, 0, 0));
        var list = new ResultList();
        var report = session.run(new Job(), new Source(root, List.of(a, b, c, d)), null, null, Rules.defaults(), 1);
        list.replace(report.rows());
        list.tab(true);
        list.search("second-extra");
        assertEquals(1, list.current().extra());
        assertSame(d, list.side(false).file());
        assertEquals(List.of(a, c), report.archiveExceptRight(list.current(), list.right()));
        list.skip();
        list.search("");
        assertEquals(2, list.visible().size());
        assertTrue(list.visible().stream().allMatch(ReviewSession.Row::group));
    }

    @Test void rootsWithCommonPrefixesRetainTheDirectoryBeingCompared() {
        assertEquals("C:\\…\\Incoming", ReviewPanel.fitPath("C:\\some\\long\\Incoming", 13, String::length));
        assertEquals("…蓝图库", ReviewPanel.fitPath("/root/两个蓝图库", 4, String::length));
        assertEquals("/短", ReviewPanel.fitPath("/短", 4, String::length));
    }

    @Test void nextPageAndWrapAlwaysRevealTheSelectedRowWithoutMovingVisibleRows() {
        assertEquals(0f, ReviewPanel.reveal(0, 60, 360, 2040));
        assertEquals(2040f, ReviewPanel.reveal(39, 60, 360, 0));
        assertEquals(330f, ReviewPanel.reveal(7, 60, 360, 330));
        float scroll = 0f;
        for (int i = 0; i < 167; i++) {
            int pageRow = i % 40;
            scroll = ReviewPanel.reveal(pageRow, 90f, 500f, scroll);
            assertTrue(scroll <= pageRow * 90f && scroll + 500f >= (pageRow + 1) * 90f);
        }
    }

    @Test void mergePasteIsReadOnlyAndArchiveUndoDoesNotDependOnHistoryMenu() {
        var source = new Source(root, List.of());
        var full = new ReviewSession.Report(source, null, List.of(), List.of(), null, Map.of(), true);
        var partial = new ReviewSession.Report(source, null, List.of(), List.of(), null, Map.of(), false);
        for (var mode : ReviewDialog.Mode.values()) {
            assertFalse(mode.canWrite(null));
            assertFalse(mode.canWrite(partial));
        }
        assertTrue(ReviewDialog.Mode.DUPLICATES.persistentUndo());
        assertFalse(ReviewDialog.Mode.MERGE.persistentUndo());
        assertTrue(ReviewDialog.Mode.DUPLICATES.pasteMode().canWrite(full));
        var nested = ReviewDialog.Mode.MERGE.pasteMode();
        assertFalse(nested.canWrite(full));
        assertFalse(nested.persistentUndo());
    }

    @Test void removingMultipleEarlierConflictsResumesWithTheFollowingPair() throws Exception {
        var a = wall("alpha", 1);
        var b = wall("beta", 2);
        var c = wall("gamma", 3);
        var d = wall("delta", 4);
        var e = wall("epsilon", 5);
        var list = new ResultList();
        var rows = List.of(a, b, c, d, e).stream().map(ReviewSession.Row::single).toList();
        list.replace(rows);
        list.select(2);
        list.replace(List.of(rows.get(1), rows.get(3), rows.get(4)));
        assertSame(d, list.side(true).file());
        list.replace(rows);
        assertSame(d, list.side(true).file());
    }
}
