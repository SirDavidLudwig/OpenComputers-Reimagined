package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.PowerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class PowerBlock extends Block implements EntityBlock {
    public PowerBlock(Properties properties) { super(properties); }

    @Override public PowerEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PowerEntity(pos, state);
    }
}
