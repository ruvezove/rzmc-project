package org.purpurmc.purpur.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.ComposterBlock;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class NativeBlockUsePolicy {
    private NativeBlockUsePolicy() {}

    public static int delay(BlockState state, Level level, BlockPos pos, Player player, ItemStack item, InteractionHand hand, Direction face) {
        var block = state.getBlock();
        if (block instanceof DoorBlock door) return door.type().canOpenByHand() ? 8 : 0;
        if (block instanceof TrapDoorBlock trapdoor) return trapdoor.rzmcCanOpenByHand() ? 8 : 0;
        if (block instanceof FenceGateBlock) return 8;
        if (block instanceof NoteBlock) return item.is(ItemTags.NOTE_BLOCK_TOP_INSTRUMENTS) && face == Direction.UP ? 0 : 4;
        if (block instanceof DaylightDetectorBlock) return player.mayBuild() ? 4 : 0;
        if (block instanceof RedstoneWireBlock) return player.mayBuild() && RedstoneWireBlock.rzmcCanChangeShape(state) ? 4 : 0;
        if (block instanceof ComposterBlock) {
            int fill = state.getValue(ComposterBlock.LEVEL);
            return fill == ComposterBlock.READY || (fill < ComposterBlock.READY && item.has(DataComponents.COMPOSTABLE)) ? 2 : 0;
        }
        if (block instanceof FlowerPotBlock) return 4;
        if (block instanceof RespawnAnchorBlock) {
            int charge = state.getValue(RespawnAnchorBlock.CHARGE);
            if (charge < RespawnAnchorBlock.MAX_CHARGES && hand == InteractionHand.MAIN_HAND
                && !item.is(Items.GLOWSTONE) && player.getOffhandItem().is(Items.GLOWSTONE)) return 0;
            return charge > 0 || item.is(Items.GLOWSTONE) ? 4 : 0;
        }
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
