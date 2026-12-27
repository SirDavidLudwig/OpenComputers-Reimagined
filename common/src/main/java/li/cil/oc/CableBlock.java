package li.cil.oc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

final class CableBlock extends PipeBlock implements EntityBlock {
    @Override public WiredEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WiredEntity(pos, state);
    }

    CableBlock(Properties properties) {
        super(4, properties);
        var state = defaultBlockState();
        for (var property : PROPERTY_BY_DIRECTION.values()) state = state.setValue(property, false);
        registerDefaultState(state);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        PROPERTY_BY_DIRECTION.values().forEach(builder::add);
    }

    static boolean connects(BlockState state, Direction side, BlockState other) {
        return port(state, side, other) && port(other, side.getOpposite(), state);
    }

    private static boolean port(BlockState state, Direction side, BlockState other) {
        return switch (state.getBlock()) {
            case CableBlock ignored -> true;
            case DiskDriveBlock ignored -> true;
            case ComputerCaseBlock ignored -> side != state.getValue(FACING);
            case ScreenBlock ignored -> side != ScreenBlock.front(state) || other.getBlock() instanceof KeyboardBlock;
            case KeyboardBlock ignored -> KeyboardBlock.port(state, side);
            default -> false;
        };
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state = defaultBlockState();
        for (var side : Direction.values()) {
            var other = context.getLevel().getBlockState(context.getClickedPos().relative(side));
            state = state.setValue(PROPERTY_BY_DIRECTION.get(side), connects(state, side, other));
        }
        return state;
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader world, ScheduledTickAccess ticks,
                                                BlockPos pos, Direction side, BlockPos neighborPos,
                                                BlockState neighbor, RandomSource random) {
        return state.setValue(PROPERTY_BY_DIRECTION.get(side), connects(state, side, neighbor));
    }
}
