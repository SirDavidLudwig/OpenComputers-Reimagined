package li.cil.oc.world.level.block;

import li.cil.oc.world.level.block.entity.PrintEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED;

public final class PrintBlock extends HorizontalDirectionalBlock implements EntityBlock {
    PrintBlock(Properties properties) {
        super(properties.noOcclusion().dynamicShape().lightLevel(state -> state.getValue(LEVEL)));
        registerDefaultState(defaultBlockState().setValue(FACING,Direction.NORTH).setValue(POWERED,false).setValue(LEVEL,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,POWERED,LEVEL);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());
    }

    @Override public PrintEntity newBlockEntity(BlockPos pos, BlockState state) { return new PrintEntity(pos,state); }

    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof PrintEntity print) return List.of(print.item());
        return List.of();
    }

    private static PrintEntity print(BlockGetter level,BlockPos pos) {
        var entity = level instanceof Level world ? world.getChunkAt(pos).getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK)
                : level.getBlockEntity(pos);
        return entity instanceof PrintEntity print ? print : null;
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        var print = print(level,pos);
        return print == null ? Shapes.block() : print.shape(false);
    }

    @Override protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        var print = print(level,pos);
        return print == null ? Shapes.block() : print.shape(true);
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        var print = print(level,pos);
        return print != null && (state.getValue(POWERED) || !print.toggleable()) ? print.redstone() : 0;
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return getSignal(state,level,pos,side);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        var print = print(level,pos);
        if (print == null || !print.toggleable() || print.button() && state.getValue(POWERED)) return InteractionResult.PASS;
        if (!level.isClientSide()) {
            level.setBlockAndUpdate(pos,state.cycle(POWERED));
            if (print.button()) level.scheduleTick(pos,this,20);
        }
        return InteractionResult.SUCCESS;
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (state.getValue(POWERED)) level.setBlockAndUpdate(pos,state.setValue(POWERED,false));
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (level.isClientSide()) return;
        var print = print(level,pos);
        if (print != null && print.redstone()==0 && print.toggleable() && level.hasNeighborSignal(pos)!=state.getValue(POWERED))
            level.setBlockAndUpdate(pos,state.cycle(POWERED));
    }
}
