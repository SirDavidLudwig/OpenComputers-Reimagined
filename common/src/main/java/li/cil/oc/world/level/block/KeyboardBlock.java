package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.WiredEntity;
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

import java.util.List;

public final class KeyboardBlock extends FaceAttachedHorizontalDirectionalBlock implements EntityBlock {
    @Override public WiredEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WiredEntity(pos, state);
    }

    public KeyboardBlock(Properties properties) { super(properties); }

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
        if (support.getBlock() instanceof ScreenBlock && ScreenBlock.front(support) == direction) return false;
        return super.canSurvive(state, level, pos);
    }

    static boolean port(BlockState state, Direction side) {
        var normal = getConnectedDirection(state);
        return side != normal && (!normal.getAxis().isVertical() || side != state.getValue(FACING).getOpposite());
    }

    // Preserve the original screen priority, then try the two side connections.
    public static List<Direction> preferredScreens(BlockState state) {
        var support = getConnectedDirection(state).getOpposite();
        var facing = state.getValue(FACING);
        var left = facing.getCounterClockWise();
        var right = facing.getClockWise();
        return support.getAxis().isVertical() ? List.of(support, facing, left, right)
                : List.of(support, Direction.UP, Direction.DOWN, left, right);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        for (var side : preferredScreens(state)) {
            var target = pos.relative(side);
            if (level.isLoaded(target) && level.getBlockState(target).getBlock() instanceof ScreenBlock)
                return ScreenBlock.open(level, target, player);
        }
        return InteractionResult.PASS;
    }
}
