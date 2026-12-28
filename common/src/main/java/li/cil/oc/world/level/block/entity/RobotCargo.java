package li.cil.oc.world.level.block.entity;

import com.mojang.authlib.GameProfile;
import dev.architectury.injectables.annotations.ExpectPlatform;
import li.cil.oc.core.device.Robot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** The selected stack acts as the robot's hand during a world action. */
final class RobotCargo extends SimpleContainer implements Robot.Inventory, Robot.Host {
    private final RobotComputer owner;
    private ServerPlayer actor;

    RobotCargo(RobotComputer owner) {
        super(RobotComputer.CARGO_SIZE + 1);
        this.owner = owner;
    }

    @Override public boolean stillValid(Player player) { return owner.accessible(player); }
    @Override public void setChanged() { owner.setChanged(); }
    @Override public Robot.Inventory inventory() { return this; }
    @Override public int size() { return RobotComputer.CARGO_SIZE; }
    @Override public int count(int slot) { return getItem(slot).getCount(); }
    @Override public int space(int slot) {
        var item = getItem(slot);
        return item.isEmpty() ? getMaxStackSize() : getMaxStackSize(item) - item.getCount();
    }
    @Override public boolean matches(int from, int to, boolean exact) {
        return exact ? ItemStack.isSameItemSameComponents(getItem(from), getItem(to))
                : ItemStack.isSameItem(getItem(from), getItem(to));
    }
    @Override public void transfer(int from, int to, int amount) {
        var moved = removeItem(from, amount);
        if (getItem(to).isEmpty()) setItem(to, moved);
        else getItem(to).grow(moved.getCount());
    }
    @Override public void swap(int from, int to) {
        var previous = getItem(to);
        setItem(to, getItem(from));
        setItem(from, previous);
    }

    @ExpectPlatform
    public static ServerPlayer createPlayer(ServerLevel level, GameProfile profile) {
        throw new AssertionError();
    }

    @ExpectPlatform
    public static boolean canClear(ServerPlayer actor, BlockPos pos, BlockState state) {
        throw new AssertionError();
    }

    private boolean loaded(BlockPos pos) {
        var level = owner.getLevel();
        return !owner.isRemoved() && level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.isLoaded(pos) && level.shouldTickBlocksAt(pos);
    }

    private boolean allowed(BlockPos pos) {
        if (!loaded(pos)) return false;
        var level = (ServerLevel)owner.getLevel();
        if (actor == null) {
            var id = UUID.nameUUIDFromBytes(("opencomputers:robot/" + owner.address()).getBytes(StandardCharsets.UTF_8));
            actor = createPlayer(level, new GameProfile(id, "[Robot]"));
        }
        actor.setPos(Vec3.atCenterOf(owner.getBlockPos()));
        actor.setYRot(owner.front().toYRot());
        return actor.mayBuild() && !actor.isCreative() && !actor.isSpectator() && level.mayInteract(actor, pos);
    }

    @Override public Robot.Detection detect(Robot.Direction direction) {
        return inspect(direction, true);
    }

    @Override public Robot.Detection checkMove(Robot.Direction direction) {
        return inspect(direction, false);
    }

    private Robot.Detection inspect(Robot.Direction direction, boolean checkPermission) {
        var pos = owner.getBlockPos().relative(Direction.valueOf(direction.name()));
        if (!loaded(pos)) return new Robot.Detection(true, "unloaded");
        var level = owner.getLevel();
        if (!level.getEntities((Entity)null, new AABB(pos), e -> !e.isSpectator() &&
                (e.blocksBuilding || e instanceof LivingEntity || e instanceof AbstractMinecart)).isEmpty())
            return new Robot.Detection(true, "entity");
        var state = level.getBlockState(pos);
        if (state.isAir()) return new Robot.Detection(false, "air");
        if (!state.hasBlockEntity() && (state.liquid() || state.canBeReplaced())) {
            boolean blocked = checkPermission &&
                    (!allowed(pos) || !canClear(actor, pos, state) || level.getBlockState(pos) != state);
            return new Robot.Detection(blocked, state.liquid() ? "liquid" : "replaceable");
        }
        return new Robot.Detection(true, state.getCollisionShape(level, pos).isEmpty() ? "passable" : "solid");
    }

    @Override public boolean move(Robot.Direction direction) {
        var side = Direction.valueOf(direction.name());
        var pos = owner.getBlockPos().relative(side);
        return !detect(direction).blocked() && allowed(owner.getBlockPos()) && allowed(pos)
                && owner.relocate(pos, side);
    }

    @Override public Robot.Result interact(Robot.Interaction request) {
        var level = owner.getLevel();
        var direction = Direction.valueOf(request.direction().name());
        var pos = owner.getBlockPos().relative(direction);
        if (!allowed(pos)) return new Robot.Result(false, "protected");
        var state = level.getBlockState(pos);
        if (state.hasBlockEntity()) return new Robot.Result(false, "unsupported");
        var hand = InteractionHand.MAIN_HAND;
        boolean equipped = request.action() != Robot.Action.USE;
        // The tool sits after the Lua-visible cargo. Keep selected-tool scripts working with an empty socket.
        int slot = request.action() == Robot.Action.SWING && !getItem(size()).isEmpty() ? size() : request.slot();
        if (equipped) actor.setItemInHand(hand, getItem(slot));
        actor.setShiftKeyDown(request.sneaky());
        try {
            var face = request.face() == null ? direction.getOpposite() : Direction.valueOf(request.face().name());
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
            boolean success = switch (request.action()) {
                case SWING -> !state.isAir() && state.getDestroySpeed(level, pos) >= 0
                        && actor.hasCorrectToolForDrops(state) && actor.gameMode.destroyBlock(pos);
                case PLACE -> state.isAir() && !detect(request.direction()).blocked()
                        && actor.getMainHandItem().getItem() instanceof BlockItem
                        && actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), hand, hit).consumesAction();
                case USE -> !state.isAir()
                        && actor.gameMode.useItemOn(actor, level, ItemStack.EMPTY, hand, hit).consumesAction();
            };
            if (success && !getItem(size()).isEmpty()) owner.swingEnd = level.getGameTime() + RobotEntity.ANIMATION_TICKS;
            return new Robot.Result(success, success ? null : "no effect");
        } finally {
            if (equipped) setItem(slot, actor.getMainHandItem());
            actor.setItemInHand(hand, ItemStack.EMPTY);
            actor.setShiftKeyDown(false);
        }
    }
}
