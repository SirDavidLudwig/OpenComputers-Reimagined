package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.InterfaceEntity;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;

public final class InterfaceBlock extends Block implements EntityBlock {
    InterfaceBlock(Properties properties) { super(properties); }

    @Override public InterfaceEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new InterfaceEntity(pos,state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || !state.is(OCBlocks.ADAPTER.get()) || type != OCBlockEntityTypes.INTERFACE.get()) return null;
        return (world,pos,current,entity) -> {
            if (world.getGameTime() % 20 == 0) ((InterfaceEntity)entity).refresh();
        };
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof InterfaceEntity device) device.refresh();
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                   Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.mayBuild() || player.isSpectator() || !state.is(OCBlocks.ADAPTER.get())
                || !InterfaceEntity.accepts(stack)) return InteractionResult.PASS;
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof InterfaceEntity device) device.install(player,stack);
        return InteractionResult.SUCCESS;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!player.mayBuild() || player.isSpectator() || !state.is(OCBlocks.ADAPTER.get())) return InteractionResult.PASS;
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof InterfaceEntity device) device.eject();
        return InteractionResult.SUCCESS;
    }
}
