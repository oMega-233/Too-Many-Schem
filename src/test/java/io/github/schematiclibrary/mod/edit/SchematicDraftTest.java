package io.github.schematiclibrary.mod.edit;

import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.ContentRef;
import io.github.mindustrysim.MschSchematic.Point;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.schematic.SchematicInput;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.*;

import static io.github.mindustrysim.MschSchematic.*;
import static org.junit.jupiter.api.Assertions.*;

final class SchematicDraftTest {
    private static Piece.Shape shape(String name) {
        return new Piece.Shape(name, name.equals("large") ? 2 : 1, false, false, name.equals("micro-processor"));
    }

    private static Piece blank(String name, int x, int y) {
        return new Piece(-1, shape(name), x, y, 0, 0, null);
    }

    @Test void sharingUsesTheCurrentDraftWithoutPublishingOrLosingOriginalMargins() throws Exception {
        var layout = create(7, 5, Map.of("name", "original", "steamid", "123"),
            List.of(tile("message", 2, 1, "before", 4, 0)));
        byte[] original = write(layout);
        var input = SchematicInput.readBase64(Base64.getEncoder().encodeToString(original));
        var draft = new SchematicDraft(input.schematic().orElseThrow(), SchematicDraftTest::shape);
        assertArrayEquals(original, draft.shareBytes(input));
        draft.edit(draft.at(2, 1).withConfig(4, "after"), layout.tags);
        var edited = read(draft.shareBytes(input));
        assertEquals("after", edited.tiles.getFirst().config);
        assertFalse(edited.tags.containsKey("steamid"));
        assertTrue(draft.dirty());
        assertTrue(input.source().isEmpty());
        draft.undo();
        assertArrayEquals(original, draft.shareBytes(input));
        draft.erase(Set.of(0));
        assertThrows(IOException.class, () -> draft.shareBytes(input));
    }

    @Test void manuallyRestoredContentsAreCleanWithoutLosingUndo() throws Exception {
        var source = create(4, 1, Map.of("name", "start"), List.of(
            tile("bridge", 0, 0, point(3, 0), 7, 0), tile("end", 3, 0, null, 0, 0)));
        var draft = new SchematicDraft(source, SchematicDraftTest::shape);
        draft.edit(draft.at(0,0).withConfig(0, null), source.tags);
        assertTrue(draft.dirty());
        draft.edit(draft.at(0,0).withConfig(7, point(3,0)), source.tags);
        assertFalse(draft.dirty());
        draft.erase(Set.of(0));
        draft.place(List.of(blank("bridge", 0, 0).withConfig(7, point(3,0))));
        assertFalse(draft.dirty());
        draft.undo();
        assertTrue(draft.dirty());
        draft.redo();
        assertFalse(draft.dirty());
        draft.apply(draft.state().pieces(), Map.of("name", "other"));
        assertTrue(draft.dirty());
        draft.apply(draft.state().pieces(), Map.of("name", "start", "description", "", "labels", "[]"));
        assertFalse(draft.dirty());
    }

    @Test void singleLabelsSurviveUndoOfEarlierBuilds() throws Exception {
        var draft = new SchematicDraft(create(1, 1, Map.of(), List.of(tile("a", 0, 0, null, 0, 0))),
            SchematicDraftTest::shape);
        draft.place(List.of(blank("b", 1, 0)));
        draft.apply(draft.state().pieces(), Map.of("labels", "[tag]"));
        assertFalse(draft.labelsOnly());
        draft.undo();
        draft.saved();
        draft.apply(draft.state().pieces(), Map.of("labels", "[new]"));
        assertTrue(draft.labelsOnly());
        draft.labelsSaved();
        assertFalse(draft.dirty());
        draft.undo();
        assertEquals(1, draft.state().pieces().size());
        assertEquals("[new]", draft.state().tags().get("labels"));
        assertTrue(draft.dirty());
        draft.redo();
        assertFalse(draft.dirty());
    }

    @Test void heldPlanRotatesAroundTheCursorRatherThanRecenteringEvenWidths() throws Exception {
        var start = blank("large", -7, 11).withConfig(7, point(3, 0));
        var state = new SchematicDraft.State(List.of(start, blank("end", -4, 11)), Map.of());
        for (int turns = 0; turns < 4; turns++) for (boolean mirror : List.of(false, true)) {
            Transform orientation = new Transform(turns, mirror);
            var plan = SchematicDraft.plan(state, orientation);
            Piece first = plan.pieces().getFirst(), last = plan.pieces().getLast();
            Point link = (Point)first.config();
            assertEquals(last.x(), first.x() + link.x);
            assertEquals(last.y(), first.y() + link.y);
            assertEquals(orientation.applyHalf(2, -2), new Transform.Point(2*last.x(), 2*last.y()));
        }
        assertSame(start, state.pieces().getFirst());
    }

    @Test void savedGeometryPreservesListOrderAndEveryUntouchedValue() throws Exception {
        String code = "print \"原样\"\nprintflush message1\n";
        byte[] program = writeLogicConfig(code, List.of(logicLink("message1", -4, 0)));
        Map<String, String> tags = Map.of("name", "Example", "labels", "[\"one\"]", "steamid", "19",
            "contentMap", "{\"0\":{\"copper\":37,\"lead\":48}}", "custom", "opaque");
        var original = create(9, 4, tags, List.of(
            tile("message", 1, 1, "old", 4, 0),
            tile("message", 2, 1, "other", 4, 0),
            tile("sorter", 3, 1, contentRef(0, 37), 5, 0),
            tile("unloader", 4, 1, contentRef(0, 48), 5, 0),
            tile("micro-processor", 5, 1, program, 14, 0)));
        var draft = new SchematicDraft(original, SchematicDraftTest::shape);
        draft.edit(draft.at(1,1).withConfig(4, "old"), tags);
        assertFalse(draft.dirty());
        draft.edit(draft.at(1,1).withConfig(4, "[red]中文[]\nnew"), tags);
        var bindings = new ContentBindings(draft.state(), ref -> fail());
        draft.edit(draft.at(3,1).withConfig(5, bindings.bind(0, "lead", 1)), bindings.tags());
        draft.edit(draft.at(4,1).withConfig(0, null), tags);
        draft.place(List.of(blank("large", -2, 1)));
        assertSame(draft.at(-2,1), draft.at(-1,2));
        draft.erase(Set.of(0));
        assertNull(draft.at(1,1));
        draft.undo();
        assertArrayEquals(program, (byte[])draft.at(5,1).config());
        Set<Integer> all = Set.of(0,1,2,3,4,5);
        draft.transform(all, new Transform(1, false), 0, 0);
        draft.transform(all, new Transform(0, true), 0, 0);
        var back = read(draft.encode(false));
        assertEquals(2, back.width);
        assertEquals(8, back.height);
        assertEquals(tags, back.tags);
        assertEquals("[red]中文[]\nnew", back.tiles.get(0).config);
        assertEquals("other", back.tiles.get(1).config);
        assertEquals("lead", back.contentName((ContentRef) back.tiles.get(2).config));
        assertNull(back.tiles.get(3).config);
        var processor = back.tiles.get(4);
        var logic = readLogicConfig((byte[])processor.config);
        assertEquals(code, logic.code);
        assertEquals("message1", logic.links.getFirst().name);
        assertEquals(back.tiles.getFirst().x, processor.x + logic.links.getFirst().relativeX);
        assertEquals(back.tiles.getFirst().y, processor.y + logic.links.getFirst().relativeY);
        assertFalse(read(draft.encode(true)).tags.containsKey("steamid"));
        draft.saved();
        assertFalse(draft.dirty());
        draft.undo();
        assertTrue(draft.dirty());
        draft.redo();
        assertFalse(draft.dirty());
    }

    @Test void crossingLinksFollowOnlyTheirResolvedTargetAndKeepExternalOffsets() throws Exception {
        var input = create(8, 2, Map.of(), List.of(
            tile("a", 0, 0, new Point[]{point(4,0), point(7,1)}, 8, 0),
            tile("b", 4, 0, point(-4,0), 7, 0)));
        var draft = new SchematicDraft(input, SchematicDraftTest::shape);
        draft.transform(Set.of(1), new Transform(0, false), 2, 0);
        assertEquals(6, ((Point[])draft.at(0,0).config())[0].x);
        assertEquals(7, ((Point[])draft.at(0,0).config())[1].x);
        assertEquals(-6, ((Point)draft.at(6,0).config()).x);
        draft.transform(Set.of(0), new Transform(0, true), -2, 0);
        assertEquals(8, ((Point[])draft.at(-2,0).config())[0].x);
        assertEquals(-7, ((Point[])draft.at(-2,0).config())[1].x);
        assertEquals(-8, ((Point)draft.at(6,0).config()).x);
    }

    @Test void everySizeFacingAndFlipUsesTheSameDoubledCenterForEndpoints() throws Exception {
        int cases = 0;
        for (int size = 1; size <= 4; size++) for (boolean invert : List.of(false,true)) {
            var shape = new Piece.Shape("test", size, false, invert, false);
            for (int facing = 0; facing < 4; facing++) for (int turn = 0; turn < 4; turn++) {
                for (boolean mirror : List.of(false,true)) {
                    var input = create(8, 8, Map.of(), List.of(tile("test", 3, 3, point(3,-1), 7, facing)));
                    var draft = new SchematicDraft(input, name -> shape);
                    var transform = new Transform(turn, mirror);
                    draft.transform(Set.of(0), transform, -5, 7);
                    Piece p = draft.at(-2,10);
                    assertNotNull(p);
                    assertEquals((transform.applyRotation(facing) + (invert && mirror ? 2 : 0)) % 4, p.rotation());
                    var expected = transform.applyPointConfig(3, -1, p.offset());
                    Point point = (Point)p.config();
                    assertEquals(expected.x(), point.x);
                    assertEquals(expected.y(), point.y);
                    cases++;
                }
            }
        }
        assertEquals(256, cases);
    }

    @Test void overlappingOrOversizedStrokeIsAtomicAndUndoesTogether() throws Exception {
        var draft = new SchematicDraft(null, SchematicDraftTest::shape);
        assertThrows(IOException.class, () -> draft.encode(false));
        draft.place(List.of(blank("large", 0, 0), blank("belt", 2, 0)));
        var before = draft.state();
        assertThrows(IllegalArgumentException.class, () -> draft.place(List.of(blank("belt", 3, 0), blank("belt", 1, 1))));
        assertThrows(IllegalArgumentException.class, () -> draft.place(List.of(blank("belt", 128, 0))));
        assertSame(before, draft.state());
        draft.undo();
        assertTrue(draft.state().pieces().isEmpty());
        draft.redo();
        draft.place(List.of(blank("replacement", 2, 0).at(1, 2, 0, 1), blank("belt", 3, 0)));
        assertEquals("replacement", read(draft.encode(false)).tiles.get(1).block);
        draft.undo();
        assertSame(before, draft.state());
    }

    @Test void savedItemUsesItsNameAfterUndoForksTheMapping() throws Exception {
        var draft = new SchematicDraft(create(1, 1, Map.of("contentMap", "{\"0\":{\"other\":0,\"reserved\":1}}"),
            List.of(tile("sorter", 0, 0, null, 0, 0))), SchematicDraftTest::shape);
        var original = draft.at(0, 0);
        var first = new ContentBindings(draft.state(), ref -> fail());
        draft.edit(original.withConfig(5, first.bind(0, "copper", 0)), first.tags());
        draft.saved();
        draft.undo();
        var second = new ContentBindings(draft.state(), ref -> fail());
        draft.edit(original.withConfig(5, second.bind(0, "lead", 1)), second.tags());
        assertEquals(2, ((ContentRef)draft.at(0, 0).config()).id);
        assertTrue(draft.dirty());
        draft.edit(original.withConfig(5, second.bind(0, "copper", 0)), second.tags());
        assertEquals(3, ((ContentRef)draft.at(0, 0).config()).id);
        assertFalse(draft.dirty());
    }

    @Test void editorAndComparisonAcceptTheSamePortableBindings() throws Exception {
        var tags = Map.of("contentMap", "{0:{lead:1,\"模组物品\":7},10:{lead:1}}");
        var state = new SchematicDraft.State(List.of(), tags);
        var bindings = new ContentBindings(state, ref -> fail());
        assertSame(state.tags(), bindings.tags());
        assertEquals("模组物品", bindings.name(contentRef(0, 7)));
        var copper = bindings.bind(0, "copper", 1);
        var edited = create(1, 1, bindings.tags(), List.of());
        assertEquals("copper", edited.contentName(copper));
        assertEquals("模组物品", edited.contentName(contentRef(0, 7)));
        assertEquals("lead", edited.contentName(contentRef(10, 1)));
        var conflict = new SchematicDraft.State(List.of(), Map.of("contentMap", "{0:{lead:1,\"模组物品\":1}}"));
        assertThrows(IllegalArgumentException.class, () -> new ContentBindings(conflict, ref -> fail()));
    }

    @Test void missingOrOutOfRangeBindingsCannotBeReassignedThroughAnotherSorter() throws Exception {
        for (String map : List.of("{}", "{0:{copper:0}}", "{0:{copper:65537,lead:1}}", "{0:{lead:1,copper:-1}}")) {
            var doc = create(2, 1, Map.of("contentMap", map), List.of(
                tile("sorter", 0, 0, contentRef(0, 1), 5, 0), tile("sorter", 1, 0, null, 0, 0)));
            var draft = new SchematicDraft(doc, SchematicDraftTest::shape);
            assertThrows(IllegalArgumentException.class, () -> {
                var bindings = new ContentBindings(draft.state(), ref -> fail());
                bindings.bind(0, "lead", 1);
                bindings.bind(0, "copper", 0);
            }, map);
            assertFalse(draft.dirty());
        }
    }

    @Test void contentIdsAreLocalToTheReceivingFile() throws Exception {
        var receiver = new SchematicDraft(create(1, 1, Map.of(),
            List.of(tile("sorter", 0, 0, contentRef(0, 2), 5, 0))), SchematicDraftTest::shape);
        var foreign = new SchematicDraft(create(1, 1, Map.of("contentMap", "{\"0\":{\"lead\":2}}"),
            List.of(tile("sorter", 0, 0, contentRef(0, 2), 5, 0))), SchematicDraftTest::shape);
        var bindings = new ContentBindings(receiver.state(), ref -> "copper");
        var pasted = bindings.importPieces(foreign.state());
        receiver.paste(pasted, bindings.tags(), -1, 0);
        var result = read(receiver.encode(false));
        assertEquals("copper", result.contentName((ContentRef)result.tiles.getFirst().config));
        assertEquals("lead", result.contentName((ContentRef)result.tiles.getLast().config));
        assertNotEquals(((ContentRef)result.tiles.getFirst().config).id, ((ContentRef)result.tiles.getLast().config).id);
    }

    @Test void nestedReferencesFollowTheReceiverButOpaqueCoordinatesStayUntouched() throws Exception {
        var nested = new Object[]{typedValue(5, contentRef(0, 17)), typedValue(4, "opaque")};
        var foreign = new SchematicDraft(create(2, 1, Map.of("contentMap", "{\"0\":{\"lead\":17}}"), List.of(
            tile("custom", 0, 0, nested, 22, 0), tile("mod-point", 1, 0, point(-7, 4), 12, 0))),
            SchematicDraftTest::shape);
        var receiver = new SchematicDraft(create(2, 1, Map.of("contentMap", "{\"0\":{\"lead\":88}}"),
            List.of(tile("a", 0, 0, null, 0, 0))), SchematicDraftTest::shape);
        var bindings = new ContentBindings(receiver.state(), ref -> fail());
        var mapped = bindings.importPieces(foreign.state());
        receiver.paste(mapped, bindings.tags(), 1, 0);
        receiver.transform(Set.of(1,2), new Transform(1, false), 0, 0);
        var result = read(receiver.encode(false));
        var array = (Object[])result.tiles.get(1).config;
        assertEquals(88, ((ContentRef)((TypedValue)array[0]).value).id);
        assertEquals("opaque", ((TypedValue)array[1]).value);
        assertTrue(Piece.sameValue(point(-7,4), result.tiles.get(2).config));
    }

    @Test void unrepresentableProgramOrLinkLeavesTheRevisionIntact() throws Exception {
        var draft = new SchematicDraft(create(1, 1, Map.of(),
            List.of(tile("micro-processor", 0, 0, null, 0, 0))), SchematicDraftTest::shape);
        var piece = draft.at(0,0);
        assertThrows(IOException.class, () -> piece.program("x".repeat(102401), List.of()));
        assertThrows(IOException.class, () -> piece.program("end", List.of(logicLink("m", 32768, 0))));
        assertSame(piece, draft.at(0,0));
        assertFalse(draft.dirty());
    }

    @Test void dictionaryUsesSignedNativeIndices() throws Exception {
        var draft = new SchematicDraft(null, SchematicDraftTest::shape);
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < 128; i++) pieces.add(blank("b" + i, i, 0));
        draft.place(pieces);
        assertEquals(128, read(draft.encode(false)).tiles.size());
        draft.place(List.of(blank("extra", 0, 1)));
        assertThrows(IOException.class, () -> draft.encode(false));
    }
}
