package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Robot;
import li.cil.oc.world.entity.OCEntityTypes;
import li.cil.oc.world.item.WrenchItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.stream.Collectors;

public final class DroneEntity extends Entity {
    private static final EntityDataAccessor<Integer> LIGHT = SynchedEntityData.defineId(DroneEntity.class, EntityDataSerializers.INT);
    final RobotComputer computer;
    private Vec3 target = Vec3.ZERO;
    private double acceleration = 2;
    private String status = "";

    public DroneEntity(EntityType<? extends DroneEntity> type, Level level) {
        super(type,level);
        computer = level.isClientSide() ? null : new RobotComputer(this);
    }

    public static InteractionResult deploy(UseOnContext context) {
        var player = context.getPlayer();
        var level = context.getLevel();
        var pos = context.getClickedPos().relative(context.getClickedFace());
        var stack = context.getItemInHand();
        if (player == null || player.isSpectator() || !player.mayBuild() || !level.isInWorldBounds(pos)
                || !level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.mayInteract(player,pos)) return InteractionResult.FAIL;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        var parts = WorkshopEntity.portableParts(stack);
        if (parts.isEmpty()) return InteractionResult.FAIL;
        var drone = new DroneEntity(OCEntityTypes.DRONE.get(),level);
        drone.setPos(Vec3.atCenterOf(pos));
        if (!level.noCollision(drone)) return InteractionResult.FAIL;
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        drone.computer.install(parts,tag.getDoubleOr("oc_energy",Double.MAX_VALUE));
        if (!level.addFreshEntity(drone)) return InteractionResult.FAIL;
        drone.computer.mount();
        player.setItemInHand(context.getHand(),ItemStack.EMPTY);
        return InteractionResult.SUCCESS;
    }

    @Override protected net.minecraft.world.entity.InterpolationHandler createInterpolationHandler() {
        return net.minecraft.world.entity.LinearInterpolationHandler.create(this,2);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) { builder.define(LIGHT,-1); }
    public int light() { return entityData.get(LIGHT); }
    @Override public boolean isPickable() { return true; }

    void startFlight() {
        target = Vec3.atCenterOf(blockPosition());
        acceleration = 2;
    }

    private static double coordinate(double value) {
        if (!Double.isFinite(value) || Math.abs(value)>30000000) throw new IllegalArgumentException("invalid target");
        return Math.round(value*4)/4.0;
    }

    void callbacks(Map<String,Callback<Robot>> methods) {
        methods.remove("turn");
        methods.put("move",new Callback<>("Offset the flight target by dx, dy, dz",(d,c,a) -> {
            target = new Vec3(coordinate(target.x+a.checkDouble(0)),coordinate(target.y+a.checkDouble(1)),
                    coordinate(target.z+a.checkDouble(2)));
            return new Object[0];
        }));
        methods.put("getOffset",new Callback<>("Distance to target",(d,c,a) -> new Object[]{position().distanceTo(target)}));
        methods.put("getVelocity",new Callback<>("Speed in blocks per second",(d,c,a) -> new Object[]{getDeltaMovement().length()*20}));
        methods.put("getMaxVelocity",new Callback<>("Maximum axis speed",(d,c,a) -> new Object[]{8}));
        methods.put("getV1elocity",methods.get("getMaxVelocity"));
        methods.put("getAcceleration",new Callback<>("Acceleration",(d,c,a) -> new Object[]{acceleration}));
        methods.put("setAcceleration",new Callback<>("Set acceleration from 0 to 2",(d,c,a) -> {
            double value = a.checkDouble(0);
            if (!Double.isFinite(value)) throw new IllegalArgumentException("invalid acceleration");
            acceleration = Math.clamp(value,0,2);
            return new Object[]{acceleration};
        }));
        methods.put("getStatusText",new Callback<>("Current status",(d,c,a) -> new Object[]{status}));
        methods.put("setStatusText",new Callback<>("Set two lines of ten characters",(d,c,a) -> {
            status = a.checkString(0).lines().limit(2).map(s -> s.substring(0,s.offsetByCodePoints(0,
                    Math.min(10,s.codePointCount(0,s.length()))))).collect(Collectors.joining("\n"));
            c.pause(2);
            return new Object[]{status};
        }));
    }

    static final ComponentType<DroneEntity> LEASH = new ComponentType<>("leash",Map.of(
            "leash",new Callback<>("Leash a nearby animal",(d,c,a) -> {
                var pos = d.blockPosition().relative(d.computer.upgrades.side(a));
                if (d.leashed().size()>=8) return new Object[]{null,"too many leashed entities"};
                if (d.computer.cargo.allowed(pos)) {
                    for (var mob : d.level().getEntitiesOfClass(Mob.class,new AABB(pos))) {
                        if (!mob.canBeLeashed() || mob.isLeashed()) continue;
                        mob.setLeashedTo(d,true);
                        return new Object[]{true};
                    }
                }
                return new Object[]{null,"no unleashed entity"};
            }),
            "unleash",new Callback<>("Release all animals",(d,c,a) -> {
                d.unleash();
                return new Object[0];
            })));

    private java.util.List<Mob> leashed() {
        return level().getEntitiesOfClass(Mob.class,getBoundingBox().inflate(16),m -> m.getLeashHolder()==this);
    }

    void unleash() { leashed().forEach(Mob::removeLeash); }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide()) { getInterpolation().interpolate(); return; }
        if (!computer.assembled()) { discard(); return; }
        if (computer.port == null) computer.mount();
        computer.tick();
        boolean flying = computer.powered();
        entityData.set(LIGHT,flying ? computer.robot.lightColor() : -1);
        var velocity = getDeltaMovement();
        if (flying) {
            var delta = target.subtract(position());
            double distance = delta.length();
            if (distance < .005 && velocity.length() < .005) velocity = delta;
            else if (distance > 0) velocity = velocity.add(delta.scale(Math.min(acceleration/20,distance)/distance));
            velocity = new Vec3(Math.clamp(velocity.x,-.4,.4),Math.clamp(velocity.y,-.4,.4),Math.clamp(velocity.z,-.4,.4));
        } else velocity = velocity.add(0,-.05,0);
        var from = blockPosition();
        var to = BlockPos.containing(position().add(velocity));
        if (!level().isInWorldBounds(to) || !level().isLoaded(to) || !level().getWorldBorder().isWithinBounds(to))
            velocity = Vec3.ZERO;
        setDeltaMovement(velocity);
        move(MoverType.SELF,velocity);
        setDeltaMovement(getDeltaMovement().scale(.8));
        if (!from.equals(blockPosition()) && computer.session()!=null) computer.session().moved();
    }

    @Override public boolean hurtServer(ServerLevel level,DamageSource source,float damage) {
        if (source.getEntity() instanceof Player player && accessible(player)) {
            setDeltaMovement(player.getLookAngle().scale(.4));
            if (computer.session()!=null) computer.session().machine.signal("hit",player.getName().getString());
            return true;
        }
        return false;
    }

    boolean accessible(Player player) {
        return isAlive() && level()==player.level() && player.distanceToSqr(this)<=64 && player.mayBuild()
                && !player.isSpectator() && level().mayInteract(player,blockPosition());
    }

    @Override public InteractionResult interact(Player player,InteractionHand hand,Vec3 location) {
        if (!accessible(player)) return InteractionResult.FAIL;
        if (!(level() instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (!computer.assembled()) return InteractionResult.FAIL;
        if (computer.port == null) computer.mount();
        if (player.isShiftKeyDown()) {
            if (player.getItemInHand(hand).getItem() instanceof WrenchItem) {
                var stack = computer.packed();
                if (!player.getInventory().add(stack)) spawnAtLocation(server,stack);
                for (var item : computer.cargo.removeAllItems()) spawnAtLocation(server,item);
                discard();
            } else computer.toggle();
        } else {
            var message = computer.error().isEmpty() ? status : computer.error();
            var title = getName().copy().append(" "+computer.cargo.size()+" + 1   "+(int)computer.power().stored()+" ⚡");
            player.openMenu(new SimpleMenuProvider((id,inv,p) -> new CargoMenu(id,p),title));
            if (!message.isEmpty()) player.sendOverlayMessage(Component.literal(message.replace('\n',' ')));
        }
        return InteractionResult.SUCCESS;
    }

    private final class CargoMenu extends AbstractContainerMenu {
        CargoMenu(int id, Player player) {
            super(MenuType.GENERIC_9x1,id);
            int size = computer.cargo.size();
            for (int i=0;i<9;i++) {
                boolean tool = i==8, enabled = i<size || tool;
                addSlot(new Slot(computer.cargo,tool ? size : enabled ? i : i+9,8+i*18,18,Slot.Section.CONTAINER) {
                    @Override public boolean mayPlace(ItemStack stack) { return enabled; }
                    @Override public boolean mayPickup(Player player) { return enabled && stillValid(player); }
                    @Override public int getMaxStackSize() { return tool ? 1 : super.getMaxStackSize(); }
                });
            }
            addStandardInventorySlots(player.getInventory(),8,49);
        }

        @Override public boolean stillValid(Player player) { return accessible(player); }

        @Override public ItemStack quickMoveStack(Player player,int index) {
            if (!stillValid(player) || index<0 || index>=slots.size()) return ItemStack.EMPTY;
            var slot = slots.get(index);
            if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
            var stack = slot.getItem();
            var copy = stack.copy();
            if (!(index<9 ? moveItemStackTo(stack,9,slots.size(),true)
                    : computer.cargo.size()>0 && moveItemStackTo(stack,0,computer.cargo.size(),false))) return ItemStack.EMPTY;
            if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
            else slot.setChanged();
            slot.onTake(player,stack);
            return copy;
        }
    }

    @Override public void onRemoval(RemovalReason reason) {
        if (computer!=null) computer.setRemoved();
        super.onRemoval(reason);
    }

    @Override protected void addAdditionalSaveData(ValueOutput output) {
        if (computer == null) return;
        computer.saveAdditional(output.child("computer"));
        output.store("target",Vec3.CODEC,target);
        output.putDouble("acceleration",acceleration);
        output.putString("status",status);
    }

    @Override protected void readAdditionalSaveData(ValueInput input) {
        if (computer == null) return;
        computer.setLevel(level());
        computer.loadAdditional(input.childOrEmpty("computer"));
        target = input.read("target",Vec3.CODEC).orElse(position());
        acceleration = Math.clamp(input.getDoubleOr("acceleration",2),0,2);
        status = input.getStringOr("status","");
    }
}
