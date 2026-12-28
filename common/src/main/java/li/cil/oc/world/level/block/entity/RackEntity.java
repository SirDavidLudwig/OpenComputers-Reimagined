package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.device.Relay;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.world.inventory.RackMenu;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.ChestLidController;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class RackEntity extends PowerEntity implements ExtendedMenuDataProvider<BlockPos> {
    public static final int BAYS = 4;
    public enum Bus { BACK, TOP, BOTTOM, LEFT, RIGHT, NONE }
    private static final Bus[] BUSES = Bus.values();
    private final WiredEntity[] mounts = new WiredEntity[BAYS];
    // Two blade status bits per bay, two presence masks, then three bits per disk type or remote count.
    public static final int DRIVE = 1 << 8;
    public static final int TERMINAL = 1 << 12;
    private final ComputerFeedback[] feedback = new ComputerFeedback[BAYS];
    private final int[] routes = new int[BAYS];
    private int lights;
    private int open, networkLights;
    private final ChestLidController[] drawers = new ChestLidController[BAYS];
    private Relay relay;
    private byte[] pending;

    public boolean relaying() { return relay != null; }

    public void toggleRelay() {
        if (relay == null) connectRelay();
        else {
            relay.close();
            relay = null;
        }
        setChanged();
    }

    private void connectRelay() {
        relay = new Relay(grid.network, UUID.randomUUID(), grid.air(level), null);
        for (var side : Direction.values()) {
            var plug = relay.side(side.ordinal());
            plug.setVisibility(Visibility.NONE);
            if (side != getBlockState().getValue(FACING)) plug.connect(port(side));
        }
        if (pending != null) {
            try { relay.restore(pending); }
            catch (IOException invalid) { OpenComputers.LOGGER.warn("Invalid rack queue at {}", worldPosition, invalid); }
            pending = null;
        }
        relay.active(active);
        relay.onChanged(this::setChanged);
    }

    public int status(int bay) { return (lights >> (bay * 2)) & 3; }

    public ComputerFeedback feedback(int bay) {
        if (feedback[bay] == null) feedback[bay] = new ComputerFeedback(this, () -> status(bay) == 2);
        return feedback[bay];
    }

    private final SimpleContainer bays = new SimpleContainer(BAYS) {
        @Override public void setChanged() {
            super.setChanged();
            if (port == null) return;
            for (int i = 0; i < BAYS; i++) {
                var stack = getItem(i);
                var current = mounts[i];
                if (current != null && !stack.isEmpty() && stack == switch (current) {
                    case ServerBlade blade -> blade.item;
                    case RackDrive drive -> drive.item;
                    case TerminalServer terminal -> terminal.item;
                    default -> null;
                }) continue;
                if (current != null) current.setRemoved();
                mounts[i] = createMount(i, stack);
                if (mounts[i] != null) mount(i);
            }
            sync();
        }
    };

    public RackEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.RACK.get(), pos, state);
    }

    static UUID address(ItemStack item) {
        var tag = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        try { return UUID.fromString(tag.getStringOr("oc_id", "")); }
        catch (IllegalArgumentException invalid) {
            var id = UUID.randomUUID();
            CustomData.update(DataComponents.CUSTOM_DATA, item, data -> data.putString("oc_id", id.toString()));
            return id;
        }
    }

    public static boolean accepts(ItemStack stack) {
        return stack.getCount() == 1 && stack.getItem() instanceof HardwareItem item && switch (item.type) {
            case SERVER, RACK_DRIVE, TERMINAL_SERVER -> true;
            default -> false;
        };
    }

    private WiredEntity createMount(int bay, ItemStack stack) {
        if (!accepts(stack)) return null;
        return switch (((HardwareItem) stack.getItem()).type) {
            case SERVER -> new ServerBlade(this, bay, stack);
            case RACK_DRIVE -> new RackDrive(this, bay, stack);
            case TERMINAL_SERVER -> new TerminalServer(this, bay, stack);
            default -> null;
        };
    }

    public SimpleContainer inventory() { return bays; }
    public ServerBlade blade(int bay) { return mounts[bay] instanceof ServerBlade blade ? blade : null; }
    public DiskDriveEntity drive(int bay) { return mounts[bay] instanceof RackDrive drive ? drive : null; }

    public boolean open(int bay, ServerPlayer player) {
        if (mounts[bay] instanceof ServerBlade blade) {
            MenuRegistry.openExtendedMenu(player, blade);
            blade.editors.add(player);
        } else if (mounts[bay] instanceof RackDrive drive) MenuRegistry.openExtendedMenu(player, drive);
        else return false;
        return true;
    }

    public boolean pair(int bay, ServerPlayer player) {
        return mounts[bay] instanceof TerminalServer terminal && terminal.pair(player);
    }

    public int route(int bay) { return routes[bay]; }
    public int lights() { return lights; }
    public int networkLights() { return networkLights; }

    private Node bus(int bay) { return bus(BUSES[routes[bay]]); }

    Node bus(Bus route) {
        var front = getBlockState().getValue(FACING);
        return switch (route) {
            case BACK -> port(front.getOpposite());
            case TOP -> port(Direction.UP);
            case BOTTOM -> port(Direction.DOWN);
            case LEFT -> port(front.getClockWise());
            case RIGHT -> port(front.getCounterClockWise());
            case NONE -> null;
        };
    }

    private void mount(int bay) {
        var device = mounts[bay];
        device.setLevel(level);
        device.clearRemovalFlag();
        device.grid = grid;
        device.active = active;
        device.port = device.createPort();
        if (device instanceof ServerBlade blade) {
            blade.updateStandby();
            blade.sample();
        }
        connect(bay);
    }

    void connect(int bay) {
        var bus = bus(bay);
        if (bus != null) mounts[bay].port.connect(bus);
    }

    public void cycle(int bay) {
        var device = mounts[bay];
        var previous = bus(bay);
        routes[bay] = (routes[bay] + 1) % BUSES.length;
        if (device != null) grid.network.batch(() -> {
            if (previous != null) device.port.disconnect(previous);
            connect(bay);
        });
        setChanged();
    }

    @Override Node createPort() {
        var node = super.createPort();
        if (pending != null) connectRelay();
        for (int i = 0; i < BAYS; i++) if (mounts[i] != null) mount(i);
        return node;
    }

    @Override void removePort() {
        open = networkLights = 0;
        for (var device : mounts) if (device != null) device.setRemoved();
        if (relay != null) {
            pending = relay.save();
            relay.close();
            relay = null;
        }
        super.removePort();
    }

    @Override void link() {
        super.link();
        if (relay != null) relay.active(active);
        for (var device : mounts) if (device != null) device.active = active;
    }

    @Override void balance(List<EnergyBuffer> cells) {
        // Isolating the data bus must not unplug a blade from the backplane's power.
        List<EnergyBuffer> buffers = cells;
        for (int i = 0; i < BAYS; i++) {
            if (blade(i) == null || BUSES[routes[i]] != Bus.NONE) continue;
            if (buffers == cells) buffers = new ArrayList<>(cells);
            buffers.add(blade(i).port.buffer());
        }
        EnergyBuffer.balance(buffers);
    }

    public void scheduleTick() {
        if (relay != null) relay.tick();
        int editing = 0, traffic = 0;
        for (var device : mounts) {
            if (device instanceof ServerBlade blade) {
                blade.scheduleTick();
                if (blade.editing()) editing |= 1 << blade.bay;
                if (blade.tickNetworkLight()) traffic |= 1 << blade.bay;
            }
            if (device instanceof RackDrive drive) drive.tick();
        }
        if (open != editing || networkLights != traffic) {
            networkLights = traffic;
            open = editing;
            var state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    public void tickDrawers() {
        for (int i = 0; i < BAYS; i++) {
            boolean extend = (open & (1 << i)) != 0;
            if (drawers[i] == null) {
                if (!extend || status(i) == 0) continue;
                drawers[i] = new ChestLidController();
            }
            drawers[i].shouldBeOpen(extend);
            drawers[i].tickLid();
        }
    }

    public float openness(int bay, float partialTick) {
        return drawers[bay] == null ? 0 : drawers[bay].getOpenness(partialTick);
    }

    void sync() {
        int value = 0;
        for (int i = 0; i < BAYS; i++) {
            if (mounts[i] instanceof RackDrive drive) {
                var stack = drive.inventory().getItem(0);
                int disk = !DiskDriveEntity.accepts(stack) ? 0 :
                        ((HardwareItem) stack.getItem()).type == HardwareItem.Type.INSTALLER ? 2 : 1;
                value |= (DRIVE << i) | (disk << (16 + 3 * i));
            }
            if (mounts[i] instanceof TerminalServer terminal)
                value |= (TERMINAL << i) | (terminal.paired() << (16 + 3 * i));
            var blade = blade(i);
            if (blade != null) value |= (blade.powered() ? 2 : blade.error().isEmpty() ? 1 : 3) << (2 * i);
        }
        setChanged();
        if (lights == value) return;
        lights = value;
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("lights", lights);
        // Editors are transient. New chunk watchers need the current target, world saves do not.
        if (open != 0) tag.putInt("open", open);
        if (networkLights != 0) tag.putInt("network", networkLights);
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        lights = input.getIntOr("lights", 0);
        open = input.getIntOr("open", 0);
        networkLights = input.getIntOr("network", 0);
        for (int i = 0; i < BAYS; i++) if (status(i) == 0) drawers[i] = null;
        for (int i = 0; i < BAYS; i++) if (feedback[i] != null) {
            feedback[i].fault = status(i) == 3;
            if (status(i) != 2 && (lights & (DRIVE << i)) == 0) feedback[i].clearDisk();
        }
        if (port != null || level != null && level.isClientSide()) return;
        pending = input.read("relay", Codec.BYTE_BUFFER).map(data -> {
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            return bytes;
        }).orElse(null);
        bays.getItems().clear();
        ContainerHelper.loadAllItems(input, bays.getItems());
        for (int i = 0; i < BAYS; i++) {
            routes[i] = Math.clamp(input.getIntOr("route" + i, 0), 0, BUSES.length - 1);
            var item = bays.getItem(i);
            mounts[i] = createMount(i, item);
            if (mounts[i] != null) mounts[i].loadAdditional(input.childOrEmpty("blade" + i));
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("lights", lights);
        var queue = relay == null ? pending : relay.save();
        if (queue != null) output.store("relay", Codec.BYTE_BUFFER, ByteBuffer.wrap(queue));
        for (int i = 0; i < BAYS; i++) {
            output.putInt("route" + i, routes[i]);
            if (mounts[i] != null) mounts[i].saveAdditional(output.child("blade" + i));
        }
        ContainerHelper.saveAllItems(output, bays.getItems());
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) {
            for (var device : mounts) if (device instanceof ServerBlade blade) {
                if (blade.powered()) blade.toggle();
                blade.pack();
            }
            Containers.dropContents(level, pos, bays);
        }
        super.preRemoveSideEffects(pos, state);
    }

    @Override public Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public RackMenu createMenu(int id, Inventory inventory, Player player) {
        return new RackMenu(id, inventory, this);
    }
    @Override public BlockPos getExtraData(ServerPlayer player) { return worldPosition; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, BlockPos> getExtraDataCodec() {
        return BlockPos.STREAM_CODEC;
    }
}
