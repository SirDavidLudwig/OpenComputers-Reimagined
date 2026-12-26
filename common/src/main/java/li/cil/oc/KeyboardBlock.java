package li.cil.oc;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class KeyboardBlock extends FaceAttachedHorizontalDirectionalBlock {
    KeyboardBlock(Properties properties) { super(properties); }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACE, FACING);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean alongX = state.getValue(FACING).getAxis() == net.minecraft.core.Direction.Axis.X;
        return switch (getConnectedDirection(state)) {
            case NORTH -> box(1, 4, 15, 15, 12, 16);
            case SOUTH -> box(1, 4, 0, 15, 12, 1);
            case EAST -> box(0, 4, 1, 1, 12, 15);
            case WEST -> box(15, 4, 1, 16, 12, 15);
            case UP -> alongX ? box(4, 0, 1, 12, 1, 15) : box(1, 0, 4, 15, 1, 12);
            case DOWN -> alongX ? box(4, 15, 1, 12, 16, 15) : box(1, 15, 4, 15, 16, 12);
        };
    }
}
