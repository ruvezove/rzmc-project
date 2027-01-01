package org.purpurmc.purpur.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class NativeBlockUsePolicy {
    private NativeBlockUsePolicy() {}

    public static int delay(BlockState state, Level level, BlockPos pos, ItemStack item, InteractionHand hand) {
        var block = state.getBlock();
        if (block instanceof DoorBlock door) return door.type().canOpenByHand() ? 8 : 0;
        if (block instanceof TrapDoorBlock trapdoor) return trapdoor.rzmcCanOpenByHand() ? 8 : 0;
        if (block instanceof FenceGateBlock) return 8;
        if (block instanceof JukeboxBlock) {
            return state.getValue(JukeboxBlock.HAS_RECORD)
                ? (hand == InteractionHand.MAIN_HAND ? 4 : 0)
                : (item.has(DataComponents.JUKEBOX_PLAYABLE) ? 4 : 0);
        }
        if (block instanceof LeverBlock || block instanceof ButtonBlock || block instanceof ComparatorBlock
            || block instanceof RepeaterBlock || block instanceof AbstractBedBlock || block instanceof AbstractChestBlock<?>
            || block instanceof ChiseledBookShelfBlock) {
            return 4;
        }
        if (state.hasBlockEntity() && level.getBlockEntity(pos) instanceof Container) return 4;
        return state.getMenuProvider(level, pos) != null ? 4 : 0;
    }
}
