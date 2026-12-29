package li.cil.oc.world.level.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class CableBlock extends Block {
    public enum Connection implements StringRepresentable {
        // Old worlds store the six arm properties as booleans.
        NONE("false"), CABLE("true"), DEVICE("device");

        private final String name;
        Connection(String name) { this.name = name; }
        @Override public String getSerializedName() { return name; }
    }

    public static EnumProperty<Connection> side(Direction direction) { return SIDES.get(direction); }

    private static final EnumMap<Direction, EnumProperty<Connection>> SIDES = new EnumMap<>(Direction.class);
    private static final VoxelShape[] SHAPES = new VoxelShape[64];
    static {
        for (var side : Direction.values())
            SIDES.put(side, EnumProperty.create(side.getName(), Connection.class));
        // As in 1.16.5, caps are decorative. All colors share the same 64 collision shapes.
        var arms = Shapes.rotateAll(boxZ(4, 0, 8));
        SHAPES[0] = cube(4);
        for (int mask = 1; mask < SHAPES.length; mask++) {
            int side = Integer.numberOfTrailingZeros(mask);
            SHAPES[mask] = Shapes.or(SHAPES[mask & (mask - 1)], arms.get(Direction.values()[side]));
        }
    }

    final DyeColor color;

    public CableBlock(Properties properties, DyeColor color) {
        super(properties);
        this.color = color;
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int mask = 0;
        for (var side : Direction.values())
            if (state.getValue(SIDES.get(side)) != Connection.NONE) mask |= 1 << side.ordinal();
        return SHAPES[mask];
    }

    @Override protected boolean propagatesSkylightDown(BlockState state) { return false; }

    public int tint() {
        return 0xff000000 | switch (color) {
            case WHITE -> 0xf9fffe;
            case ORANGE -> 0xf9801d;
            case MAGENTA -> 0xc74ebd;
            case LIGHT_BLUE -> 0x3ab3da;
            case YELLOW -> 0xfed83d;
            case LIME -> 0x80c71f;
            case PINK -> 0xf38baa;
            case GRAY -> 0x474f52;
            case LIGHT_GRAY -> 0x9d9d97;
            case CYAN -> 0x169c9c;
            case PURPLE -> 0x8932b8;
            case BLUE -> 0x3c44aa;
            case BROWN -> 0x835432;
            case GREEN -> 0x5e7c16;
            case RED -> 0xb02e26;
            case BLACK -> 0x1d1d21;
        };
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        SIDES.values().forEach(builder::add);
    }

    public static boolean connects(BlockState state, Direction side, BlockState other) {
        if (state.getBlock() instanceof CableBlock a && other.getBlock() instanceof CableBlock b)
            return a.color == b.color || a.color == DyeColor.LIGHT_GRAY || b.color == DyeColor.LIGHT_GRAY;
        if (state.getBlock() instanceof KeyboardBlock)
            return other.getBlock() instanceof ScreenBlock && KeyboardBlock.port(state, side);
        if (other.getBlock() instanceof KeyboardBlock)
            return state.getBlock() instanceof ScreenBlock && KeyboardBlock.port(other, side.getOpposite());
        return port(state, side) && port(other, side.getOpposite());
    }

    private static boolean port(BlockState state, Direction side) {
        return switch (state.getBlock()) {
            case CableBlock ignored -> true;
            case RedstoneBlock ignored -> true;
            case PowerBlock ignored -> true;
            case RelayBlock ignored -> true;
            case InterfaceBlock ignored -> true;
            case PrinterBlock ignored -> side != Direction.UP;
            case WorkshopBlock ignored -> true;
            case NetSplitterBlock ignored -> NetSplitterBlock.open(state, side);
            case SurveyBlock.Projector ignored -> side == Direction.DOWN;
            case SurveyBlock ignored -> true;
            case DiskDriveBlock ignored -> true;
            case RackBlock ignored -> side != state.getValue(FACING);
            case RaidBlock ignored -> side != state.getValue(FACING);
            case ComputerCaseBlock ignored -> side != state.getValue(FACING);
            case ScreenBlock ignored -> side != ScreenBlock.front(state);
            default -> false;
        };
    }

    public static BlockState connect(BlockState state, Direction side, BlockState other) {
        var end = !connects(state, side, other) ? Connection.NONE
                : other.getBlock() instanceof CableBlock ? Connection.CABLE : Connection.DEVICE;
        return state.setValue(SIDES.get(side), end);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return connectedState(context.getLevel(), context.getClickedPos());
    }

    private BlockState connectedState(Level level, BlockPos pos) {
        var state = defaultBlockState();
        for (var side : Direction.values()) {
            var neighbor = pos.relative(side);
            if (!level.isLoaded(neighbor)) continue;
            var other = level.getBlockState(neighbor);
            state = connect(state, side, other);
        }
        return state;
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                     Player player, InteractionHand hand, BlockHitResult hit) {
        var dye = stack.get(DataComponents.DYE);
        if (dye == null) return super.useItemOn(stack, state, level, pos, player, hand, hit);
        if (dye == color || !player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        if (!level.isClientSide() && level.setBlockAndUpdate(pos, OCBlocks.CABLES.pick(dye).get().connectedState(level, pos))) {
            stack.consume(1, player);
            level.playSound(null, pos, SoundEvents.DYE_USE, SoundSource.BLOCKS);
        }
        return InteractionResult.SUCCESS;
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader world, ScheduledTickAccess ticks,
                                                BlockPos pos, Direction side, BlockPos neighborPos,
                                                BlockState neighbor, RandomSource random) {
        return connect(state, side, neighbor);
    }
}
