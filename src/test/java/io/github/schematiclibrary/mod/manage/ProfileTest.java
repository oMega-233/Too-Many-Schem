package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.Settings;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.Rules.InformationMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileTest {
    @Test void oldModeSeedsBothRowsUntilTheUserChoosesIndependentValues() {
        var previous = Core.settings;
        try {
            Core.settings = new Settings();
            assertEquals(Rules.defaults(), Profile.load().rules());
            assertTrue(Profile.load().rules().ignoreOrientation());
            int legacy = 0;
            for (var mode : new InformationMode[]{InformationMode.KEEP, InformationMode.IGNORE_CONTENT, InformationMode.IGNORE_ALL}) {
                Core.settings.put("schematic-library.compare.information", legacy++);
                var loaded = Profile.load().rules();
                assertEquals(mode, loaded.messages());
                assertEquals(mode, loaded.processors());
            }
            Core.settings.put("schematic-library.compare.messages", 0);
            Core.settings.put("schematic-library.compare.processors", 1);
            assertEquals(InformationMode.KEEP, Profile.load().rules().messages());
            assertEquals(InformationMode.IGNORE_CONTENT, Profile.load().rules().processors());
            Core.settings.put("schematic-library.compare.messages", -1);
            Core.settings.put("schematic-library.compare.processors", "UNKNOWN");
            assertEquals(InformationMode.IGNORE_ALL, Profile.load().rules().messages());
            assertEquals(InformationMode.IGNORE_ALL, Profile.load().rules().processors());
            var split = new Profile(new Rules(true, true, false, false, true, false,
                InformationMode.IGNORE_ALL, InformationMode.KEEP, false, true, false), 3);
            split.save();
            assertEquals("IGNORE_ALL", Core.settings.getString("schematic-library.compare.messages"));
            assertEquals("KEEP", Core.settings.getString("schematic-library.compare.processors"));
            assertEquals(split, Profile.load());
        } finally {
            Core.settings = previous;
        }
    }
}
