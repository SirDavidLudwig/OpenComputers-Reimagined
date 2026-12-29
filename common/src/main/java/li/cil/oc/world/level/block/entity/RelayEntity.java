package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.device.Relay;
import li.cil.oc.core.device.WirelessNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.inventory.RelayMenu;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.UUID;

public final class RelayEntity extends WiredEntity implements ExtendedMenuDataProvider<BlockPos> {
    private UUID id = UUID.randomUUID();
    private byte[] saved;
    Relay relay;
    private long activityUntil;

    final SimpleContainer parts = new SimpleContainer(4) {
        @Override public void setChanged() {
            super.setChanged();
            if (relay != null) configure();
            RelayEntity.this.setChanged();
        }
    };

    public RelayEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.RELAY.get(), pos, state);
    }

    public SimpleContainer inventory() { return parts; }

    public void markActivity() { activityUntil = level.getGameTime() + 20; }
    public boolean isActive() { return level.getGameTime() < activityUntil; }

    public static boolean accepts(int slot, ItemStack stack) {
        if (!(stack.getItem() instanceof HardwareItem item) || item.tier() > 3) return false;
        return switch (item.type) {
            case CPU, APU -> slot == 0;
            case RAM -> slot == 1;
            case HDD -> slot == 2;
            case WIRELESS, LINKED -> slot == 3;
            default -> false;
        };
    }

    private int model(int slot) {
        var stack = parts.getItem(slot);
        if (!accepts(slot,stack)) return 0;
        var part = (HardwareItem)stack.getItem();
        return slot == 0 ? part.tier() : part.model;
    }

    private void configure() {
        relay.upgrades(model(0), model(1), model(2));
        var card = parts.getItem(3);
        boolean linked = model(3) == 3;
        relay.radio(linked ? 0 : model(3));
        relay.link(tunnels(), linked ? HardwareItem.channel(card) : null);
    }

    @Override Node createPort() {
        relay = new Relay(grid.network, id, grid.air(level),
                new WirelessNetwork.Position(worldPosition.getX(), worldPosition.getY(), worldPosition.getZ()));
        if (!id.equals(relay.id())) {
            id = relay.id();
            setChanged();
        }
        configure();
        relay.power().configure(600, 0, OCConfig.UNLIMITED_POWER.get());
        if (saved != null) {
            try { relay.restore(saved); }
            catch (IOException invalid) { OpenComputers.LOGGER.warn("Invalid relay queue at {}",worldPosition,invalid); }
            saved = null;
        }
        var battery = relay.power();
        battery.configure(600, Math.min(600,battery.stored()), OCConfig.UNLIMITED_POWER.get());
        relay.onChanged(this::setChanged);
        return relay.side(0);
    }

    @Override EnergyBuffer battery() { return relay == null ? null : relay.power(); }

    @Override Node port(Direction side) { return relay.side(side.ordinal()); }

    public Relay relay() { return relay; }

    public void scheduleTick() { grid.relays.add(this); }

    void tick() {
        var battery = relay.power();
        if (battery.charge(OCConfig.ENERGY_PER_TICK.get()) > 0) setChanged();
        if (!battery.unlimited()) {
            double needed = Math.min(10, battery.capacity() - battery.stored());
            for (var side : Direction.values()) {
                // Subtracting a fractional top-up can leave a rounding remainder below one energy quantum.
                if (needed <= Math.ulp(battery.capacity())) break;
                var source = port(side).networkPower();
                if (source == null || source.unlimited()) continue;
                double amount = Math.min(needed, source.totalStored());
                if (amount > 0 && source.consume(amount)) {
                    needed -= battery.charge(amount);
                    setChanged();
                }
            }
        }
        if (relay.tick() > 0 && activityUntil <= level.getGameTime() + 15) {
            markActivity();
            CaseSignal.send(this, "relay", null);
        }
    }

    @Override void removePort() {
        if (relay == null) return;
        saved = relay.save();
        relay.close();
        relay = null;
        port = null;
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) Containers.dropContents(level, pos, parts);
        super.preRemoveSideEffects(pos, state);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (port != null) return;
        id = input.read("relay", UUIDUtil.CODEC).orElse(id);
        parts.getItems().clear();
        ContainerHelper.loadAllItems(input, parts.getItems());
        input.read("pending", Codec.BYTE_BUFFER).ifPresent(data -> {
            saved = new byte[data.remaining()];
            data.get(saved);
        });
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("relay", UUIDUtil.CODEC, id);
        ContainerHelper.saveAllItems(output, parts.getItems());
        var state = relay == null ? saved : relay.save();
        if (state != null) output.store("pending", Codec.BYTE_BUFFER, ByteBuffer.wrap(state));
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public RelayMenu createMenu(int id, Inventory inventory, Player player) {
        return new RelayMenu(id, inventory, this);
    }
    @Override public BlockPos getExtraData(ServerPlayer player) { return worldPosition; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, BlockPos> getExtraDataCodec() {
        return BlockPos.STREAM_CODEC;
    }
}
