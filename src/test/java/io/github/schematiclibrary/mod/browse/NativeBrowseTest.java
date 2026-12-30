package io.github.schematiclibrary.mod.browse;

import arc.Core;
import arc.files.Fi;
import arc.struct.Seq;
import arc.struct.StringMap;
import arc.util.I18NBundle;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import mindustry.Vars;
import mindustry.core.ContentLoader;
import mindustry.game.Schematic;
import mindustry.game.Schematic.Stile;
import mindustry.world.Block;
import mindustry.world.meta.BuildVisibility;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

class NativeBrowseTest {
    private final I18NBundle bundle = Core.bundle;
    private final ContentLoader content = Vars.content;
    private final boolean headless = Vars.headless;
    private final BrowseIndex index = new BrowseIndex(BlockCatalog.loadDefault(), name -> null, false, true);

    @BeforeEach void setup() {
        Core.bundle = I18NBundle.createEmptyBundle();
        Vars.headless = true;
        Vars.content = new ContentLoader();
    }

    @AfterEach void restore() {
        Core.bundle = bundle;
        Vars.content = content;
        Vars.headless = headless;
    }

    @Test void playerPaletteUsesBuildVisibilityWithoutBorrowingTheOpenMapsRules() {
        var block = new Block("fixture");
        for (var visibility : List.of(BuildVisibility.hidden, BuildVisibility.debugOnly,
                BuildVisibility.editorOnly, BuildVisibility.worldProcessorOnly)) {
            block.buildVisibility = visibility;
            assertFalse(Library.playerBlock(block));
        }
        for (var visibility : List.of(BuildVisibility.shown, BuildVisibility.sandboxOnly, BuildVisibility.campaignOnly)) {
            block.buildVisibility = visibility;
            assertTrue(Library.playerBlock(block));
        }
        block.placeablePlayer = false;
        assertFalse(Library.playerBlock(block));
    }

    @Test void nativeTitleMatchingTheFilenameIsSearchableUntilOriginalTagsProveItIsAFallback() throws IOException {
        var row = new Schematic(Seq.with(new Stile(new Block("router"), 0, 0, null, (byte)0)),
            StringMap.of("name", "example"), 1, 1);
        row.file = new Fi("example.msch");
        index.query.search("example");
        index.replace(List.of(), List.of(row), ignored -> null);
        assertEquals(1, index.matches().size());
        assertNull(index.rows.getFirst().nativeDisplay());
        var raw = MschSchematic.create(1, 1, Map.of(), List.of(MschSchematic.tile("router", 0, 0, null, 0, 0)));
        var input = SchematicInput.read(MschSchematic.write(raw), Path.of("example.msch"));
        index.replace(List.of(input), List.of(row), ignored -> input);
        assertEquals(1, index.rows.size());
        assertTrue(index.matches().isEmpty());
    }

    @Test void nativeCardDetachesProgramsAndPreservesLinkTargetsAndSwitches() throws IOException {
        byte[] program = MschSchematic.writeLogicConfig("print 42", List.of());
        var row = new Schematic(Seq.with(
            new Stile(new Block("micro-processor"), 0, 0, program, (byte)0),
            new Stile(new Block("switch"), 1, 0, true, (byte)0),
            new Stile(new Block("logic-display"), 3, 1, null, (byte)0)
        ), new StringMap(), 5, 3);
        index.replace(List.of(), List.of(row), ignored -> null);
        var display = index.rows.getFirst().nativeDisplay();
        assertEquals(3, display.tiles.size());
        assertNotSame(program, display.tiles.getFirst().config);
        assertArrayEquals(program, (byte[])display.tiles.getFirst().config);
        assertEquals(true, display.tiles.get(1).config);
        assertEquals(3, display.tiles.get(2).x);
    }
}
