package io.github.schematiclibrary.mod.inspect;

import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;

/** Explicit bridge eligibility shared by native preview arcs and draft configuration. */
public final class BridgeLinks {
    private BridgeLinks() {}

    public static boolean valid(ItemBridge from, int x, int y, Block target, int tx, int ty, boolean reciprocal) {
        if (reciprocal || !(target instanceof ItemBridge to) || x == tx && y == ty) return false;
        if (from.linkSameType ? from != to : !(from.hasItems && to.hasItems || from.hasLiquids && to.hasLiquids)) return false;
        return from.positionsValid(x, y, tx, ty, Math.max(from.range, to.range));
    }
}
