package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.Settings;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HiddenTagsTest {
    @Test void rawIdentitiesPersistAndFollowNativeRenamesAndDeletion() {
        Settings previous = Core.settings;
        try {
            Core.settings = new Settings();
            String colored = "[accent]备用[]";
            String icon = "\uf801";
            var prefs = HiddenTags.load();
            assertTrue(prefs.labels().isEmpty());
            assertTrue(prefs.toggle(colored));
            assertTrue(prefs.toggle(icon));
            assertEquals(Set.of(colored, icon), HiddenTags.load().labels());
            HiddenTags.load().rename(colored, "备用");
            HiddenTags.load().rename(icon, null);
            assertEquals(Set.of("备用"), HiddenTags.load().labels());
            HiddenTags.load().toggle("备用");
            assertTrue(HiddenTags.load().labels().isEmpty());
            assertFalse(Core.settings.has("schematic-tags"));
        } finally {
            Core.settings = previous;
        }
    }
}
