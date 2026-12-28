package li.cil.oc.world.level.block;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.world.item.WrenchItem;
import li.cil.oc.world.level.block.entity.ScreenEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;

public final class ScreenBlock extends HorizontalDirectionalBlock implements EntityBlock {
    // Keep "facing" as yaw for existing saves. NORTH is the original neutral pitch.
    public static final EnumProperty<Direction> PITCH = EnumProperty.create("pitch", Direction.class,
            Direction.NORTH, Direction.UP, Direction.DOWN);
    public final DisplayTier tier;
    public final DyeColor color;

    public ScreenBlock(Properties properties, int tier) {
        super(properties);
        this.tier = DisplayTier.values()[tier - 1];
        color = switch (this.tier) {
            case ONE -> DyeColor.LIGHT_GRAY;
            case TWO -> DyeColor.YELLOW;
            case THREE -> DyeColor.CYAN;
        };
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PITCH, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PITCH);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var look = context.getNearestLookingDirection();
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(PITCH, look.getAxis().isVertical() ? look.getOpposite() : Direction.NORTH);
    }

    public static Direction front(BlockState state) {
        var pitch = state.getValue(PITCH);
        return pitch == Direction.NORTH ? state.getValue(FACING) : pitch;
    }

    public static boolean canRotate(BlockState state, Direction face) {
        return state.getValue(PITCH) != Direction.NORTH || state.getValue(FACING).getAxis() != face.getAxis();
    }

    public static BlockState rotatePanel(BlockState state, Direction face) {
        // Turning a floor or ceiling screen around its normal changes only its yaw.
        var front = front(state);
        boolean spin = front.getAxis() == face.getAxis();
        var direction = spin ? state.getValue(FACING) : front;
        var turned = face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                ? direction.getClockWise(face.getAxis()) : direction.getCounterClockWise(face.getAxis());
        if (spin) return state.setValue(FACING, turned);
        if (turned.getAxis().isVertical()) return state.setValue(PITCH, turned);
        return state.setValue(PITCH, Direction.NORTH).setValue(FACING, turned);
    }

    @Override public ScreenEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ScreenEntity(pos, state);
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                    Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof WrenchItem && canRotate(state, hit.getDirection())) return InteractionResult.PASS;
        var dye = stack.get(DataComponents.DYE);
        if (dye == null || !player.mayBuild() || player.isSpectator())
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ScreenEntity screen) screen.dye(dye);
        return InteractionResult.SUCCESS;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        if (tier != DisplayTier.ONE && hit.getDirection() == front(state) && player.mayBuild()
                && !player.isSpectator() && level.getBlockEntity(pos) instanceof ScreenEntity screen
                && screen.touch(player, hit.getLocation(), false)) return InteractionResult.SUCCESS;
        return open(level, pos, player);
    }

    @Override protected void onProjectileHit(Level level, BlockState state, BlockHitResult hit, Projectile projectile) {
        if (!level.isClientSide() && tier != DisplayTier.ONE && hit.getDirection() == front(state)
                && projectile instanceof Arrow && projectile.getOwner() instanceof Player player
                && level.getBlockEntity(hit.getBlockPos()) instanceof ScreenEntity screen)
            screen.touch(player, hit.getLocation(), true);
    }

    @Override public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        if (!level.isClientSide() && tier != DisplayTier.ONE && front(state) == Direction.UP
                && level.getBlockEntity(pos) instanceof ScreenEntity screen) screen.walk(entity);
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor,
                                             Orientation orientation, boolean movedByPiston) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ScreenEntity screen)
            screen.redstone();
    }

    public static InteractionResult open(Level level, BlockPos pos, Player player) {
        if (pos == null || !player.mayBuild() || player.isSpectator())
            return InteractionResult.PASS;
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof ScreenEntity screen)
            MenuRegistry.openExtendedMenu(server, screen);
        return InteractionResult.SUCCESS;
    }
}
