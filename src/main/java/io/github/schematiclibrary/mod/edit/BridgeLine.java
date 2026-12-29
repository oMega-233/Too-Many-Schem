package io.github.schematiclibrary.mod.edit;

import io.github.mindustrysim.MschSchematic;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.ItemBridge;

import java.util.*;

/**
 * Placement.calculateBridges checks campaign unlocks and live buildings, then restarts after
 * impossible gaps. A draft uses its own occupancy and must reject the whole stroke on a gap.
 */
final class BridgeLine {
    private static final int normal = 3, junction = 30, bridge = 200, skipped = 5;
    private static final int impossible = Integer.MAX_VALUE / 2;

    /**
     * A position can be reached by a regular step or as a bridge endpoint. Keeping both
     * costs lets two adjacent spans share the middle endpoint. Never publish a partial line.
     */
    static List<Piece> connect(List<Piece> plans, boolean[] walkable, boolean[] endpoints,
                               Block transport, Block replacement) {
        int count = plans.size();
        int[] walk = new int[count], span = new int[count], from = new int[count];
        Arrays.fill(from, -1);
        for (int i = 0; i < count; i++) {
            int cost = plans.get(i).shape().name().equals(transport.name) ? normal : junction;
            int previous = i == 0 ? 0 : Math.min(walk[i-1], span[i-1]);
            walk[i] = walkable[i] ? previous + cost : impossible;
            span[i] = impossible;
            if (!endpoints[i]) continue;
            span[i] = previous + bridge;
            int penalty = 0;
            for (int j = i-2; j >= 0; j--) {
                if (!reachable(replacement, plans.get(j), plans.get(i))) break;
                if (walkable[j+1]) penalty += skipped;
                int crossing = span[j] + bridge + penalty;
                if (crossing < span[i]) {
                    span[i] = crossing;
                    from[i] = j;
                }
            }
        }
        if (Math.min(walk[count-1], span[count-1]) >= impossible) return List.of();
        var result = new ArrayList<Piece>();
        var shape = NativeLayout.shape(replacement);
        Piece target = null;
        for (int i = count-1; i >= 0;) {
            Piece p = plans.get(i);
            if (target != null || span[i] < walk[i]) {
                var link = target != null && replacement instanceof ItemBridge
                    ? MschSchematic.point(target.x()-p.x(), target.y()-p.y()) : null;
                result.add(new Piece(p.id(), shape, p.x(), p.y(), replacement.planRotation(p.rotation()),
                    link == null ? 0 : 7, link));
                if (from[i] >= 0) {
                    target = p;
                    i = from[i];
                    continue;
                }
                target = null;
            } else result.add(p);
            i--;
        }
        Collections.reverse(result);
        return result;
    }

    private static boolean reachable(Block bridge, Piece from, Piece to) {
        if (bridge instanceof ItemBridge b) return b.positionsValid(from.x(), from.y(), to.x(), to.y());
        return bridge instanceof DirectionBridge b && b.positionsValid(from.x(), from.y(), to.x(), to.y());
    }
}
