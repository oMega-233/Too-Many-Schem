package io.github.schematiclibrary.mod.browse;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Only the current results participate. Keep individual exceptions when narrowing and widening a search. */
final class BatchSelection {
    private final Set<BrowseEntry> unchecked = new HashSet<>();
    private List<BrowseEntry> results = List.of();
    private int count;

    void results(List<BrowseEntry> rows) {
        results = rows;
        count = (int)rows.stream().filter(this::checked).count();
    }

    boolean checked(BrowseEntry row) { return !unchecked.contains(row); }
    int count() { return count; }
    int size() { return results.size(); }

    void set(BrowseEntry row, boolean checked) {
        if (checked) {
            if (unchecked.remove(row)) count++;
        } else if (unchecked.add(row)) count--;
    }

    void all(boolean checked) {
        for (var row : results) set(row, checked);
    }

    List<BrowseEntry> selected() {
        return results.stream().filter(this::checked).collect(immutableList());
    }
}
