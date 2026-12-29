package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.SurveyEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public class SurveyBlock extends Block implements EntityBlock {
    public SurveyBlock(Properties properties) { super(properties); }

    public static final class Projector extends SurveyBlock {
        public Projector(Properties properties) {
            super(properties.noOcclusion());
            registerDefaultState(defaultBlockState().setValue(FACING,Direction.NORTH));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
            builder.add(FACING);
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return box(0,0,0,16,8,16);
        }
    }

    @Override public SurveyEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SurveyEntity(pos,state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || state.is(OCBlocks.GEOLYZER.get()) || type != OCBlockEntityTypes.SURVEY.get()) return null;
        return (world,pos,current,entity) -> ((SurveyEntity)entity).tick();
    }
}
