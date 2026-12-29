package li.cil.oc.world.level.block;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.client.resources.sounds.CaseSound;
import li.cil.oc.world.item.WrenchItem;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.RobotEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

public final class RobotBlock extends HorizontalDirectionalBlock implements EntityBlock {
    private static final VoxelShape SHAPE = Block.box(2, 1, 2, 14, 15, 14);

    public RobotBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return RedstoneBlock.output(level, pos, side);
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return getSignal(state, level, pos, side);
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof RobotEntity robot) robot.sample();
    }

    @Override public RobotEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RobotEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (type != OCBlockEntityTypes.ROBOT.get()) return null;
        if (level.isClientSide()) return (world, pos, current, entity) -> {
            var feedback = ((RobotEntity)entity).feedback;
            if (feedback.powered()) CaseSound.hum(feedback);
        };
        return (world, pos, current, entity) -> ((RobotEntity)entity).computer().scheduleTick();
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        // An assembled robot drops its packed chassis during removal, even with the wrong tool.
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof RobotEntity robot && robot.assembled())
            return List.of();
        return super.getDrops(state, params);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof RobotEntity chassis) {
            var computer = chassis.computer();
            if (player.isShiftKeyDown()) computer.toggle();
            else if (!chassis.assembled() && player.getMainHandItem().getItem() instanceof WrenchItem)
                MenuRegistry.openExtendedMenu(server, computer);
            else MenuRegistry.openExtendedMenu(server, chassis);
        }
        return InteractionResult.SUCCESS;
    }
}
