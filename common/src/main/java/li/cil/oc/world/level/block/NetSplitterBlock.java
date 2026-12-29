package li.cil.oc.world.level.block;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.world.level.block.entity.SurveyEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.redstone.Orientation;

import java.util.HashMap;
import java.util.Map;

import static net.minecraft.world.level.block.PipeBlock.PROPERTY_BY_DIRECTION;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED;

public final class NetSplitterBlock extends SurveyBlock {
    public static final ComponentType<SurveyEntity> TYPE = new ComponentType<>("net_splitter", Map.of(
            "open", toggle(true), "close", toggle(false),
            "getSides", new Callback<>("Read open faces", (d,c,a) -> new Object[]{sides(d.getBlockState())}),
            "setSides", new Callback<>("Set open faces", (d,c,a) -> {
                var state = d.getBlockState();
                var old = sides(state);
                var table = a.checkTable(0);
                for (var side : Direction.values()) {
                    int key = side.ordinal();
                    boolean value = Boolean.TRUE.equals(table.containsKey(key) ? table.get(key) : table.get((double)key));
                    if (value != open(state,side)) state = state.cycle(PROPERTY_BY_DIRECTION.get(side));
                }
                d.getLevel().setBlockAndUpdate(d.getBlockPos(),state);
                return new Object[]{old};
            })));

    private static Callback<SurveyEntity> toggle(boolean value) {
        return new Callback<>("Change a face", (d,c,a) -> {
            int index = a.checkInteger(0);
            if (index < 0 || index > 5) return new Object[]{null,"invalid direction"};
            var side = Direction.values()[index];
            var state = d.getBlockState();
            return new Object[]{open(state,side) != value &&
                    d.getLevel().setBlockAndUpdate(d.getBlockPos(),state.cycle(PROPERTY_BY_DIRECTION.get(side)))};
        });
    }

    static boolean open(BlockState state, Direction face) {
        return state.getValue(PROPERTY_BY_DIRECTION.get(face)) != state.getValue(POWERED);
    }

    private static Map<Integer,Boolean> sides(BlockState state) {
        var result = new HashMap<Integer,Boolean>();
        for (var face : Direction.values()) result.put(face.ordinal(), open(state,face));
        return result;
    }

    NetSplitterBlock(Properties properties) {
        super(properties);
        var state = defaultBlockState().setValue(POWERED, false);
        for (var face : PROPERTY_BY_DIRECTION.values()) state = state.setValue(face, false);
        registerDefaultState(state);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(POWERED);
        PROPERTY_BY_DIRECTION.values().forEach(builder::add);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(POWERED,context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.hasNeighborSignal(pos) != state.getValue(POWERED))
            level.setBlockAndUpdate(pos,state.cycle(POWERED));
    }
}
