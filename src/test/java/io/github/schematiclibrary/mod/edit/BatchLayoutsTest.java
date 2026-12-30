package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.util.I18NBundle;
import io.github.mindustrysim.MschSchematic.*;
import io.github.schematiclibrary.mod.edit.BatchLayouts.Corner;
import io.github.schematiclibrary.mod.edit.BatchLayouts.LongSide;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicInput;
import mindustry.Vars;
import mindustry.core.ContentLoader;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.logic.LogicBlock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.mindustrysim.MschSchematic.*;
import static org.junit.jupiter.api.Assertions.*;

final class BatchLayoutsTest {
    private final Map<String, String> tags = Map.of(
        "name", "示例", "labels", "[\"one\"]", "custom", "data", "contentMap", "{0:{copper:43}}");
    private BatchLayouts batch;

    @BeforeEach void capture() {
        var previousContent = Vars.content;
        var previousBundle = Core.bundle;
        boolean previousHeadless = Vars.headless;
        try {
            Core.bundle = I18NBundle.createEmptyBundle();
            Vars.headless = true;
            Vars.content = new ContentLoader();
            new Item("copper");
            new Block("container").size = 2;
            new Block("core-shard").size = 3;
            new Block("conveyor").rotate = true;
            new Block("power-node");
            new Block("message");
            new Block("sorter");
            new ItemBridge("bridge-conveyor");
            new LogicBlock("micro-processor");
            batch = BatchLayouts.capture(BlockCatalog.loadDefault());
        } finally {
            Vars.content = previousContent;
            Vars.headless = previousHeadless;
            Core.bundle = previousBundle;
        }
    }

    private SchematicInput input(Tile... tiles) throws IOException {
        return SchematicInput.read(write(create(12, 8, tags, List.of(tiles))), null);
    }

    @Test void allCornerAndAspectChoicesAreStableAndUseTheFirstStorage() throws Exception {
        var file = input(tile("container", 8, 4, null, 0, 0), tile("core-shard", 3, 2, null, 0, 0),
            tile("conveyor", 7, 1, null, 0, 0));
        for (var corner : Corner.values()) for (var side : LongSide.values()) {
            var bytes = batch.rotate(file, corner, side);
            boolean right = corner == Corner.TOP_RIGHT || corner == Corner.BOTTOM_RIGHT;
            boolean top = corner == Corner.TOP_RIGHT || corner == Corner.TOP_LEFT;
            boolean horizontal = side == LongSide.KEEP ? right == top : side == LongSide.HORIZONTAL;
            assertEquals(corner == Corner.TOP_RIGHT && horizontal, bytes == null);
            var next = bytes == null ? file : SchematicInput.read(bytes, null);
            var out = next.schematic().orElseThrow();
            assertEquals(horizontal ? 12 : 8, out.width);
            assertEquals(horizontal ? 8 : 12, out.height);
            var first = out.tiles.getFirst();
            assertEquals(right ? out.width - 4 : 2, first.x);
            assertEquals(top ? out.height - 4 : 2, first.y);
            assertEquals(tags, out.tags);
            assertNull(batch.rotate(next, corner, side));
        }
        assertEquals(8, file.schematic().orElseThrow().tiles.getFirst().x);
    }

    @Test void diagonalMirrorMapsOnlyGeometryAndPreservesLinkNamesAndOrder() throws Exception {
        String code = "print \"line 1\"\nprintflush message1\n";
        var program = writeLogicConfig(code, List.of(logicLink("container1", -3, -1), logicLink("message1", 8, -1)));
        var file = input(tile("container", 0, 0, null, 0, 0), tile("micro-processor", 4, 2, program, 14, 0),
            tile("sorter", 5, 0, contentRef(0, 43), 5, 0), tile("power-node", 7, 3, new Point[]{point(-3, -1)}, 8, 0),
            tile("bridge-conveyor", 7, 5, point(3, 0), 7, 0), tile("bridge-conveyor", 10, 5, point(-11, -6), 7, 0),
            tile("conveyor", 11, 7, null, 0, 0));
        var out = read(batch.rotate(file, Corner.BOTTOM_LEFT, LongSide.VERTICAL));
        var processor = out.tiles.get(1);
        assertEquals(2, processor.x);
        assertEquals(4, processor.y);
        var logic = readLogicConfig((byte[])processor.config);
        assertEquals(code, logic.code);
        assertEquals(List.of("container1", "message1"), logic.links.stream().map(link -> link.name).toList());
        assertEquals(-1, logic.links.getFirst().relativeX);
        assertEquals(-3, logic.links.getFirst().relativeY);
        assertEquals(-1, logic.links.getLast().relativeX);
        assertEquals(8, logic.links.getLast().relativeY);
        assertEquals("copper", out.contentName((ContentRef)out.tiles.get(2).config));
        assertTrue(Piece.sameValue(new Point[]{point(-1, -3)}, out.tiles.get(3).config));
        assertTrue(Piece.sameValue(point(0, 3), out.tiles.get(4).config));
        assertTrue(Piece.sameValue(point(-11, -6), out.tiles.get(5).config));
        assertEquals(1, out.tiles.getLast().rotation);
        assertArrayEquals(program, (byte[])file.schematic().orElseThrow().tiles.get(1).config);
    }

    @Test void eraseKeepsTheOriginalFrameAndSurvivingConfigurationsIncludingExternalLinks() throws Exception {
        var program = writeLogicConfig("end", List.of(logicLink("message1", 7, 5)));
        var file = input(tile("container", 0, 0, null, 0, 0), tile("micro-processor", 4, 2, program, 14, 0),
            tile("message", 11, 7, "one", 4, 0), tile("sorter", 6, 5, contentRef(0, 43), 5, 0),
            tile("message", 7, 0, "two", 4, 0));
        var out = read(batch.erase(file, Set.of("container", "message")));
        assertEquals(tags, out.tags);
        assertEquals(12, out.width);
        assertEquals(8, out.height);
        assertEquals(List.of("micro-processor", "sorter"), out.tiles.stream().map(t -> t.block).toList());
        assertEquals(4, out.tiles.getFirst().x);
        assertEquals(2, out.tiles.getFirst().y);
        assertArrayEquals(program, (byte[])out.tiles.getFirst().config);
        assertEquals("copper", out.contentName((ContentRef)out.tiles.getLast().config));
        assertNull(batch.erase(file, Set.of("conveyor")));
        assertThrows(IOException.class, () -> batch.erase(file, Set.of("container", "message", "sorter", "micro-processor")));
    }

    @Test void noStorageNoRotationAndUnresolvedLayoutsCannotBeRewritten() throws Exception {
        assertNull(batch.rotate(input(tile("conveyor", 0, 0, null, 0, 0)), Corner.TOP_LEFT, LongSide.VERTICAL));
        var unknown = input(tile("core-shard", 1, 1, null, 0, 0), tile("absent", 11, 7, null, 0, 0));
        assertThrows(IOException.class, () -> batch.rotate(unknown, Corner.TOP_RIGHT, LongSide.KEEP));
        var incomplete = input(tile("container", 0, 0, null, 0, 0), tile("sorter", 7, 7, contentRef(0, 99), 5, 0));
        assertThrows(IOException.class, () -> batch.erase(incomplete, Set.of("container")));
        var bad = input(tile("container", 0, 0, null, 0, 0), tile("micro-processor", 9, 6, new byte[]{42}, 14, 0));
        assertThrows(IOException.class, () -> batch.rotate(bad, Corner.BOTTOM_RIGHT, LongSide.KEEP));
    }
}
