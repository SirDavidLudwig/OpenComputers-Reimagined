package li.cil.oc.world.level.block.entity;

import com.mojang.authlib.GameProfile;
import dev.architectury.injectables.annotations.ExpectPlatform;
import li.cil.oc.core.device.Robot;
import li.cil.oc.mixin.MiningProgress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static li.cil.oc.world.item.RobotUpgrade.Type.*;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.*;

/** The selected stack acts as the robot's hand during a world action. */
final class RobotCargo extends SimpleContainer implements Robot.Inventory, Robot.Host {
    private final RobotComputer owner;
    private ServerPlayer actor;
    private record Mining(BlockPos pos, Direction face, BlockState state, int slot, ItemStack tool) {}
    private Mining mining;
    boolean interrupted;

    RobotCargo(RobotComputer owner) {
        super(RobotComputer.MAX_CARGO + 1);
        this.owner = owner;
    }

    @Override public boolean stillValid(Player player) { return owner.accessible(player); }
    @Override public void setChanged() { owner.setChanged(); }
    @Override public boolean drone() { return owner.drone != null; }
    @Override public Robot.Inventory inventory() { return this; }
    @Override public int size() { return owner.upgrades.cargoSize; }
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

    boolean allowed(BlockPos pos) {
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

    boolean canRemove(BlockPos pos, BlockState state) {
        return canClear(actor,pos,state) && owner.getLevel().getBlockState(pos) == state;
    }

    private boolean supported(BlockPos pos) {
        var level = owner.getLevel();
        for (var side : Direction.values()) {
            var other = pos.relative(side);
            if (other.equals(owner.getBlockPos()) || !level.isLoaded(other)) continue;
            if (level.getBlockState(other).isFaceSturdy(level,other,side.getOpposite())) return true;
        }
        return false;
    }

    private boolean canFly(BlockPos target, Direction direction) {
        var start = owner.getBlockPos();
        if (!owner.assembled() || direction == Direction.DOWN || supported(start) || supported(target)) return true;
        int height = owner.upgrades.has(HOVER_2) ? 256 : owner.upgrades.has(HOVER_1) ? 64 : 8;
        for (int i = 1; i <= height; i++)
            if (!owner.getLevel().isEmptyBlock(start.below(i))) return true;
        return false;
    }

    @Override public boolean move(Robot.Direction direction) {
        var side = Direction.valueOf(direction.name());
        var pos = owner.getBlockPos().relative(side);
        return !detect(direction).blocked() && allowed(owner.getBlockPos()) && allowed(pos)
                && canFly(pos,side) && owner.relocate(pos, side);
    }

    @Override public Robot.Tool tool() {
        var stack = getItem(size());
        return stack.isEmpty() ? null : new Robot.Tool(stack.getDamageValue(), stack.isDamageableItem() ? stack.getMaxDamage() : 0);
    }

    @Override public boolean compare(Robot.Direction direction, int slot, boolean fuzzy) {
        var pos = owner.getBlockPos().relative(Direction.valueOf(direction.name()));
        return size()>0 && allowed(pos) && getItem(slot).getItem() instanceof BlockItem item
                && owner.getLevel().getBlockState(pos).is(item.getBlock());
    }

    Container adjacent(Direction side) {
        var pos = owner.getBlockPos().relative(side);
        if (!allowed(pos) || !(owner.getLevel().getBlockEntity(pos) instanceof Container container)
                || !container.stillValid(actor) || container instanceof BaseContainerBlockEntity base && !base.canOpen(actor))
            return null;
        return container;
    }

    static int room(Container target, int index, ItemStack stack) {
        var other = target.getItem(index);
        if (!other.isEmpty() && !ItemStack.isSameItemSameComponents(other, stack)) return 0;
        return Math.max(0, target.getMaxStackSize(stack) - other.getCount());
    }

    // Visit cargo from the selected slot, wrapping before the equipment slot.
    int insert(Container target, ItemStack stack, int limit, boolean simulate) {
        int left = Math.min(limit, stack.getCount());
        int initial = left;
        for (int i = 0; i < size() && left > 0; i++) {
            int slot = (owner.selectedSlot() + i) % size();
            int n = Math.min(left, room(target, slot, stack));
            if (n == 0) continue;
            if (!simulate) target.setItem(slot, stack.copyWithCount(target.getItem(slot).getCount() + n));
            left -= n;
        }
        return initial - left;
    }

    int exchange(Container other, Direction face, int index, int count, boolean drop) {
        if (size()==0) return 0;
        int inserted = 0;
        var sided = other instanceof WorldlyContainer world ? world : null;
        int[] slots = sided == null ? null : sided.getSlotsForFace(face);
        for (int i = 0; i < (slots == null ? other.getContainerSize() : slots.length); i++) {
            int slot = slots == null ? i : slots[i];
            if (index >= 0 && slot != index) continue;
            if (drop) {
                var stack = getItem(owner.selectedSlot());
                if (stack.isEmpty() || !other.canPlaceItem(slot, stack)
                        || sided != null && !sided.canPlaceItemThroughFace(slot, stack, face)) continue;
                int n = Math.min(Math.min(count - inserted, stack.getCount()), room(other, slot, stack));
                if (n <= 0) continue;
                other.setItem(slot, stack.copyWithCount(other.getItem(slot).getCount() + n));
                removeItem(owner.selectedSlot(), n);
                other.setChanged();
                inserted += n;
                if (inserted == count || stack.isEmpty()) break;
                continue;
            }
            var stack = other.getItem(slot);
            if (stack.isEmpty() || !other.canTakeItem(this, slot, stack)
                    || sided != null && !sided.canTakeItemThroughFace(slot, stack, face)) continue;
            int n = insert(this, stack, count, true);
            if (n == 0) continue;
            var moved = other.removeItem(slot, n);
            other.setChanged();
            return insert(this, moved, moved.getCount(), false);
        }
        return inserted;
    }

    @Override public int exchange(Robot.Direction direction, int slot, int count, boolean drop) {
        var side = Direction.valueOf(direction.name());
        var pos = owner.getBlockPos().relative(side);
        var other = adjacent(side);
        if (other != null) return exchange(other, side.getOpposite(), -1, count, drop);
        if (!allowed(pos) || owner.getLevel().getBlockState(pos).hasBlockEntity()) return 0;
        if (!drop) return collect(drone() ? new AABB(pos).minmax(new AABB(owner.getBlockPos())) : new AABB(pos), count);
        var stack = getItem(slot);
        if (stack.isEmpty() || !owner.getLevel().getBlockState(pos).getCollisionShape(owner.getLevel(), pos).isEmpty()) return 0;
        var point = Vec3.atCenterOf(pos);
        int n = Math.min(stack.getCount(), count);
        var item = new ItemEntity(owner.getLevel(), point.x, point.y, point.z, stack.copyWithCount(n));
        item.setDefaultPickUpDelay();
        if (!owner.getLevel().addFreshEntity(item)) return 0;
        removeItem(slot, n);
        return n;
    }

    int collect(AABB area, int count) {
        for (var item : owner.getLevel().getEntitiesOfClass(ItemEntity.class, area)) {
            int taken = collect(item, count);
            if (taken > 0) return taken;
        }
        return 0;
    }

    private int collect(ItemEntity item, int count) {
        if (!item.isAlive() || item.hasPickUpDelay() || !allowed(item.blockPosition())) return 0;
        var stack = item.getItem();
        int limit = insert(this, stack, count, true);
        if (limit == 0) return 0;
        // Bound vanilla pickup to the requested amount while retaining ownership and mod checks.
        var inventory = actor.getInventory().getNonEquipmentItems();
        int padding = stack.getMaxStackSize() - limit;
        try {
            if (limit < stack.getCount()) {
                for (int i = 1; i < inventory.size(); i++) inventory.set(i, stack.copyWithCount(stack.getMaxStackSize()));
                inventory.set(0, stack.copyWithCount(padding));
            } else padding = 0;
            item.playerTouch(actor);
            int taken = inventory.getFirst().getCount() - padding;
            if (taken > 0) return insert(this, inventory.getFirst(), taken, false);
        } finally {
            inventory.clear();
        }
        return 0;
    }

    boolean mining() { return mining != null; }

    void abortMining() {
        interrupted = false;
        if (mining == null) return;
        actor.gameMode.handleBlockBreakAction(mining.pos, ABORT_DESTROY_BLOCK, mining.face, actor.level().getMaxY(), 0);
        mining = null;
        owner.swingEnd = 0;
    }

    private boolean swing(LivingEntity target, BlockPos pos, Direction face, BlockState state, int slot) {
        var weapon = actor.getMainHandItem().copy();
        weapon.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            var instance = actor.getAttribute(attribute);
            if (instance != null) instance.addOrUpdateTransientModifier(modifier);
        });
        try {
            if (target != null && mining == null) {
                float before = target.getHealth() + target.getAbsorptionAmount();
                actor.attack(target);
                return !target.isAlive() || target.getHealth() + target.getAbsorptionAmount() < before;
            }
            var level = actor.level();
            var mode = actor.gameMode;
            var progress = (MiningProgress)mode;
            if (mining == null) {
                if (state.isAir() || state.getDestroySpeed(level, pos) < 0 || !actor.hasCorrectToolForDrops(state))
                    return false;
                // A simulated player never receives the movement tick that sets this flag.
                actor.setOnGround(true);
                mode.handleBlockBreakAction(pos, START_DESTROY_BLOCK, face, level.getMaxY(), 0);
                if (!progress.opencomputers$isMining()) return !level.getBlockState(pos).is(state.getBlock());
                mining = new Mining(pos, face, level.getBlockState(pos), slot, weapon);
            } else {
                mode.tick();
                if (progress.opencomputers$crackStage() >= 10) {
                    mode.handleBlockBreakAction(pos, STOP_DESTROY_BLOCK, face, level.getMaxY(), 0);
                    if (progress.opencomputers$isMining()) abortMining();
                    mining = null;
                    return !level.getBlockState(pos).is(state.getBlock());
                }
            }
            if (owner.swingEnd <= level.getGameTime()) owner.swingEnd = level.getGameTime() + RobotEntity.ANIMATION_TICKS;
            return false;
        } finally {
            weapon.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
                var instance = actor.getAttribute(attribute);
                if (instance != null) instance.removeModifier(modifier);
            });
        }
    }

    private boolean shoot(Direction direction, double seconds, BowItem bow) {
        var stack = actor.getMainHandItem();
        int ticks = Math.min(stack.getUseDuration(actor), (int)(seconds * 20));
        if (ticks < 1) return false;
        for (int i = 0; i < size(); i++) {
            if (!bow.getAllSupportedProjectiles().test(getItem(i))) continue;
            actor.setPos(Vec3.atCenterOf(owner.getBlockPos()).relative(direction, 0.55).add(0, -actor.getEyeHeight(), 0));
            actor.setXRot(-90 * direction.getStepY());
            actor.setItemInHand(InteractionHand.OFF_HAND, getItem(i));
            try {
                if (!actor.gameMode.useItem(actor, owner.getLevel(), stack, InteractionHand.MAIN_HAND).consumesAction())
                    return false;
                return bow.releaseUsing(stack, owner.getLevel(), actor, stack.getUseDuration(actor) - ticks);
            } finally {
                actor.stopUsingItem();
                setItem(i, actor.getOffhandItem());
                actor.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                actor.setXRot(0);
            }
        }
        return false;
    }

    @Override public Robot.Result interact(Robot.Interaction request) {
        var level = owner.getLevel();
        var direction = Direction.valueOf(request.direction().name());
        var pos = owner.getBlockPos().relative(direction);
        if (!allowed(pos) || interrupted) {
            abortMining();
            return new Robot.Result(false, "interrupted");
        }
        var state = level.getBlockState(pos);
        var hand = InteractionHand.MAIN_HAND;
        boolean place = request.action() == Robot.Action.PLACE;
        int slot = place || request.action() == Robot.Action.SWING && getItem(size()).isEmpty() ? request.slot() : size();
        if (mining != null && (request.action() != Robot.Action.SWING || !mining.pos.equals(pos)
                || mining.state != state || mining.slot != slot || !ItemStack.matches(mining.tool, getItem(slot)))) {
            abortMining();
            return new Robot.Result(false, "interrupted");
        }
        if (state.hasBlockEntity()) return new Robot.Result(false, "unsupported");
        var area = new AABB(pos);
        var existing = request.action() == Robot.Action.SWING ? level.getEntitiesOfClass(ItemEntity.class, area) : null;
        boolean success = false;
        actor.setItemInHand(hand, getItem(slot));
        actor.setShiftKeyDown(request.sneaky());
        try {
            var face = request.face() == null ? direction.getOpposite() : Direction.valueOf(request.face().name());
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false);
            var target = level.getEntitiesOfClass(LivingEntity.class, area,
                    e -> e.isAlive() && !e.isSpectator() && !(e instanceof Player)).stream().findFirst().orElse(null);
            success = switch (request.action()) {
                case SWING -> swing(target, pos, face, state, slot);
                case PLACE -> (!owner.assembled() || owner.upgrades.has(ANGEL) || supported(pos))
                        && state.isAir() && !detect(request.direction()).blocked()
                        && actor.getMainHandItem().getItem() instanceof BlockItem
                        && actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), hand, hit).consumesAction();
                case USE -> actor.getMainHandItem().getItem() instanceof BowItem bow
                        ? shoot(direction, request.duration(), bow)
                        : target != null ? actor.interactOn(target, hand, Vec3.ZERO).consumesAction()
                        : !state.isAir() && actor.gameMode.useItemOn(actor, level, actor.getMainHandItem(), hand, hit).consumesAction();
            };
            if (mining != null) return null;
            if (success && (place || request.action() == Robot.Action.SWING)) owner.upgrades.gain(0.05);
            if (success && !getItem(size()).isEmpty()) owner.swingEnd = level.getGameTime() + RobotEntity.ANIMATION_TICKS;
            return new Robot.Result(success, success ? null : "no effect");
        } finally {
            setItem(slot, actor.getMainHandItem());
            actor.setItemInHand(hand, ItemStack.EMPTY);
            actor.setShiftKeyDown(false);
            if (actor.containerMenu != actor.inventoryMenu) actor.closeContainer();
            for (var extra : actor.getInventory().getNonEquipmentItems()) {
                if (extra.isEmpty()) continue;
                extra.shrink(insert(this, extra, extra.getCount(), false));
                if (!extra.isEmpty()) net.minecraft.world.level.block.Block.popResource(level, pos, extra);
            }
            actor.getInventory().clearContent();
            if (success && existing != null) {
                for (var drop : level.getEntitiesOfClass(ItemEntity.class, area)) {
                    if (existing.contains(drop)) continue;
                    drop.setNoPickUpDelay();
                    collect(drop, drop.getItem().getCount());
                }
            }
        }
    }
}
