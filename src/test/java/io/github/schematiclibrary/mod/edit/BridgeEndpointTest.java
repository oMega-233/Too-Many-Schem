package io.github.schematiclibrary.mod.edit;

import arc.math.geom.Point2;
import io.github.mindustrysim.MschSchematic;
import io.github.mindustrysim.MschSchematic.Point;
import io.github.schematiclibrary.compare.Transform;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.mindustrysim.MschSchematic.*;
import static org.junit.jupiter.api.Assertions.*;

final class BridgeEndpointTest {
    private static final Piece.Shape bridge = new Piece.Shape("bridge-conveyor", 1, true, false, false, true);

    @Test void unlinkedPointIsNeitherDrawnNorTransformed() throws Exception {
        Point2 unlinked = Point2.unpack(-1).sub(47, 161);
        var config = point(unlinked.x, unlinked.y);
        for (int turns = 0; turns < 4; turns++) for (boolean mirror : List.of(false, true)) {
            var input = create(1, 1, Map.of(), List.of(tile(bridge.name(), 0, 0, config, 7, 0)));
            var draft = new SchematicDraft(input, name -> bridge);
            draft.transform(Set.of(0), new Transform(turns, mirror), -3, 7);
            assertFalse(draft.at(-3,7).hasEndpoint());
            var saved = MschSchematic.read(draft.encode(false)).tiles.getFirst();
            assertTrue(Piece.sameValue(config, saved.config));
        }
    }

    @Test void negativeExternalLinksAndOtherBlocksStillTransform() throws Exception {
        for (var offset : List.of(point(-4, 0), point(0, -4), point(-3, -2))) {
            var shape = offset.x == 0 || offset.y == 0 ? bridge :
                new Piece.Shape("mass-driver", 3, false, false, false);
            var piece = new Piece(0, shape, 0, 0, 0, 7, offset);
            assertTrue(piece.hasEndpoint());
            var rotated = (Point)piece.mapLinks((x, y) -> point(-y, x)).config();
            assertEquals(-offset.y, rotated.x);
            assertEquals(offset.x, rotated.y);
        }
    }
}
