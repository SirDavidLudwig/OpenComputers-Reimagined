package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.world.inventory.DiskDriveMenu;
import li.cil.oc.world.inventory.CaseSocket;
import net.minecraft.world.SimpleContainer;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.world.item.RobotUpgrade;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static net.minecraft.core.component.DataComponents.*;

/** Private case and terminal carried by one player. No block or cable registration. */
public final class TabletComputer extends ComputerCaseEntity {
    private static final ComponentType<TabletComputer> TYPE = new ComponentType<>("tablet",Map.of(
            "getPitch",new Callback<>("Holder pitch in degrees",(d,c,a)-> new Object[]{d.holder.getXRot()}),
            "getYaw",new Callback<>("Holder yaw in degrees",(d,c,a)-> new Object[]{d.holder.getYRot()})));
    private final ServerPlayer holder;
    private final ItemStack device;
    private final List<ItemStack> items;
    private final EmbeddedScreen terminal;
    final MachineAccess access = new MachineAccess(this);
    private boolean running = true;
    private final int tier;
    private final int capacity;
    private boolean geolyzer;
    private boolean solar;
    private MotionSensor sensor;
    private BlockPos last;

    private TabletComputer(ServerPlayer holder,ItemStack device,List<ItemStack> items) {
        super(holder.blockPosition(),OCBlocks.CASES.get(2).get().defaultBlockState());
        this.holder = holder;
        this.device = device;
        this.items = items;
        capacity = capacity(items);
        tier = WorkshopEntity.portableTier(items.get(WorkshopEntity.CASE)) == 4 ? 4 : 3;
        for (int i=0;i<WorkshopEntity.CASE;i++) parts.getItems().set(i,items.get(i));
        for (var stack : items) {
            var type = RobotUpgrade.typeOf(stack);
            switch (type) {
                case GEOLYZER -> geolyzer = true;
                case SOLAR_GENERATOR -> solar = true;
                case null, default -> {}
            }
        }
        setLevel(holder.level());
        grid = LevelComputers.grid(level);
        var tag = device.getOrDefault(CUSTOM_DATA,CustomData.EMPTY).copyTag();
        address = tag.read("oc_tablet",net.minecraft.core.UUIDUtil.CODEC).orElse(address);
        if (grid.network.contains(address)) address = UUID.randomUUID();
        last = getBlockPos();
        port = createPort();
        double stored = tag.getDoubleOr("oc_energy",capacity);
        power().configure(capacity,Double.isFinite(stored) ? Math.clamp(stored,0,capacity) : 0,power().unlimited());
        terminal = new EmbeddedScreen(this) {
            @Override void link() { port.connect(TabletComputer.this.port); }
            @Override public DisplayTier tier() { return DisplayTier.TWO; }
            @Override public boolean accessible(Player player) { return TabletComputer.this.accessible(player); }
            @Override public void setChanged() {}
        };
        terminal.setLevel(level);
        terminal.grid = grid;
        terminal.port = terminal.createPort();
        terminal.link();
    }

    static int capacity(List<ItemStack> parts) {
        int capacity = 10000;
        for (var stack : parts) {
            var type = RobotUpgrade.typeOf(stack);
            switch (type) {
                case BATTERY_1, BATTERY_2, BATTERY_3 -> capacity += 5000*(1+type.tier);
                case null, default -> {}
            }
        }
        return capacity;
    }

    public static boolean scan(ServerPlayer player,BlockPos pos) {
        var level = player.level();
        var pc = LevelComputers.grid(level).tablets.get(player.getMainHandItem());
        if (pc==null || !pc.accessible(player) || !pc.geolyzer || pc.session()==null
                || !level.isLoaded(pos) || !level.mayInteract(player,pos) || !pc.power().consume(10)) return false;
        var state = level.getBlockState(pos);
        return pc.session().machine.signal("tablet_use",Map.of(
                "name",net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
                "hardness",state.getDestroySpeed(level,pos),"metadata",0,"color",state.getMapColor(level,pos).col));
    }

    public static void use(ServerPlayer holder,ItemStack stack) {
        var tablets = LevelComputers.grid(holder.level()).tablets;
        var pc = tablets.get(stack);
        if (pc != null && (!pc.carried() || pc.holder != holder || holder.isShiftKeyDown())) {
            tablets.remove(stack);
            pc.setRemoved();
            pc = null;
        }
        if (holder.isShiftKeyDown()) {
            var parts = WorkshopEntity.portableParts(stack);
            if (!parts.isEmpty() && WorkshopEntity.portableTier(parts.get(WorkshopEntity.CASE))>=2)
                MenuRegistry.openExtendedMenu(holder,new Media(holder,stack,new java.util.ArrayList<>(parts)));
            return;
        }
        if (pc == null) {
            var parts = WorkshopEntity.portableParts(stack);
            if (parts.isEmpty()) return;
            pc = new TabletComputer(holder,stack,parts);
            tablets.put(stack,pc);
        }
        MenuRegistry.openExtendedMenu(holder,pc.terminal);
    }

    private static final class Media extends SimpleContainer implements dev.architectury.registry.menu.ExtendedMenuDataProvider<BlockPos> {
        private final ServerPlayer holder;
        private final ItemStack stack;
        private final List<ItemStack> parts;
        private static final int SLOT = CaseSocket.FLOPPY.ordinal();

        Media(ServerPlayer holder,ItemStack stack,List<ItemStack> parts) {
            super(1);
            this.holder = holder;
            this.stack = stack;
            this.parts = parts;
            getItems().set(0,parts.get(SLOT));
        }

        @Override public boolean stillValid(Player player) {
            return player==holder && player.getMainHandItem()==stack && player.mayBuild() && !player.isSpectator();
        }

        @Override public boolean canPlaceItem(int index,ItemStack disk) {
            var next = new java.util.ArrayList<>(parts);
            next.set(SLOT,disk.copyWithCount(1));
            return stillValid(holder) && !WorkshopEntity.portableParts(WorkshopEntity.pack(next)).isEmpty();
        }

        @Override public void setChanged() {
            super.setChanged();
            parts.set(SLOT,getItem(0));
            stack.set(CONTAINER,ItemContainerContents.fromItems(parts));
        }

        @Override public DiskDriveMenu createMenu(int id,net.minecraft.world.entity.player.Inventory inventory,Player player) {
            return new DiskDriveMenu(id,inventory,null,this);
        }

        @Override public net.minecraft.network.chat.Component getDisplayName() { return stack.getHoverName(); }
        @Override public BlockPos getExtraData(ServerPlayer player) { return player.blockPosition(); }
        @Override public net.minecraft.network.codec.StreamCodec<? super net.minecraft.network.RegistryFriendlyByteBuf,BlockPos> getExtraDataCodec() {
            return BlockPos.STREAM_CODEC;
        }
    }

    private boolean carried() {
        if (holder.isRemoved() || !holder.isAlive() || holder.level()!=level || holder.isSpectator() || !holder.mayBuild()) return false;
        var inventory = holder.getInventory();
        for (int i=0;i<inventory.getContainerSize();i++) if (inventory.getItem(i)==device) return true;
        return false;
    }

    void attach(CaseComputer session) {
        session.neighbor(address,"tablet").attach(new Component<>(TYPE,this),NEIGHBORS);
        for (int i=WorkshopEntity.DEVICE;i<items.size();i++) {
            var stack = items.get(i);
            if (stack.isEmpty()) continue;
            var type = RobotUpgrade.typeOf(stack);
            var node = session.neighbor(address,"upgrade/"+i);
            switch (type) {
                case GEOLYZER -> node.attach(Geolyzer.component(this),NEIGHBORS);
                case NAVIGATION -> node.attach(new Component<>(RobotNavigation.TYPE,new RobotNavigation(this,stack)),NEIGHBORS);
                case MOTION_SENSOR -> {
                    sensor = new MotionSensor(this);
                    sensor.connect(node,NEIGHBORS);
                }
                case SIGN -> node.attach(new Component<>(RobotTools.SIGN,new RobotTools(this,false)),NEIGHBORS);
                case PISTON, STICKY_PISTON -> node.attach(new Component<>(RobotTools.PISTON,
                        new RobotTools(this,type==RobotUpgrade.Type.STICKY_PISTON)),NEIGHBORS);
                default -> {}
            }
        }
    }

    boolean update() {
        if (!carried() || !running || device.isEmpty()) {
            setRemoved();
            return false;
        }
        var pos = getBlockPos();
        if (!last.equals(pos) && session()!=null) session().moved();
        last = pos;
        if (solar && level.isBrightOutside() && level.canSeeSky(pos.above()) && !level.isRainingAt(pos.above())) power().charge(1);
        if (sensor != null) sensor.tick();
        tick();
        if (session()!=null && !session().machine.executing()) prepareChip();
        store();
        if (!running && !error().isEmpty()) holder.sendOverlayMessage(net.minecraft.network.chat.Component.literal(error()));
        return true;
    }

    private void store() {
        if (device.isEmpty() || port==null) return;
        var contents = ItemContainerContents.fromItems(items);
        if (!contents.equals(device.get(CONTAINER))) device.set(CONTAINER,contents);
        var data = device.getOrDefault(CUSTOM_DATA,CustomData.EMPTY).copyTag();
        double energy = power().stored();
        if (!data.contains("oc_tablet") || data.getDoubleOr("oc_energy",-1)!=energy) {
            CustomData.update(CUSTOM_DATA,device,tag -> {
                tag.store("oc_tablet",net.minecraft.core.UUIDUtil.CODEC,address);
                tag.putDouble("oc_energy",energy);
            });
        }
    }

    @Override void leave() {
        running = false;
        store();
        terminal.setRemoved();
        removePort();
        grid = null;
    }

    @Override public boolean toggle() { running = !running; return true; }
    @Override public boolean powered() { return running; }
    @Override int capacity() { return capacity; }
    @Override int tier() { return tier; }
    @Override public BlockPos getBlockPos() { return holder.blockPosition(); }
    @Override Direction front() { return holder.getDirection(); }
    @Override public void setChanged() {}
    @Override public boolean accessible(Player player) {
        return player==holder && !isRemoved() && player.getMainHandItem()==device && carried();
    }
}
