package li.cil.oc;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.core.device.DisplayTier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

final class ScreenBlock extends HorizontalDirectionalBlock implements EntityBlock {
    // Keep "facing" as yaw for existing saves. NORTH is the original neutral pitch.
    static final EnumProperty<Direction> PITCH = EnumProperty.create("pitch", Direction.class,
            Direction.NORTH, Direction.UP, Direction.DOWN);
    final DisplayTier tier;

    ScreenBlock(Properties properties, int tier) {
        super(properties);
        this.tier = DisplayTier.values()[tier - 1];
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PITCH, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PITCH);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var look = context.getNearestLookingDirection();
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(PITCH, look.getAxis().isVertical() ? look.getOpposite() : Direction.NORTH);
    }

    static Direction front(BlockState state) {
        var pitch = state.getValue(PITCH);
        return pitch == Direction.NORTH ? state.getValue(FACING) : pitch;
    }

    @Override public ScreenEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ScreenEntity(pos, state);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        return open(level, pos, player);
    }

    static InteractionResult open(Level level, BlockPos pos, Player player) {
        if (pos == null || !player.getMainHandItem().isEmpty() || !player.mayBuild() || player.isSpectator())
            return InteractionResult.PASS;
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof ScreenEntity screen)
            MenuRegistry.openExtendedMenu(server, screen);
        return InteractionResult.SUCCESS;
    }
}
