package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import com.mojang.serialization.Codec;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class RackEntity extends PowerEntity implements ExtendedMenuDataProvider<BlockPos> {
    public static final int BAYS = 4;
    public enum Bus { BACK, TOP, BOTTOM, LEFT, RIGHT, NONE }
    private static final Bus[] BUSES = Bus.values();
    private final ServerBlade[] blades = new ServerBlade[BAYS];
    private final int[] routes = new int[BAYS];
    private int lights;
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
    private final ComputerFeedback[] feedback = new ComputerFeedback[BAYS];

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
                var blade = blades[i];
                if (blade != null && !stack.isEmpty() && blade.item == stack) continue;
                if (blade != null) {
                    blade.setRemoved();
                    blades[i] = null;
                }
                if (accepts(stack)) {
                    blades[i] = new ServerBlade(RackEntity.this, i, stack);
                    mount(i);
                }
            }
            sync();
        }
    };

    public RackEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.RACK.get(), pos, state);
    }

    public static boolean accepts(ItemStack stack) {
        return stack.getCount() == 1 && stack.getItem() instanceof HardwareItem item && item.type == HardwareItem.Type.SERVER;
    }

    public SimpleContainer inventory() { return bays; }
    public ServerBlade blade(int bay) { return blades[bay]; }
    public int route(int bay) { return routes[bay]; }
    public int lights() { return lights; }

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
        var blade = blades[bay];
        blade.mount();
        var bus = bus(bay);
        if (bus != null) blade.port.connect(bus);
    }

    public void cycle(int bay) {
        var blade = blades[bay];
        var previous = bus(bay);
        routes[bay] = (routes[bay] + 1) % BUSES.length;
        if (blade != null) grid.network.batch(() -> {
            if (previous != null) blade.port.disconnect(previous);
            var next = bus(bay);
            if (next != null) blade.port.connect(next);
        });
        setChanged();
    }

    @Override Node createPort() {
        var node = super.createPort();
        if (pending != null) connectRelay();
        for (int i = 0; i < BAYS; i++) if (blades[i] != null) mount(i);
        return node;
    }

    @Override void removePort() {
        for (var blade : blades) if (blade != null) blade.setRemoved();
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
        for (var blade : blades) if (blade != null) blade.active = active;
    }

    @Override void balance(List<EnergyBuffer> cells) {
        // Isolating the data bus must not unplug a blade from the backplane's power.
        List<EnergyBuffer> buffers = cells;
        for (int i = 0; i < BAYS; i++) {
            if (blades[i] == null || BUSES[routes[i]] != Bus.NONE) continue;
            if (buffers == cells) buffers = new ArrayList<>(cells);
            buffers.add(blades[i].port.buffer());
        }
        EnergyBuffer.balance(buffers);
    }

    public void scheduleTick() {
        if (relay != null) relay.tick();
        for (var blade : blades) if (blade != null) blade.scheduleTick();
    }

    void sync() {
        int value = 0;
        for (int i = 0; i < BAYS; i++) {
            var blade = blades[i];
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
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        lights = input.getIntOr("lights", 0);
        for (int i = 0; i < BAYS; i++) if (feedback[i] != null) {
            feedback[i].fault = status(i) == 3;
            if (status(i) != 2) feedback[i].clearDisk();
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
            blades[i] = accepts(item) ? new ServerBlade(this, i, item) : null;
            if (blades[i] != null) blades[i].loadAdditional(input.childOrEmpty("blade" + i));
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("lights", lights);
        var queue = relay == null ? pending : relay.save();
        if (queue != null) output.store("relay", Codec.BYTE_BUFFER, ByteBuffer.wrap(queue));
        for (int i = 0; i < BAYS; i++) {
            output.putInt("route" + i, routes[i]);
            if (blades[i] != null) blades[i].saveAdditional(output.child("blade" + i));
        }
        ContainerHelper.saveAllItems(output, bays.getItems());
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) {
            for (var blade : blades) if (blade != null) {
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
