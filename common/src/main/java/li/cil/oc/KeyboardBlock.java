package li.cil.oc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class KeyboardBlock extends FaceAttachedHorizontalDirectionalBlock implements EntityBlock {
    @Override public WiredEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WiredEntity(pos, state);
    }

    KeyboardBlock(Properties properties) { super(properties); }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACE, FACING);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean alongX = state.getValue(FACING).getAxis() == Direction.Axis.X;
        return switch (getConnectedDirection(state)) {
            case NORTH -> box(1, 4, 15, 15, 12, 16);
            case SOUTH -> box(1, 4, 0, 15, 12, 1);
            case EAST -> box(0, 4, 1, 1, 12, 15);
            case WEST -> box(15, 4, 1, 16, 12, 15);
            case UP -> alongX ? box(4, 0, 1, 12, 1, 15) : box(1, 0, 4, 15, 1, 12);
            case DOWN -> alongX ? box(4, 15, 1, 12, 16, 15) : box(1, 15, 4, 15, 16, 12);
        };
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        var direction = getConnectedDirection(state);
        var support = level.getBlockState(pos.relative(direction.getOpposite()));
        if (support.getBlock() instanceof ScreenBlock && support.getValue(FACING) == direction) return false;
        return super.canSurvive(state, level, pos);
    }

    static boolean port(BlockState state, Direction side) {
        var normal = getConnectedDirection(state);
        return side != normal && (!normal.getAxis().isVertical() || side != state.getValue(FACING).getOpposite());
    }

    static BlockPos screen(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return null;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof KeyboardBlock)) return null;
        var normal = getConnectedDirection(state);
        var support = pos.relative(normal.getOpposite());
        if (isScreen(level, support)) return support;
        if (normal.getAxis().isVertical()) {
            var front = pos.relative(state.getValue(FACING));
            return isScreen(level, front) ? front : null;
        }
        if (isScreen(level, pos.above())) return pos.above();
        return isScreen(level, pos.below()) ? pos.below() : null;
    }

    private static boolean isScreen(Level level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).getBlock() instanceof ScreenBlock;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        return ScreenBlock.open(level, screen(level, pos), player);
    }
}
