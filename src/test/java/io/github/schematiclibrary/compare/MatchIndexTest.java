package io.github.schematiclibrary.compare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class MatchIndexTest {
    @Test
    void parallelSearchPreservesGroupsMembersTransformsAndNearOrderForEveryMode() {
        var inputs = new ArrayList<Prepared>();
        for (int i = 1; i <= 48; i++) {
            inputs.add(prepared("base-" + i, point(0, 0), point(i, 0)));
            inputs.add(prepared("turned-" + i, point(4, 1), point(4, i + 1)));
            inputs.add(prepared("larger-" + i, point(0, 0), point(i, 0), point(0, 1)));
        }
        var options = new SearchOptions(2);
        var original = inputs.subList(0, 70);
        var external = inputs.subList(70, inputs.size());
        try (var work = new OrderedWork(4)) {
            var parallel = new MatchIndex(work);
            var actual = parallel.search(inputs, null, null, options, () -> false, MatchIndex.Progress.NONE);
            assertEquals(MatchIndex.compareAll(inputs, options), actual);
            assertEquals(MatchIndex.compareAcross(original, external, options, () -> false),
                parallel.search(original, external, null, options, () -> false, MatchIndex.Progress.NONE));
            var query = inputs.getFirst();
            assertEquals(MatchIndex.compareOne(query, inputs, options, () -> false),
                parallel.search(inputs, null, query, options, () -> false, MatchIndex.Progress.NONE));
            var cancel = new java.util.concurrent.atomic.AtomicBoolean();
            var partial = parallel.search(inputs, null, null, options, cancel::get, (phase, count, total) -> {
                if (phase == MatchIndex.Phase.NEAR && count == 3) cancel.set(true);
            });
            assertTrue(!partial.complete());
            assertEquals(actual.groups(), partial.groups());
            assertTrue(actual.near().containsAll(partial.near()));
        }
    }

    @Test
    void exactMatchingIgnoresMarginAndFindsAllReflectionsAndRotations() {
        Prepared original = prepared("original", point(0, 0), point(2, 0), point(0, 1));
        for (int mirrored = 0; mirrored < 2; mirrored++) for (int rotation = 0; rotation < 4; rotation++) {
            Transform orientation = new Transform(rotation, mirrored == 1, 18, 24);
            Prepared transformed = prepared("transformed", transform(original, orientation));
            MatchIndex.Result result = MatchIndex.compareAll(
                List.of(original, transformed), SearchOptions.defaults());
            assertEquals(1, result.exactGroups().size());
            assertEquals(2, result.exactGroups().get(0).members().size());
        }
    }

    @Test
    void onlyOneSidedAdditionsCountAsNearMatches() {
        Prepared base = prepared("base", point(0, 0), point(2, 0), point(0, 1));
        Prepared expanded = prepared("expanded", point(-2, 0), point(0, 0), point(2, 0), point(0, 1));
        Prepared moved = prepared("moved", point(0, 0), point(2, 0), point(1, 1));
        MatchIndex.Result result = MatchIndex.compareAll(
            List.of(base, expanded, moved), new SearchOptions(1));
        assertEquals(1, result.near().size());
        assertEquals("base", result.near().get(0).smaller().representative().input().id());
        assertEquals("expanded", result.near().get(0).larger().representative().input().id());
        assertEquals(1, result.near().get(0).additionalBlocks());
        assertEquals(1, result.near().get(0).addedSourceIndices().size());
    }

    @Test
    void progressCountsInputsForExactAndDistinctGroupsForNearInAllReviewModes() {
        var base = prepared("base", point(0, 0));
        var same = prepared("same", point(1, 0));
        var near = prepared("near", point(0, 0), point(1, 0));
        var options = new SearchOptions(1);
        var events = new ArrayList<String>();
        MatchIndex.Progress progress = (phase, done, total) -> events.add(phase + " " + done + "/" + total);
        var expected = List.of("EXACT 0/3", "EXACT 1/3", "EXACT 2/3", "EXACT 3/3",
            "NEAR 0/2", "NEAR 1/2", "NEAR 2/2");
        MatchIndex.compareAll(List.of(base, same, near), options, () -> false, progress);
        assertEquals(expected, events);
        events.clear();
        MatchIndex.compareAcross(List.of(base), List.of(same, near), options, () -> false, progress);
        assertEquals(expected, events);
        events.clear();
        MatchIndex.compareOne(base, List.of(same, near), options, () -> false, progress);
        assertEquals(expected, events);
    }

    @Test
    void nearRelationIsNotTransitive() {
        Prepared one = prepared("one", point(0, 0));
        Prepared two = prepared("two", point(0, 0), point(1, 0));
        Prepared three = prepared("three", point(0, 0), point(1, 0), point(2, 0));
        MatchIndex.Result result = MatchIndex.compareAll(
            List.of(one, two, three), new SearchOptions(1));
        assertEquals(2, result.near().size());
        assertTrue(result.near().stream().noneMatch(pair -> pair.smaller().representative().input().id()
            .equals("one") && pair.larger().representative().input().id().equals("three")));
    }

    @Test
    void oneInputQueryReturnsOnlyRelationsInvolvingThatInput() {
        Prepared query = prepared("query", point(0, 0), point(1, 0));
        Prepared exact = prepared("exact", point(4, 4), point(5, 4));
        Prepared near = prepared("near", point(0, 0), point(1, 0), point(3, 0));
        Prepared unrelated = prepared("unrelated", point(0, 0), point(1, 0), point(3, 0), point(5, 0));
        MatchIndex.Result result = MatchIndex.compareOne(query, List.of(exact, near, unrelated),
            new SearchOptions(1), () -> false);
        assertEquals(1, result.exactGroups().size());
        assertEquals(1, result.near().size());
        assertTrue(result.near().stream().allMatch(pair -> pair.smaller().members().stream()
            .anyMatch(member -> member.input().id().equals("query"))
            || pair.larger().members().stream().anyMatch(member -> member.input().id().equals("query"))));
    }

    @Test
    void alignSmallerMapsEverySmallerMemberOntoTheLargerCanonicalFrame() {
        Prepared base = prepared("base", point(0, 0), point(2, 0), point(0, 1));
        Prepared turned = prepared("turned", transform(base, new Transform(1, true, 10, 6)));
        Prepared expanded = prepared("expanded", point(-2, 0), point(0, 0), point(2, 0), point(0, 1));
        MatchIndex.Result result = MatchIndex.compareAll(List.of(base, turned, expanded), new SearchOptions(1));
        assertEquals(1, result.near().size());
        MatchIndex.Near near = result.near().get(0);
        assertEquals(2, near.smaller().members().size());
        MatchIndex.Member larger = near.larger().representative();
        Set<Transform.Point> largerCentres = new HashSet<>(centres(larger.input(), larger.toCanonical()));
        for (MatchIndex.Member member : near.smaller().members()) {
            List<Transform.Point> aligned = centres(member.input(), near.alignSmaller(member));
            assertEquals(3, aligned.size());
            assertTrue(largerCentres.containsAll(aligned), member.input().id() + " " + aligned + " " + largerCentres);
        }
    }

    private static List<Transform.Point> centres(Prepared input, Transform transform) {
        return input.variants().get(0).buildings().stream()
            .map(tile -> transform.applyHalf(tile.x2(), tile.y2())).toList();
    }

    private static int[] point(int x, int y) { return new int[]{x, y}; }

    private static int[][] transform(Prepared input, Transform transform) {
        List<Prepared.Building> source = input.variants().get(0).buildings();
        int[][] out = new int[source.size()][2];
        for (int i = 0; i < source.size(); i++) {
            Transform.Point target = transform.applyHalf(source.get(i).x2(), source.get(i).y2());
            out[i][0] = target.x() / 2;
            out[i][1] = target.y() / 2;
        }
        return out;
    }

    private static Prepared prepared(String id, int[]... anchors) {
        List<Prepared.Variant> variants = new ArrayList<>();
        for (int mirrored = 0; mirrored < 2; mirrored++) for (int rotation = 0; rotation < 4; rotation++) {
            Transform direction = new Transform(rotation, mirrored == 1);
            List<Prepared.Building> buildings = new ArrayList<>();
            for (int i = 0; i < anchors.length; i++) {
                Transform.Point point = direction.applyHalf(anchors[i][0] * 2, anchors[i][1] * 2);
                buildings.add(new Prepared.Building(i, "conveyor", point.x(), point.y(), null, ""));
            }
            variants.add(new Prepared.Variant(direction, buildings));
        }
        return new Prepared(id, "", variants);
    }
}
