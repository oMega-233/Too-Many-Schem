package io.github.schematiclibrary.mod.manage;

import arc.input.KeyCode;
import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.mod.manage.ReviewSession.Row;
import io.github.schematiclibrary.mod.manage.ReviewSession.RowKey;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import io.github.schematiclibrary.schematic.SchematicInput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ResultListTest {
    private final ResultList list = new ResultList();

    private static Side side(String name) throws IOException {
        var tags = Map.of("name", name, "description", "A [blue]brass[] gear", "labels", "[\"[red]初期[]\",\"标签\"]",
            "unrelated", "invisible");
        var tile = MschSchematic.tile("router", 0, 0, null, 0, 0);
        var file = MschSchematic.write(MschSchematic.create(1, 1, tags, List.of(tile)));
        return Side.single(SchematicInput.read(file, Path.of("fallback-" + name + ".msch")));
    }

    @Test void sharingAlternativesDoesNotTurnAPairIntoAnArchiveGroup() throws IOException {
        var members = List.of(side("A"), side("B"));
        var pair = Row.pair(members, members, 0, new RowKey("a", "b"));
        assertFalse(pair.group());
        assertEquals(0, pair.defaultRight());
    }

    @Test void tabCountsAndMemberChoicesSurviveSearchSkipAndRescan() throws IOException {
        var group = List.of(side("A"), side("B"), side("C"));
        var exact = Row.group(group, new RowKey("group", null));
        var nearby = Row.pair(group, List.of(side("D")), 2, new RowKey("group", "d"));
        var second = Row.pair(group, List.of(side("E")), 1, new RowKey("group", "e"));
        var rows = List.of(exact, nearby, second);
        list.replace(rows);
        assertEquals(1, list.count(false));
        assertEquals(2, list.count(true));
        assertEquals(List.of(exact), list.visible());
        list.member(false, 2);
        list.tab(true);
        list.next();
        assertSame(second, list.current());
        list.tab(false);
        assertSame(group.get(2), list.side(false));
        list.search("D");
        assertTrue(list.near());
        assertEquals(0, list.count(false));
        assertEquals(1, list.count(true));
        assertSame(nearby, list.current());
        list.search("");
        list.skip();
        assertSame(second, list.current());
        list.loading();
        assertNull(list.current());
        list.replace(rows);
        assertSame(second, list.current());
        list.skip();
        assertFalse(list.near());
        assertSame(group.get(2), list.side(false));
        list.reset();
        list.replace(rows);
        assertEquals(2, list.count(true));
        assertSame(group.get(1), list.side(false));
    }

    @Test void keyboardNavigationRespectsFilteredBoundsWithoutChangingTab() throws IOException {
        var rows = List.of(side("one"), side("two"), side("three"), side("four")).stream()
            .map(s -> Row.single(s.file())).toList();
        assertFalse(list.navigate(KeyCode.down, 2));
        list.replace(rows);
        assertFalse(list.navigate(KeyCode.up, 2));
        assertTrue(list.navigate(KeyCode.pageDown, 2));
        assertSame(rows.get(2), list.current());
        assertTrue(list.navigate(KeyCode.end, 2));
        assertSame(rows.getLast(), list.current());
        assertFalse(list.navigate(KeyCode.down, 2));
        assertTrue(list.navigate(KeyCode.pageUp, 2));
        assertSame(rows.get(1), list.current());
        assertTrue(list.navigate(KeyCode.home, 2));
        assertSame(rows.getFirst(), list.current());
        list.search("four");
        assertFalse(list.navigate(KeyCode.home, 2));
        assertSame(rows.getLast(), list.current());
    }

    @Test void resultSearchUsesVisibleMetadataOnly() throws IOException {
        var file = side("bo[green]x[]").file();
        var single = Row.single(file);
        list.replace(List.of(single));
        assertEquals(0, list.count(false));
        for (var query : List.of("BOX", "a brass", "初期", "标签")) {
            list.search(query);
            assertSame(single, list.current(), query);
        }
        for (var query : List.of("red", "green", "invisible", "fallback", ".msch")) {
            list.search(query);
            assertNull(list.current(), query);
        }
    }
}
