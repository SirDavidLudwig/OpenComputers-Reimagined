package li.cil.oc.world.level.block;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.client.resources.sounds.CaseSound;
import li.cil.oc.config.OCConfig;
import li.cil.oc.world.level.block.entity.ComputerCaseEntity;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.RedstoneEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.phys.BlockHitResult;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

public final class ComputerCaseBlock extends HorizontalDirectionalBlock implements EntityBlock {
    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return level.getBlockEntity(pos) instanceof RedstoneEntity rs ? rs.signal(direction.getOpposite()) : 0;
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return getSignal(state, level, pos, direction);
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof RedstoneEntity rs) rs.sample();
    }

    public final int tier;

    public ComputerCaseBlock(Properties properties, int tier) {
        super(properties);
        this.tier = tier;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LIT);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ComputerCaseEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (type != OCBlockEntityTypes.COMPUTER_CASE.get()) return null;
        if (!state.getValue(LIT) && (level.isClientSide() || tier == 4 ||
                OCConfig.UNLIMITED_POWER.get() || OCConfig.ENERGY_PER_TICK.get() == 0)) return null;
        if (level.isClientSide()) return (world, pos, current, entity) -> CaseSound.hum((ComputerCaseEntity) entity);
        return (world, pos, current, entity) -> ((ComputerCaseEntity) entity).scheduleTick();
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (!player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ComputerCaseEntity computer) {
            if (player.isShiftKeyDown()) computer.toggle();
            else if (player instanceof ServerPlayer server) MenuRegistry.openExtendedMenu(server, computer);
        }
        return InteractionResult.SUCCESS;
    }
}
