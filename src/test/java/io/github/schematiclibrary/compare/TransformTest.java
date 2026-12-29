package io.github.schematiclibrary.compare;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class TransformTest {
    @Test
    void allEightOrientationsComposeAndInvertOnHalfTileCoordinates() {
        Transform identity = new Transform(0, false);
        for (int m1 = 0; m1 < 2; m1++) for (int r1 = 0; r1 < 4; r1++) {
            Transform first = new Transform(r1, m1 == 1, 6, -4);
            assertEquals(identity, first.then(first.inverse()));
            assertEquals(identity, first.inverse().then(first));
            for (int m2 = 0; m2 < 2; m2++) for (int r2 = 0; r2 < 4; r2++) {
                Transform second = new Transform(r2, m2 == 1, -8, 10);
                Transform.Point point = new Transform.Point(3, -5);
                assertEquals(second.applyHalf(first.applyHalf(point.x(), point.y()).x(),
                        first.applyHalf(point.x(), point.y()).y()),
                    first.then(second).applyHalf(point.x(), point.y()));
            }
        }
    }

    @Test
    void invertedBlocksOnlyReverseUnderReflection() {
        for (int turn = 0; turn < 4; turn++) for (int facing = 0; facing < 4; facing++) {
            assertEquals((facing + turn) & 3, new Transform(turn, false).applyRotation(facing, true));
            var mirror = new Transform(turn, true);
            assertEquals((turn + 2 - facing) & 3, mirror.applyRotation(facing, false));
            assertEquals((turn - facing) & 3, mirror.applyRotation(facing, true));
        }
    }

    @Test
    void evenSizedBuildingPointConfigAccountsForItsHalfTileCentre() {
        Transform quarterTurn = new Transform(1, false);
        assertEquals(new Transform.Point(1, 1), quarterTurn.applyPointConfig(1, 0, 1));
        assertEquals(new Transform.Point(0, 1), quarterTurn.applyPointConfig(1, 0, 0));
        assertEquals(new Transform.Point(0, 0), new Transform(0, true).applyPointConfig(1, 0, 1));
    }
}
