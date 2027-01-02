package io.papermc.paper.antixray;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Material identity for future, independently verified per-block structure provenance.
 * This helper never infers origin from material, authorizes visibility, or modifies a block state.
 */
final class NativeStructureMaterialEvidence {
    enum Origin { UNKNOWN, PLAYER_PLACED, MINESHAFT, DUNGEON, GEODE }

    private NativeStructureMaterialEvidence() {}

    static boolean matches(BlockState state, Origin origin) {
        if (state == null || origin == null) return false;
        var block = state.getBlock();
        return switch (origin) {
            case UNKNOWN, PLAYER_PLACED -> false;
            case MINESHAFT -> block == Blocks.OAK_PLANKS || block == Blocks.OAK_LOG || block == Blocks.OAK_FENCE
                || block == Blocks.DARK_OAK_PLANKS || block == Blocks.DARK_OAK_LOG || block == Blocks.DARK_OAK_FENCE
                || block == Blocks.RAIL || block == Blocks.POWERED_RAIL || block == Blocks.DETECTOR_RAIL || block == Blocks.ACTIVATOR_RAIL
                || block == Blocks.COBWEB || block == Blocks.IRON_CHAIN || block == Blocks.WALL_TORCH || block == Blocks.SPAWNER || block == Blocks.CHEST;
            case DUNGEON -> block == Blocks.COBBLESTONE || block == Blocks.MOSSY_COBBLESTONE || block == Blocks.SPAWNER || block == Blocks.CHEST;
            case GEODE -> block == Blocks.SMOOTH_BASALT || block == Blocks.CALCITE || block == Blocks.AMETHYST_BLOCK
                || block == Blocks.BUDDING_AMETHYST || block == Blocks.SMALL_AMETHYST_BUD || block == Blocks.MEDIUM_AMETHYST_BUD
                || block == Blocks.LARGE_AMETHYST_BUD || block == Blocks.AMETHYST_CLUSTER;
        };
    }
}
