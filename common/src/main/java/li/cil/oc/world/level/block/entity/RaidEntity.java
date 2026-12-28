package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.device.DiskFile;
import li.cil.oc.core.device.RaidArray;
import li.cil.oc.core.device.RaidController;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.inventory.RaidMenu;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.level.storage.CaseMedia;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.UUID;

import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;

public final class RaidEntity extends WiredEntity implements ExtendedMenuDataProvider<BlockPos> {
    private UUID id = UUID.randomUUID();
    private byte[] saved;
    private RaidController controller;
    private final UUID[] loaded = new UUID[RaidArray.BAYS];
    private long accesses, activityUntil, errorUntil;
    private boolean diskError;

    private final SimpleContainer parts = new SimpleContainer(RaidArray.BAYS) {
        @Override public void setChanged() {
            super.setChanged();
            if (controller != null) reconcile();
            RaidEntity.this.setChanged();
        }
    };

    public RaidEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.RAID.get(), pos, state);
    }

    public SimpleContainer inventory() { return parts; }
    public RaidController controller() { return controller; }
    public void markActivity() { activityUntil = level.getGameTime() + 6; }
    public void markError() { errorUntil = level.getGameTime() + 25; }
    public boolean isActive() { return level.getGameTime() < activityUntil; }
    public boolean hasError() { return diskError || level.getGameTime() < errorUntil; }

    public static boolean accepts(ItemStack stack) {
        return stack.getItem() instanceof HardwareItem item && item.type == HardwareItem.Type.HDD;
    }

    @Override Node createPort() {
        if (grid.network.contains(id)) id = UUID.randomUUID();
        controller = new RaidController(grid.network, id);
        reconcile();
        controller.power().configure(600, 0, OCConfig.UNLIMITED_POWER.get());
        if (saved != null) {
            try { controller.restore(saved); }
            catch (IOException | IllegalArgumentException invalid) {
                OpenComputers.LOGGER.warn("Cannot restore RAID mounts at {}", worldPosition, invalid);
            }
            saved = null;
        }
        var power = controller.power();
        power.configure(600, Math.min(600, power.stored()), OCConfig.UNLIMITED_POWER.get());
        return controller.port();
    }

    private void reconcile() {
        diskError = false;
        for (int i = 0; i < loaded.length; i++) {
            var stack = parts.getItem(i);
            var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
            String key = data.getStringOr("oc_id", "");
            if (loaded[i] != null && accepts(stack) && loaded[i].toString().equals(key)) continue;
            try {
                if (loaded[i] != null) controller.eject(i + 1);
                loaded[i] = null;
                if (!accepts(stack)) continue;
                boolean fresh = !data.contains("oc_id");
                var diskId = fresh ? UUID.randomUUID() : UUID.fromString(key);
                int capacity = 1048576 << (((HardwareItem) stack.getItem()).model - 1);
                var file = new DiskFile(CaseMedia.folder(level), diskId, capacity, fresh);
                try {
                    file.health().configure(OCConfig.driveHealth());
                    controller.insert(i + 1, file);
                } catch (IOException | RuntimeException failure) {
                    file.close();
                    throw failure;
                }
                loaded[i] = diskId;
                if (fresh) CustomData.update(CUSTOM_DATA, stack, tag -> tag.putString("oc_id", diskId.toString()));
            } catch (IOException | IllegalArgumentException invalid) {
                diskError = true;
                OpenComputers.LOGGER.warn("Cannot load RAID bay {} at {}", i + 1, worldPosition, invalid);
            }
        }
    }

    public boolean saveDisks() {
        if (controller == null) return false;
        try {
            saved = controller.snapshot();
            return true;
        } catch (IOException failure) {
            OpenComputers.LOGGER.warn("Cannot save RAID at {}", worldPosition, failure);
            return false;
        }
    }

    public void tick() {
        if (!active || controller == null || isRemoved()) return;
        if (controller.power().charge(OCConfig.ENERGY_PER_TICK.get()) > 0) setChanged();
        controller.tick();
        long now = level.getGameTime();
        if (accesses != controller.accesses() && activityUntil <= now + 2) {
            accesses = controller.accesses();
            setChanged();
            markActivity();
            CaseSignal.send(this, "hdd_access", null);
        }
        if (now % 20 == 0 && (diskError || switch (controller.status()) {
            case "inconsistent", "offline", "degraded" -> true;
            default -> false;
        })) CaseSignal.send(this, "raid_error", null);
        if (now % 100 == 0) saveDisks();
    }

    @Override void removePort() {
        if (controller == null) return;
        saveDisks();
        try { controller.close(); }
        catch (IOException failure) { OpenComputers.LOGGER.warn("Cannot close RAID at {}", worldPosition, failure); }
        controller = null;
        Arrays.fill(loaded, null);
        port = null;
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) {
            removePort();
            Containers.dropContents(level, pos, parts);
        }
        super.preRemoveSideEffects(pos, state);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (port != null) return;
        id = input.read("raid", UUIDUtil.CODEC).orElse(id);
        parts.getItems().clear();
        ContainerHelper.loadAllItems(input, parts.getItems());
        input.read("controller", Codec.BYTE_BUFFER).ifPresent(data -> {
            saved = new byte[data.remaining()];
            data.get(saved);
        });
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (controller != null) saveDisks();
        output.store("raid", UUIDUtil.CODEC, id);
        ContainerHelper.saveAllItems(output, parts.getItems());
        if (saved != null) output.store("controller", Codec.BYTE_BUFFER, ByteBuffer.wrap(saved));
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public RaidMenu createMenu(int id, Inventory inventory, Player player) {
        return new RaidMenu(id, inventory, this);
    }
    @Override public BlockPos getExtraData(ServerPlayer player) { return worldPosition; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, BlockPos> getExtraDataCodec() {
        return BlockPos.STREAM_CODEC;
    }
}
