package li.cil.oc.world.level.block;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.client.resources.sounds.CaseSound;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.RackEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

public final class RackBlock extends HorizontalDirectionalBlock implements EntityBlock {
    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return RedstoneBlock.output(level, pos, direction);
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return getSignal(state, level, pos, direction);
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof RackEntity rack)
            for (int i = 0; i < RackEntity.BAYS; i++) if (rack.blade(i) != null) rack.blade(i).sample();
    }

    public RackBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override public RackEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RackEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (type != OCBlockEntityTypes.RACK.get()) return null;
        if (level.isClientSide()) return (world, pos, current, entity) -> {
            var rack = (RackEntity) entity;
            rack.tickDrawers();
            for (int i = 0; i < RackEntity.BAYS; i++) if (rack.status(i) == 2) {
                CaseSound.hum(rack.feedback(i));
                break;
            }
        };
        return (world, pos, current, entity) -> ((RackEntity) entity).scheduleTick();
    }

    public static int bay(BlockState state, BlockPos pos, Direction face, net.minecraft.world.phys.Vec3 location) {
        if (face != state.getValue(FACING)) return -1;
        double x = face.getAxis() == Direction.Axis.X ? location.z - pos.getZ() : location.x - pos.getX();
        double y = (location.y - pos.getY()) * 16;
        return x >= 1/16.0 && x < 15/16.0 && y > 2 && y <= 14 ? (int) ((14 - y) / 3) : -1;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof RackEntity rack
                && player instanceof ServerPlayer server) {
            int bay = bay(state, pos, hit.getDirection(), hit.getLocation());
            if (bay >= 0) {
                if (player.isShiftKeyDown() && rack.drive(bay) != null) {
                    rack.drive(bay).eject(0);
                    return InteractionResult.SUCCESS;
                }
                if (rack.pair(bay, server) || rack.open(bay, server)) return InteractionResult.SUCCESS;
            }
            MenuRegistry.openExtendedMenu(server, rack);
        }
        return InteractionResult.SUCCESS;
    }
}
