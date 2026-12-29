package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.device.DiskFile;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.DiskDrive;
import li.cil.oc.core.device.FloppyDisk;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.inventory.DiskDriveMenu;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.level.block.DiskDriveBlock;
import li.cil.oc.world.level.storage.CaseMedia;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;

public class DiskDriveEntity extends WiredEntity implements ExtendedMenuDataProvider<BlockPos> {
    final SimpleContainer slot = new SimpleContainer(1) {
        @Override public void setChanged() {
            super.setChanged();
            changed();
        }
    };
    UUID address = UUID.randomUUID();
    // A physical ejection invalidates suspended handles even if the same floppy comes back.
    UUID mount = UUID.randomUUID();
    private DiskDrive drive;
    private ItemStack inserted = ItemStack.EMPTY;
    private DiskFile media;
    private FloppyDisk floppy;
    private long accesses, nextSound;
    private long activityUntil;

    public DiskDriveEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.DISK_DRIVE.get(), pos, state);
    }

    DiskDriveEntity(RackEntity rack) {
        super(OCBlockEntityTypes.RACK.get(), rack.getBlockPos(), rack.getBlockState());
    }

    public boolean accessible(Player player) {
        return net.minecraft.world.Container.stillValidBlockEntity(this, player);
    }

    public SimpleContainer inventory() { return slot; }

    @Override protected void applyImplicitComponents(net.minecraft.core.component.DataComponentGetter components) {
        super.applyImplicitComponents(components);
        if (this instanceof RackDrive || !slot.isEmpty()) return;
        var contents=components.get(net.minecraft.core.component.DataComponents.CONTAINER);
        if (contents==null || contents.size()!=1) return;
        var disk=contents.copyOne();
        if (accepts(disk) && disk.getCount()==1) slot.setItem(0,disk);
    }

    public void markActivity() { activityUntil = level.getGameTime() + 8; }
    public boolean isActive() { return level.getGameTime() < activityUntil; }

    public static boolean accepts(ItemStack stack) {
        return stack.getItem() instanceof HardwareItem item &&
                (item.type == HardwareItem.Type.FLOPPY || item.type == HardwareItem.Type.INSTALLER);
    }

    @Override Node createPort() {
        if (grid.network.contains(address)) {
            address = UUID.randomUUID();
            setChanged();
        }
        var node = grid.network.addNode(address, NETWORK);
        drive = new DiskDrive(node, this::eject);
        grid.drives.put(address, this);
        mount();
        return node;
    }

    private void mount() {
        inserted = slot.getItem(0);
        if (inserted.isEmpty() || !accepts(inserted)) return;
        try {
            var tag = inserted.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
            boolean fresh = !tag.contains("oc_id");
            var id = fresh ? UUID.randomUUID() : UUID.fromString(tag.getStringOr("oc_id", ""));
            if (grid.network.contains(id)) throw new IOException("Disk in use");
            Component<MemoryFileSystem> filesystem;
            if (((HardwareItem) inserted.getItem()).type == HardwareItem.Type.INSTALLER) {
                filesystem = CaseMedia.installer(inserted);
            } else {
                media = new DiskFile(CaseMedia.folder(level), id, FloppyDisk.CAPACITY, fresh);
                floppy = new FloppyDisk(BlockDevice.wrap(media.bytes));
                filesystem = new Component<>(MemoryFileSystem.TYPE, floppy.filesystem());
            }
            if (fresh) {
                CustomData.update(CUSTOM_DATA, inserted, data -> data.putString("oc_id", id.toString()));
                setChanged();
            }
            drive.insert(grid.network.addNode(id, NETWORK), filesystem);
        } catch (Exception failure) {
            OpenComputers.LOGGER.warn("Cannot mount floppy at {}", worldPosition, failure);
            release();
        }
    }

    public boolean saveDisk() {
        if (floppy == null) return true;
        try {
            synchronized (floppy.filesystem()) {
                floppy.flush();
                media.save();
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            OpenComputers.LOGGER.warn("Cannot save floppy at {}", worldPosition, failure);
            return false;
        }
    }

    private void release() {
        drive.remove();
        if (media != null) {
            saveDisk();
            try { media.close(); }
            catch (IOException failure) { OpenComputers.LOGGER.warn("Cannot close floppy", failure); }
        }
        media = null;
        floppy = null;
    }

    private void changed() {
        if (drive == null) return;
        var stack = slot.isEmpty() ? ItemStack.EMPTY : slot.getItem(0);
        if (stack == inserted) return;
        mount = UUID.randomUUID();
        if (inserted != ItemStack.EMPTY) {
            release();
            inserted = ItemStack.EMPTY;
            CaseSignal.send(this, "floppy_eject", null);
        }
        if (!stack.isEmpty()) {
            mount();
            CaseSignal.send(this, "floppy_insert", null);
        }
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
    }

    public boolean eject(double velocity) {
        if (!active || isRemoved() || slot.isEmpty() || !saveDisk()) return false;
        var front = getBlockState().getValue(DiskDriveBlock.FACING);
        var pos = Vec3.atCenterOf(worldPosition).add(front.getUnitVec3().scale(0.75));
        var item = new ItemEntity(level, pos.x, pos.y, pos.z, slot.removeItem(0, 1));
        item.setDefaultPickUpDelay();
        item.push(front.getStepX() * velocity, 0, front.getStepZ() * velocity);
        level.addFreshEntity(item);
        return true;
    }

    public void tick() {
        if (drive == null || !active) return;
        long now = level.getGameTime();
        if (drive.accesses() != accesses && now >= nextSound) {
            accesses = drive.accesses();
            nextSound = now + 10;
            CaseSignal.send(this, "floppy_access", null);
        }
        if (floppy != null && now % 100 == 0) saveDisk();
    }

    @Override void removePort() {
        if (drive != null) {
            release();
            grid.drives.remove(address, this);
            drive = null;
        }
        super.removePort();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) Containers.dropContents(level, pos, slot);
        super.preRemoveSideEffects(pos, state);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        if (accepts(slot.getItem(0))) {
            var item = (HardwareItem) slot.getItem(0).getItem();
            tag.putString("disk", BuiltInRegistries.ITEM.getKey(item).getPath());
        }
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (level != null && level.isClientSide()) {
            String disk = input.getStringOr("disk", "");
            slot.setItem(0, disk.isEmpty() ? ItemStack.EMPTY : BuiltInRegistries.ITEM
                    .getValue(OpenComputers.id(disk)).getDefaultInstance());
            return;
        }
        if (port != null) return;
        mount = input.read("mount", UUIDUtil.CODEC).orElse(mount);
        address = input.read("address", UUIDUtil.CODEC).orElse(address);
        if (this instanceof RackDrive) return;
        slot.getItems().clear();
        ContainerHelper.loadAllItems(input, slot.getItems());
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        saveDisk();
        output.store("mount", UUIDUtil.CODEC, mount);
        output.store("address", UUIDUtil.CODEC, address);
        if (!(this instanceof RackDrive)) ContainerHelper.saveAllItems(output, slot.getItems());
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public DiskDriveMenu createMenu(int id, Inventory inventory, Player player) {
        return new DiskDriveMenu(id, inventory, this);
    }
    @Override public BlockPos getExtraData(ServerPlayer player) { return worldPosition; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, BlockPos> getExtraDataCodec() {
        return BlockPos.STREAM_CODEC;
    }
}
