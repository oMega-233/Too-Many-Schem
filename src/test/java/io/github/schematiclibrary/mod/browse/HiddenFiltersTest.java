package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.Settings;
import arc.struct.Seq;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HiddenFiltersTest {
    @Test void draggingInsertsAtTheDropBoundaryAndPreservesOtherTags() {
        var tags = Seq.with("a", "b", "c", "d");
        assertTrue(TagManager.move(tags, "a", 3));
        assertEquals(Seq.with("b", "c", "a", "d"), tags);
        assertTrue(TagManager.move(tags, "d", 0));
        assertTrue(TagManager.move(tags, "b", 4));
        assertFalse(TagManager.move(tags, "d", 1));
        assertFalse(TagManager.move(tags, "c", -1));
        assertEquals(Seq.with("d", "c", "a", "b"), tags);
    }

    @Test void rawIdentitiesPersistAndFollowNativeRenamesAndDeletion() {
        Settings previous = Core.settings;
        try {
            Core.settings = new Settings();
            String colored = "[accent]备用[]";
            String icon = "\uf801";
            var prefs = HiddenFilters.tags();
            assertTrue(prefs.labels().isEmpty());
            assertTrue(HiddenFilters.blocks().toggle(icon));
            assertTrue(HiddenFilters.tags().labels().isEmpty());
            assertTrue(prefs.toggle(colored));
            assertTrue(prefs.toggle(icon));
            assertEquals(Set.of(colored, icon), HiddenFilters.tags().labels());
            HiddenFilters.tags().rename(colored, "备用");
            HiddenFilters.tags().rename(icon, null);
            assertEquals(Set.of("备用"), HiddenFilters.tags().labels());
            HiddenFilters.tags().toggle("备用");
            assertTrue(HiddenFilters.tags().labels().isEmpty());
            assertEquals(Set.of(icon), HiddenFilters.blocks().labels());
            assertFalse(Core.settings.has("schematic-tags"));
        } finally {
            Core.settings = previous;
        }
    }
}
