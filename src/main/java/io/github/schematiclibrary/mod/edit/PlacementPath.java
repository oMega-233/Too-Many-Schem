package io.github.schematiclibrary.mod.edit;

import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.struct.PQueue;
import mindustry.input.Placement;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Consume native pooled points synchronously. Only copied coordinates leave DraftPlacement. */
final class PlacementPath {
    private static final int nodeLimit = 1000;
    private record Step(Point2 point, int direction, int cost, int score, Step parent) {}

    static List<Point2> between(int x, int y, int endX, int endY, int size, boolean rectangle,
                                boolean diagonal, boolean pathfinding, Predicate<Point2> allowed) {
        if (diagonal) {
            // The conveyor branch of pathfindLine runs A* on Vars.world. Its other branch is pure geometry.
            if (!pathfinding) return Placement.pathfindLine(false, x, y, endX, endY).list();
            var route = route(x, y, endX, endY, allowed);
            if (!route.isEmpty()) return route;
        } else if (rectangle) {
            return Placement.normalizeRectangle(x, y, endX, endY, size).list();
        }
        return Placement.normalizeLine(x, y, endX, endY).list();
    }

    /** Keep the same cardinal neighbor order and turn cost as Placement.astar. A draft has no floors. */
    private static List<Point2> route(int x, int y, int endX, int endY, Predicate<Point2> allowed) {
        var frontier = new PQueue<Step>(10, Comparator.comparingInt(Step::score));
        var seen = new HashSet<Point2>();
        Point2 start = new Point2(x, y);
        seen.add(start);
        frontier.add(new Step(start, -1, 0, 0, null));
        for (int count = 0; !frontier.empty() && count < nodeLimit; count++) {
            var step = frontier.poll();
            if (step.point.x == endX && step.point.y == endY) {
                var result = new ArrayList<Point2>();
                for (var p = step; p != null; p = p.parent) result.add(p.point);
                Collections.reverse(result);
                return result;
            }
            for (int dir = 0; dir < 4; dir++) {
                int nx = step.point.x + Geometry.d4x(dir), ny = step.point.y + Geometry.d4y(dir);
                var next = new Point2(nx, ny);
                if (!seen.add(next) || !allowed.test(next)) continue;
                int cost = step.cost + (step.parent == null || step.direction == dir ? 1 : 8);
                int score = cost + Math.abs(nx-endX) + Math.abs(ny-endY);
                frontier.add(new Step(next, dir, cost, score, step));
            }
        }
        return List.of();
    }

    /** Placement.calculateNodes hardcodes Build.validPlace against the active map and team. */
    static List<Point2> spaced(List<Point2> path, Predicate<Point2> allowed,
                               BiPredicate<Point2, Point2> linked) {
        var anchors = new ArrayList<Point2>();
        for (int i = 0; i < path.size(); i++) {
            Point2 p = path.get(i);
            if (i == 0 || i == path.size()-1 || allowed.test(p)) anchors.add(p);
        }
        var result = new ArrayList<Point2>();
        for (int i = 0; i < anchors.size();) {
            Point2 here = anchors.get(i);
            result.add(here);
            int next = i+1;
            for (int j = anchors.size()-1; j > i; j--) {
                if (linked.test(here, anchors.get(j))) {
                    next = j;
                    break;
                }
            }
            i = next;
        }
        return result;
    }
}
