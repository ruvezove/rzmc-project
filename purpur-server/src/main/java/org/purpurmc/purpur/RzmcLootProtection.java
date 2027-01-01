package org.purpurmc.purpur;

import net.minecraft.core.BlockPos;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public final class RzmcLootProtection {
    private RzmcLootProtection() {}

    public static boolean isUnopened(boolean hasLootTable, long lastFill) {
        return hasLootTable && lastFill < 0;
    }

    public static boolean protects(Level level, BlockPos pos, BlockState state) {
        if (!RzmcConfig.rzmcProtectUnopenedLoot || !state.hasBlockEntity()) return false;
        if (!(level.getBlockEntity(pos) instanceof RandomizableContainer container)) return false;
        var refill = container.lootableData();
        return isUnopened(container.getLootTable() != null, refill == null ? -1 : refill.getLastFill());
    }
}
