package io.github.schematiclibrary.compare;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Exact grouping and complete one-sided subset search over already prepared schematics. */
public final class MatchIndex {
    private static final MatchIndex SERIAL = new MatchIndex(OrderedWork.SERIAL);
    private final OrderedWork work;

    public MatchIndex(OrderedWork work) { this.work = work; }

    public enum Phase { EXACT, NEAR }

    @FunctionalInterface
    public interface Progress {
        void update(Phase phase, int completed, int total);
        Progress NONE = (phase, completed, total) -> {};
    }

    public static Result compareAll(List<Prepared> inputs, SearchOptions options) {
        return compareAll(inputs, options, () -> false);
    }

    public static Result compareAll(List<Prepared> inputs, SearchOptions options, BooleanSupplier cancelled) {
        return compareAll(inputs, options, cancelled, Progress.NONE);
    }

    public static Result compareAll(List<Prepared> inputs, SearchOptions options, BooleanSupplier cancelled, Progress progress) {
        return SERIAL.search(inputs, null, null, options, cancelled, progress);
    }

    /** Search only across the two libraries; retain canonical groups for shared alignment. */
    public static Result compareAcross(List<Prepared> original, List<Prepared> incoming,
                                       SearchOptions options, BooleanSupplier cancelled) {
        return compareAcross(original, incoming, options, cancelled, Progress.NONE);
    }

    public static Result compareAcross(List<Prepared> original, List<Prepared> incoming,
                                       SearchOptions options, BooleanSupplier cancelled, Progress progress) {
        return SERIAL.search(original, incoming, null, options, cancelled, progress);
    }

    public static Result compareOne(Prepared query, List<Prepared> library, SearchOptions options,
                                    BooleanSupplier cancelled) {
        return compareOne(query, library, options, cancelled, Progress.NONE);
    }

    public static Result compareOne(Prepared query, List<Prepared> library, SearchOptions options,
                                    BooleanSupplier cancelled, Progress progress) {
        return SERIAL.search(library, null, query, options, cancelled, progress);
    }

    /** A non-null incoming list selects cross-library matching, even if all its files were identical. */
    public Result search(List<Prepared> original, List<Prepared> incoming, Prepared query,
                         SearchOptions options, BooleanSupplier cancelled, Progress progress) {
        if (query != null && query.size() == 0) return new Result(List.of(), List.of(), true);
        List<Prepared> inputs = new ArrayList<>();
        if (query != null) inputs.add(query);
        inputs.addAll(original);
        if (incoming != null) inputs.addAll(incoming);

        progress.update(Phase.EXACT, 0, inputs.size());
        var exact = inputs.stream().allMatch(input -> input.cachedCanonical() != null) ? OrderedWork.SERIAL : work;
        var keys = exact.map(inputs.size(), cancelled, n -> progress.update(Phase.EXACT, n, inputs.size()),
            i -> canonical(inputs.get(i)));
        Map<String, GroupBuilder> builders = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            Prepared input = inputs.get(i);
            if (input.size() == 0) continue;
            Canonical key = keys.get(i);
            builders.computeIfAbsent(key.key(), GroupBuilder::new).members.add(new Member(input, key.toCanonical()));
        }
        var groups = builders.values().stream().map(GroupBuilder::build).collect(immutableList());
        var selected = query == null || groups.isEmpty() ? groups : List.of(groups.get(0));
        if (cancelled.getAsBoolean()) return new Result(selected, List.of(), false);
        int limit = options.maxAdditionalBlocks();
        if (limit == 0) return new Result(selected, List.of(), true);

        progress.update(Phase.NEAR, 0, groups.size());
        if (query != null) {
            var base = summarize(groups.get(0));
            var matches = work.map(groups.size(), cancelled, n -> progress.update(Phase.NEAR, n, groups.size()), i -> {
                Group group = groups.get(i);
                int difference = group.representative().input().size() - base.size();
                if (difference == 0 || Math.abs(difference) > limit) return null;
                var candidate = summarize(group);
                return difference > 0 ? match(base, candidate) : match(candidate, base);
            });
            return new Result(selected, matches.stream().filter(Objects::nonNull).collect(immutableList()), !cancelled.getAsBoolean());
        }

        Set<String> originalIds = new HashSet<>();
        if (incoming != null) for (var input : original) originalIds.add(input.id());
        var summaries = work.map(groups.size(), cancelled, n -> {}, i -> summarize(groups.get(i)));
        var bySize = new TreeMap<Integer, List<GroupSummary>>();
        var order = new IdentityHashMap<Group, Integer>();
        var sides = new IdentityHashMap<Group, Integer>();
        for (var summary : summaries) {
            bySize.computeIfAbsent(summary.size(), ignored -> new ArrayList<>()).add(summary);
            order.put(summary.group(), order.size());
            if (incoming != null) {
                int mask = 0;
                for (var member : summary.group().members()) mask |= originalIds.contains(member.input().id()) ? 1 : 2;
                sides.put(summary.group(), mask);
            }
        }
        var batches = work.map(summaries.size(), cancelled, n -> progress.update(Phase.NEAR, n, groups.size()), i -> {
            var smaller = summaries.get(i);
            var matches = new ArrayList<Near>();
            for (var bucket : bySize.tailMap(smaller.size() + 1).values()) {
                if (bucket.get(0).size() - smaller.size() > limit) break;
                for (var larger : bucket) {
                    if (cancelled.getAsBoolean()) return matches;
                    if (incoming != null && (sides.get(smaller.group()) | sides.get(larger.group())) != 3) continue;
                    var relation = match(smaller, larger);
                    if (relation != null) matches.add(relation);
                }
            }
            return matches;
        });
        var near = new ArrayList<Near>();
        batches.forEach(near::addAll);
        near.sort(Comparator.comparingInt((Near relation) ->
                Math.min(order.get(relation.smaller()), order.get(relation.larger())))
            .thenComparingInt(relation ->
                Math.max(order.get(relation.smaller()), order.get(relation.larger()))));
        return new Result(groups, near, !cancelled.getAsBoolean());
    }

    private static Near match(GroupSummary smaller, GroupSummary larger) {
        return candidateFits(smaller, larger) ? subset(smaller.group(), larger.group()) : null;
    }

    public static Canonical canonical(Prepared input) {
        Canonical cached = input.cachedCanonical();
        if (cached != null) return cached;
        Canonical result = canonical(input, 0, 0);
        input.cacheCanonical(result);
        return result;
    }

    /** Merge compares the transformed schematic frame as well as its contents. Review drops margins. */
    public static Canonical canonical(Prepared input, int width, int height) {
        Canonical best = null;
        for (Prepared.Variant variant : input.variants()) {
            int minX = 0, minY = 0;
            StringBuilder key = new StringBuilder();
            append(key, input.metadataKey());
            if (width > 0) {
                var corner = variant.orientation().applyVector(2 * (width - 1), 2 * (height - 1));
                minX = Math.min(0, corner.x());
                minY = Math.min(0, corner.y());
                key.append(Math.abs(corner.x())).append('x').append(Math.abs(corner.y())).append(';');
            } else if (!variant.buildings().isEmpty()) {
                minX = minY = Integer.MAX_VALUE;
                for (Prepared.Building building : variant.buildings()) {
                    minX = Math.min(minX, building.x2());
                    minY = Math.min(minY, building.y2());
                }
            }
            List<String> tiles = new ArrayList<>(variant.buildings().size());
            for (Prepared.Building tile : variant.buildings()) {
                tiles.add(key(tile, tile.x2() - minX, tile.y2() - minY));
            }
            tiles.sort(String::compareTo);
            for (String tile : tiles) append(key, tile);
            Canonical current = new Canonical(key.toString(), variant.orientation().translatedBy(-minX, -minY));
            if (best == null || current.key().compareTo(best.key()) < 0) best = current;
        }
        return best;
    }

    private static Near subset(Group smaller, Group larger) {
        Prepared small = smaller.representative().input();
        Prepared large = larger.representative().input();
        Transform largeCanonical = larger.representative().toCanonical();
        Prepared.Variant largeVariant = large.variants().stream()
            .filter(v -> v.orientation().quarterTurns() == largeCanonical.quarterTurns()
                && v.orientation().mirrored() == largeCanonical.mirrored())
            .findFirst().orElseThrow();
        List<Prepared.Building> largeTiles = translate(largeVariant.buildings(), largeCanonical.dx2(), largeCanonical.dy2());
        Map<String, List<Prepared.Building>> byProperty = new HashMap<>();
        for (Prepared.Building tile : largeTiles) {
            byProperty.computeIfAbsent(property(tile), ignored -> new ArrayList<>()).add(tile);
        }
        Map<String, List<Prepared.Building>> byPositionAndProperty = new HashMap<>();
        for (Prepared.Building tile : largeTiles) {
            byPositionAndProperty.computeIfAbsent(key(tile, tile.x2(), tile.y2()),
                ignored -> new ArrayList<>()).add(tile);
        }

        for (Prepared.Variant smallVariant : small.variants()) {
            List<Prepared.Building> smallTiles = smallVariant.buildings();
            Prepared.Building anchor = smallTiles.stream()
                .min(Comparator.comparingInt(tile -> byProperty
                    .getOrDefault(property(tile), List.of()).size())).orElseThrow();
            List<Prepared.Building> targets = byProperty.get(property(anchor));
            if (targets == null) continue;
            for (Prepared.Building target : targets) {
                int dx2 = target.x2() - anchor.x2();
                int dy2 = target.y2() - anchor.y2();
                Set<Integer> matched = matchAt(smallTiles, byPositionAndProperty, dx2, dy2);
                if (matched == null) continue;
                List<Integer> extras = largeTiles.stream()
                    .filter(tile -> !matched.contains(tile.sourceIndex()))
                    .map(Prepared.Building::sourceIndex).collect(immutableList());
                Transform smallToLargeCanonical = smallVariant.orientation().translatedBy(dx2, dy2);
                return new Near(smaller, larger, extras.size(), smallToLargeCanonical, extras);
            }
        }
        return null;
    }

    private static Set<Integer> matchAt(List<Prepared.Building> small,
                                         Map<String, List<Prepared.Building>> positions, int dx2, int dy2) {
        Set<Integer> matched = new HashSet<>();
        for (Prepared.Building tile : small) {
            List<Prepared.Building> candidates = positions.get(key(tile, tile.x2() + dx2, tile.y2() + dy2));
            if (candidates == null) return null;
            Prepared.Building found = candidates.stream()
                .filter(candidate -> !matched.contains(candidate.sourceIndex())).findFirst().orElse(null);
            if (found == null) return null;
            matched.add(found.sourceIndex());
        }
        return matched;
    }

    private static Map<String, Integer> typeCounts(Prepared prepared) {
        Map<String, Integer> counts = new HashMap<>();
        for (Prepared.Building tile : prepared.variants().get(0).buildings()) {
            counts.merge(tile.block(), 1, Integer::sum);
        }
        return counts;
    }

    private static GroupSummary summarize(Group group) {
        Prepared representative = group.representative().input();
        return new GroupSummary(group, representative.size(), representative.metadataKey(),
            typeCounts(representative), spans(representative.variants().get(0).buildings()));
    }

    private static boolean candidateFits(GroupSummary smaller, GroupSummary larger) {
        return smaller.metadataKey().equals(larger.metadataKey())
            && countsContained(smaller.counts(), larger.counts())
            && spansFit(smaller.spans(), larger.spans());
    }

    private static boolean countsContained(Map<String, Integer> smaller, Map<String, Integer> larger) {
        for (Map.Entry<String, Integer> count : smaller.entrySet()) {
            if (count.getValue() > larger.getOrDefault(count.getKey(), 0)) return false;
        }
        return true;
    }

    /** Any whole-subset alignment must fit the smaller centres inside the larger centre spans. */
    private static boolean spansFit(int[] small, int[] large) {
        return (small[0] <= large[0] && small[1] <= large[1])
            || (small[1] <= large[0] && small[0] <= large[1]);
    }

    private static int[] spans(List<Prepared.Building> tiles) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (Prepared.Building tile : tiles) {
            minX = Math.min(minX, tile.x2());
            maxX = Math.max(maxX, tile.x2());
            minY = Math.min(minY, tile.y2());
            maxY = Math.max(maxY, tile.y2());
        }
        return new int[]{maxX - minX, maxY - minY};
    }

    private static List<Prepared.Building> translate(List<Prepared.Building> tiles, int dx2, int dy2) {
        return tiles.stream().map(tile -> new Prepared.Building(tile.sourceIndex(), tile.block(),
            tile.x2() + dx2, tile.y2() + dy2, tile.rotation(), tile.configKey(), tile.program())).collect(immutableList());
    }

    private static String property(Prepared.Building tile) {
        StringBuilder out = new StringBuilder();
        append(out, tile.block());
        append(out, tile.rotation() == null ? "-" : tile.rotation().toString());
        if (tile.program() == null) {
            append(out, tile.configKey());
        } else {
            out.append(tile.program().length() + tile.configKey().length()).append('#')
                .append(tile.program()).append(tile.configKey());
        }
        return out.toString();
    }

    static String key(Prepared.Building tile, int x2, int y2) {
        return x2 + "," + y2 + ":" + property(tile);
    }

    private static void append(StringBuilder out, String value) {
        out.append(value.length()).append('#').append(value);
    }

    private static final class GroupBuilder {
        private final String key;
        private final List<Member> members = new ArrayList<>();
        private GroupBuilder(String key) { this.key = key; }
        private Group build() { return new Group(key, members); }
    }

    private record GroupSummary(Group group, int size, String metadataKey,
                                Map<String, Integer> counts, int[] spans) { }

    public record Canonical(String key, Transform toCanonical) { }
    public record Member(Prepared input, Transform toCanonical) { }
    public record Group(String key, List<Member> members) {
        public Group { members = List.copyOf(members); }
        public Member representative() { return members.get(0); }
    }
    /**
     * {@code smallerToLargerCanonical} maps the smaller representative's source frame (its saved half-tile
     * centres, not its canonical frame) into the larger group's canonical frame; use {@link #alignSmaller}.
     */
    public record Near(Group smaller, Group larger, int additionalBlocks,
                       Transform smallerToLargerCanonical, List<Integer> addedSourceIndices) {
        public Near { addedSourceIndices = List.copyOf(addedSourceIndices); }

        /** Source frame of any member of the smaller group to the larger group's canonical frame. */
        public Transform alignSmaller(Member member) {
            return member.toCanonical().then(smaller.representative().toCanonical().inverse())
                .then(smallerToLargerCanonical);
        }
    }
    public record Result(List<Group> groups, List<Near> near, boolean complete) {
        public Result { groups = List.copyOf(groups); near = List.copyOf(near); }
        public List<Group> exactGroups() { return groups.stream().filter(group -> group.members().size() > 1).collect(immutableList()); }
    }
}
