package io.papermc.paper.antixray;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

/**
 * Identifies only ordinary native water/lava blocks for the evidence model.
 * The caller retains the exact original BlockState (including all flow properties).
 * This does not authorize disclosure, inspect a world, or create a substitute state.
 */
final class NativeOrdinaryFluidEvidence {
    private NativeOrdinaryFluidEvidence() {}

    static ContextualFluidGrouping.FluidKind kindOrNull(BlockState state) {
        var block=state.getBlock();
        if(block==Blocks.WATER) {
            var fluid=state.getFluidState().getType();
            if(fluid==Fluids.WATER||fluid==Fluids.FLOWING_WATER)return ContextualFluidGrouping.FluidKind.WATER;
        }else if(block==Blocks.LAVA) {
            var fluid=state.getFluidState().getType();
            if(fluid==Fluids.LAVA||fluid==Fluids.FLOWING_LAVA)return ContextualFluidGrouping.FluidKind.LAVA;
        }
        return null;
    }
}
