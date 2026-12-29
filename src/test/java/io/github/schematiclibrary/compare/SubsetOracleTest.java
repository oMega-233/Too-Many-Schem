package io.github.schematiclibrary.compare;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class SubsetOracleTest {
    @Test
    void completeSearchAgreesWithIndependentTinyGridEnumeration() {
        Random random = new Random(813042L);
        for (int trial = 0; trial < 300; trial++) {
            int smallerCount = 1 + random.nextInt(4);
            int largerCount = smallerCount + 1 + random.nextInt(2);
            List<Tile> smaller = randomTiles(random, smallerCount);
            List<Tile> larger = randomTiles(random, largerCount);
            if ((trial & 1) == 0) {
                Transform transform = new Transform(random.nextInt(4), random.nextBoolean(),
                    2 * random.nextInt(3), 2 * random.nextInt(3));
                larger = new ArrayList<>();
                for (Tile tile : smaller) {
                    Transform.Point point = transform.applyHalf(tile.x() * 2, tile.y() * 2);
                    larger.add(new Tile(tile.name(), point.x() / 2, point.y() / 2));
                }
                Set<String> occupied = new HashSet<>();
                for (Tile tile : larger) occupied.add(tile.x() + "," + tile.y());
                while (larger.size() < largerCount) {
                    int x = random.nextInt(9) - 3, y = random.nextInt(9) - 3;
                    if (occupied.add(x + "," + y)) larger.add(new Tile(random.nextBoolean() ? "a" : "b", x, y));
                }
            }
            boolean expected = oracle(smaller, larger);
            MatchIndex.Result found = MatchIndex.compareAll(
                List.of(prepared("small", smaller), prepared("large", larger)),
                new SearchOptions(2));
            assertEquals(expected, !found.near().isEmpty(), "trial=" + trial);
        }
    }

    private static boolean oracle(List<Tile> small, List<Tile> large) {
        for (int mirrored = 0; mirrored < 2; mirrored++) for (int turn = 0; turn < 4; turn++) {
            Transform direction = new Transform(turn, mirrored == 1);
            List<Tile> oriented = new ArrayList<>();
            for (Tile tile : small) {
                Transform.Point mapped = direction.applyVector(tile.x(), tile.y());
                oriented.add(new Tile(tile.name(), mapped.x(), mapped.y()));
            }
            for (Tile source : oriented) for (Tile target : large) {
                if (!source.name().equals(target.name())) continue;
                int dx = target.x() - source.x(), dy = target.y() - source.y();
                Set<Tile> available = new HashSet<>(large);
                boolean all = true;
                for (Tile tile : oriented) {
                    if (!available.remove(new Tile(tile.name(), tile.x() + dx, tile.y() + dy))) {
                        all = false;
                        break;
                    }
                }
                if (all) return true;
            }
        }
        return false;
    }

    private static List<Tile> randomTiles(Random random, int count) {
        List<Tile> result = new ArrayList<>();
        Set<String> occupied = new HashSet<>();
        while (result.size() < count) {
            int x = random.nextInt(6), y = random.nextInt(6);
            if (occupied.add(x + "," + y)) result.add(new Tile(random.nextBoolean() ? "a" : "b", x, y));
        }
        return result;
    }

    private static Prepared prepared(String id, List<Tile> source) {
        List<Prepared.Variant> variants = new ArrayList<>();
        for (int mirrored = 0; mirrored < 2; mirrored++) for (int turn = 0; turn < 4; turn++) {
            Transform direction = new Transform(turn, mirrored == 1);
            List<Prepared.Building> tiles = new ArrayList<>();
            for (int i = 0; i < source.size(); i++) {
                Tile original = source.get(i);
                Transform.Point mapped = direction.applyHalf(original.x() * 2, original.y() * 2);
                tiles.add(new Prepared.Building(i, original.name(), mapped.x(), mapped.y(), null, ""));
            }
            variants.add(new Prepared.Variant(direction, tiles));
        }
        return new Prepared(id, "", variants);
    }

    private record Tile(String name, int x, int y) { }
}
