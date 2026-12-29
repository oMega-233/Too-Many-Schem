package io.github.schematiclibrary.merge;

import io.github.schematiclibrary.compare.MatchIndex;
import io.github.schematiclibrary.compare.OrderedWork;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Immutable, disk-free merge choices. Only the commit layer may modify library files. */
public final class MergePlan {
    private final Path directory;
    private final List<SchematicInput> original, incoming, identical;
    private final List<Conflict> conflicts;
    private final Set<String> keepNew, excluded;
    private final Set<String> keepExactNew;

    /** Cache only immutable revisions. File mutation checks still hash current bytes independently. */
    public static final class Identities {
        private final Map<String, String> prepared = new HashMap<>();

        public MergePlan plan(Path directory, List<SchematicInput> original, List<SchematicInput> external,
                              OrderedWork work, BooleanSupplier cancelled, IntConsumer progress) {
            return new MergePlan(directory, original, external, prepare(original, external, work, cancelled, progress));
        }

        private Map<String, String> prepare(List<SchematicInput> original, List<SchematicInput> external,
                                            OrderedWork work, BooleanSupplier cancelled, IntConsumer progress) {
            if (external.isEmpty() || original.isEmpty()) return Map.of();
            var files = new ArrayList<>(original);
            files.addAll(external);
            var shapes = files.stream().map(Shape::of).toList();
            var shared = new HashSet<>(shapes.subList(0, original.size()));
            shared.retainAll(new HashSet<>(shapes.subList(original.size(), files.size())));
            var digests = work.map(files.size(), cancelled, progress, i -> {
                var file = files.get(i);
                if (!shared.contains(shapes.get(i))) return Optional.<String>empty();
                var previous = prepared.get(file.id());
                return previous == null ? MergeIdentity.digest(file) : Optional.of(previous);
            });
            if (cancelled.getAsBoolean()) throw new CancellationException();
            prepared.clear();
            for (int i = 0; i < files.size(); i++) {
                if (digests.get(i).isPresent()) prepared.put(files.get(i).id(), digests.get(i).get());
            }
            return prepared;
        }

        // Only a rejection filter. A collision still requires the complete canonical comparison.
        private record Shape(int shortSide, int longSide, int count, int blocks) {
            static Shape of(SchematicInput input) {
                var s = input.schematic().orElse(null);
                if (s == null) return null;
                int blocks = 0;
                for (var tile : s.tiles) blocks += tile.block.hashCode();
                return new Shape(Math.min(s.width, s.height), Math.max(s.width, s.height), s.tiles.size(), blocks);
            }
        }
    }

    public MergePlan(Path directory, List<SchematicInput> original, List<SchematicInput> external) {
        this(directory, original, external, new Identities().prepare(original, external, OrderedWork.SERIAL,
            () -> false, ignored -> {}));
    }

    private MergePlan(Path directory, List<SchematicInput> original, List<SchematicInput> external,
                      Map<String, String> identities) {
        this.directory = directory;
        this.original = List.copyOf(original);
        Set<String> existing = new HashSet<>();
        for (var input : original) {
            String key = identities.get(input.id());
            if (key != null) existing.add(key);
        }
        List<SchematicInput> same = new ArrayList<>(), fresh = new ArrayList<>();
        for (var input : external) {
            if (existing.contains(identities.get(input.id()))) same.add(input);
            else fresh.add(input);
        }
        incoming = List.copyOf(fresh); identical = List.copyOf(same);
        conflicts = List.of(); keepNew = Set.of(); excluded = Set.of(); keepExactNew = Set.of();
    }

    private MergePlan(MergePlan previous, List<Conflict> conflicts, Set<String> keepNew, Set<String> excluded,
                      Set<String> keepExactNew) {
        directory = previous.directory; original = previous.original; incoming = previous.incoming;
        identical = previous.identical; this.conflicts = List.copyOf(conflicts);
        this.keepNew = Set.copyOf(keepNew); this.excluded = Set.copyOf(excluded);
        this.keepExactNew = Set.copyOf(keepExactNew);
    }

    public Path directory() { return directory; }
    public List<SchematicInput> original() { return original; }
    public List<SchematicInput> incoming() { return incoming; }
    public List<SchematicInput> identical() { return identical; }
    public List<SchematicInput> additions() {
        return incoming.stream().filter(input -> input.structurallyReadable() && !excluded.contains(input.id())).toList();
    }
    public List<SchematicInput> replacements() {
        Set<String> ids = replacementIds();
        return original.stream().filter(input -> ids.contains(input.id())).toList();
    }
    public List<SchematicInput> matchingOriginals(String incomingId) {
        Set<String> ids = new HashSet<>();
        for (Conflict conflict : conflicts)
            if (conflict.incoming().id().equals(incomingId)) ids.add(conflict.original().id());
        return original.stream().filter(input -> ids.contains(input.id())).toList();
    }
    private Set<String> replacementIds() {
        Set<String> ids = new HashSet<>();
        for (Conflict conflict : conflicts)
            if (keepNew.contains(conflict.incoming().id())
                || conflict.extraBuildings() == 0 && keepExactNew.contains(conflict.incoming().id()))
                ids.add(conflict.original().id());
        return ids;
    }
    public List<Conflict> pending() {
        Set<String> replaced = replacementIds();
        return conflicts.stream().filter(c -> !excluded.contains(c.incoming().id())
            && !keepNew.contains(c.incoming().id()) && !replaced.contains(c.original().id())
            && !(c.extraBuildings() == 0 && keepExactNew.contains(c.incoming().id()))).toList();
    }
    public int keptNewCount() {
        Set<String> selected = new HashSet<>(keepNew); selected.addAll(keepExactNew); return selected.size();
    }
    public int keptOldCount() { return (int)excluded.stream().filter(id -> conflicts.stream()
        .anyMatch(c -> c.incoming().id().equals(id))).count(); }
    public int unreadableCount() { return (int)incoming.stream().filter(i -> !i.structurallyReadable()).count(); }

    /** Apply explicit file decisions to the current comparison, never to an old conflict list. */
    public MergePlan withChoices(Set<String> retained, Set<String> removed) {
        return new MergePlan(this, conflicts, retained, removed, Set.of());
    }

    public Map<String, Set<String>> matchingIds() {
        var result = new HashMap<String, Set<String>>();
        for (var pair : conflicts) {
            result.computeIfAbsent(pair.incoming().id(), ignored -> new HashSet<>()).add(pair.original().id());
        }
        return result;
    }

    public MergePlan choose(String incomingId, boolean retainIncoming) {
        if (incoming.stream().noneMatch(input -> input.id().equals(incomingId)))
            throw new IllegalArgumentException("Not an incoming schematic: " + incomingId);
        Set<String> selected = new HashSet<>(keepNew), removed = new HashSet<>(excluded);
        Set<String> exact = new HashSet<>(keepExactNew); exact.remove(incomingId);
        if (retainIncoming) { selected.add(incomingId); removed.remove(incomingId); }
        else { selected.remove(incomingId); removed.add(incomingId); }
        return new MergePlan(this, conflicts, selected, removed, exact);
    }

    /** Only unresolved exact matches participate; near-only old files remain untouched. */
    public Set<String> pendingExactIncomingIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (Conflict conflict : pending()) if (conflict.extraBuildings() == 0) ids.add(conflict.incoming().id());
        return Collections.unmodifiableSet(ids);
    }

    /** Exclude each still-disputed exact incoming file once, even if it matches several originals. */
    public MergePlan keepAllExactOriginals() {
        var removed = new HashSet<>(excluded);
        if (!removed.addAll(pendingExactIncomingIds())) return this;
        return new MergePlan(this, conflicts, keepNew, removed, keepExactNew);
    }

    public MergePlan keepAllExactIncoming() {
        Set<String> selected = new HashSet<>(keepExactNew); selected.addAll(pendingExactIncomingIds());
        return new MergePlan(this, conflicts, keepNew, excluded, selected);
    }

    public MergePlan compared(MatchIndex.Result result) {
        Set<String> oldIds = new HashSet<>();
        Map<String, SchematicInput> files = new HashMap<>();
        for (SchematicInput input : original) { oldIds.add(input.id()); files.put(input.id(), input); }
        for (SchematicInput input : incoming) files.put(input.id(), input);
        List<Conflict> pairs = new ArrayList<>();
        for (MatchIndex.Group group : result.exactGroups())
            addPairs(group, group, null, oldIds, files, pairs);
        for (MatchIndex.Near near : result.near())
            addPairs(near.smaller(), near.larger(), near, oldIds, files, pairs);
        return new MergePlan(this, pairs, keepNew, excluded, keepExactNew);
    }

    private static void addPairs(MatchIndex.Group a, MatchIndex.Group b, MatchIndex.Near near,
                                 Set<String> oldIds, Map<String, SchematicInput> files, List<Conflict> pairs) {
        for (MatchIndex.Member x : a.members()) for (MatchIndex.Member y : b.members()) {
            if (oldIds.contains(x.input().id()) == oldIds.contains(y.input().id())) continue;
            if (a == b && !oldIds.contains(x.input().id())) continue;
            boolean xOld = oldIds.contains(x.input().id());
            Transform tx = x.toCanonical(), ty = y.toCanonical();
            if (near != null) tx = near.alignSmaller(x);
            pairs.add(new Conflict(files.get(xOld ? x.input().id() : y.input().id()),
                files.get(xOld ? y.input().id() : x.input().id()), xOld ? tx : ty, xOld ? ty : tx,
                near == null ? 0 : near.additionalBlocks(),
                xOld ? x : y, xOld ? y : x));
        }
    }

    public record Conflict(SchematicInput original, SchematicInput incoming,
                           Transform originalTransform, Transform incomingTransform, int extraBuildings,
                           MatchIndex.Member originalMember, MatchIndex.Member incomingMember) { }

    public static String digest(byte[] bytes) {
        return SchematicInput.digest(bytes);
    }
}
