package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.RackEntity;
import li.cil.oc.world.level.block.entity.RedstoneEntity;
import li.cil.oc.world.level.block.entity.RobotEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.redstone.Orientation;

public final class RedstoneBlock extends Block implements EntityBlock {
    public RedstoneBlock(Properties properties) { super(properties); }

    @Override public RedstoneEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RedstoneEntity(pos, state);
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return output(level, pos, direction);
    }

    static int output(BlockGetter level, BlockPos pos, Direction direction) {
        // Sampling a solid neighbor can query this position during block entity registration.
        // Never ask Minecraft to create a second copy while the first is still joining.
        var source = level instanceof Level world
                ? world.getChunkAt(pos).getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
                : level.getBlockEntity(pos);
        if (source instanceof RedstoneEntity rs) return rs.signal(direction.getOpposite());
        if (source instanceof RobotEntity robot) return robot.signal(direction.getOpposite());
        int strength = 0;
        if (source instanceof RackEntity rack) {
            for (int i = 0; i < RackEntity.BAYS; i++) {
                var blade = rack.blade(i);
                if (blade != null) strength = Math.max(strength, blade.signal(direction.getOpposite()));
            }
        }
        return strength;
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return getSignal(state, level, pos, direction);
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof RedstoneEntity rs) rs.sample();
    }
}
