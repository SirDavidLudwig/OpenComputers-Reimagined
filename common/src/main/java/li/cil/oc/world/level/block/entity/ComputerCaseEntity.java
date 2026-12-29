package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.device.Modem;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.WirelessNetwork;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.runtime.Beep;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.core.runtime.RuntimeHost;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.level.block.ComputerCaseBlock;
import li.cil.oc.world.level.storage.CaseMedia;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static li.cil.oc.core.network.Visibility.NETWORK;
import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

public class ComputerCaseEntity extends RedstoneEntity implements RuntimeHost, ExtendedMenuDataProvider<Integer> {
    int capacity() { return 500; }
    private static final int MAX_IMAGE = 24 * 1024 * 1024;
    private UUID checkpoint;
    UUID address = UUID.randomUUID();
    private CaseComputer session;
    private long uptime;
    private double reserve;
    private boolean saveDue;
    private String error = "";
    private boolean floppyPresent;
    private long hdd, floppy;

    public final ComputerFeedback feedback = new ComputerFeedback(this, this::powered);

    final SimpleContainer parts = new SimpleContainer(CaseSocket.values().length) {
        @Override public ItemStack removeItem(int slot, int count) {
            if (slot == CaseSocket.EEPROM.ordinal() && !prepareChip()) return ItemStack.EMPTY;
            return super.removeItem(slot, count);
        }

        @Override public void setChanged() {
            super.setChanged();
            ComputerCaseEntity.this.setChanged();
            hardwareChanged();
            boolean present = !getItem(CaseSocket.FLOPPY.ordinal()).isEmpty();
            if (floppyPresent != present) {
                floppyPresent = present;
                CaseSignal.send(ComputerCaseEntity.this, present ? "floppy_insert" : "floppy_eject", null);
            }
        }
    };

    public static ComputerCaseEntity create(BlockPos pos, BlockState state) {
        return state.is(li.cil.oc.world.level.block.OCBlocks.MICROCONTROLLER.get())
                ? new MicrocontrollerEntity(pos,state) : new ComputerCaseEntity(pos,state);
    }

    public ComputerCaseEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.COMPUTER_CASE.get(), pos, state);
    }

    ComputerCaseEntity(BlockEntity chassis) {
        super(chassis.getType(), chassis.getBlockPos(), chassis.getBlockState());
    }

    public boolean hasFault() { return feedback.hasFault(); }
    public boolean diskActive() { return feedback.diskActive(); }

    public SimpleContainer inventory() { return parts; }

    @Override ComponentNetwork.Node createPort() {
        return poweredPort(grid.network.addNode(li.cil.oc.core.network.Visibility.NONE));
    }

    ComponentNetwork.Node poweredPort(ComponentNetwork.Node node) {
        node.addBuffer().configure(capacity(), reserve, unlimited());
        return node;
    }

    @Override boolean enabled() {
        for (var stack : parts.getItems())
            if (stack.getItem() instanceof HardwareItem item && item.type == HardwareItem.Type.REDSTONE) return true;
        return false;
    }

    Direction front() { return getBlockState().getValue(ComputerCaseBlock.FACING); }

    @Override Direction direction(int side) {
        var front = front();
        return switch (side) {
            case 2 -> front.getOpposite();
            case 3 -> front;
            case 4 -> front.getClockWise();
            case 5 -> front.getCounterClockWise();
            default -> super.direction(side);
        };
    }

    @Override public void event(int side, int old, int value) {
        if (session != null) session.redstoneChanged(side,old,value);
    }

    @Override public void wake() { if (!powered()) toggle(); }

    boolean hasCheckpoint() { return checkpoint != null; }

    public boolean editable() { return session != null || checkpoint == null; }

    public boolean prepareChip() {
        awaitExecution();
        try {
            if (session != null) session.saveChip();
            return true;
        } catch (IOException failure) {
            report(failure);
            return false;
        }
    }

    WirelessNetwork.Position radioPosition() {
        var pos = getBlockPos();
        return new WirelessNetwork.Position(pos.getX(), pos.getY(), pos.getZ());
    }

    Modem attachModem(ComponentNetwork.Node node, ItemStack stack, HardwareItem item) {
        var kind = item.type == HardwareItem.Type.MODEM ? Modem.Kind.WIRED
                : item.model == 1 ? Modem.Kind.WIRELESS_1 : Modem.Kind.WIRELESS_2;
        var modem = item.type == HardwareItem.Type.LINKED ? tunnels().attach(node, HardwareItem.channel(stack))
                : Modem.attach(node, kind, grid.air(level), radioPosition());
        var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var settings = new Modem.Settings(data.getDoubleOr("oc_strength", modem.settings().strength()),
                data.getString("oc_wake").orElse(null), data.getBooleanOr("oc_fuzzy", false));
        modem.configure(settings, new Modem.Host() {
            @Override public boolean active() {
                return active && !isRemoved() && level.isLoaded(getBlockPos());
            }

            @Override public void activity() {
                if (ComputerCaseEntity.this instanceof ServerBlade blade) blade.traffic = true;
            }

            @Override public void wake() {
                if (!powered() && active()) toggle();
            }

            @Override public void save(Modem.Settings value) {
                CustomData.update(CUSTOM_DATA, stack, tag -> {
                    tag.putDouble("oc_strength", value.strength());
                    if (value.wakeMessage() == null) tag.remove("oc_wake");
                    else tag.putString("oc_wake", value.wakeMessage());
                    tag.putBoolean("oc_fuzzy", value.fuzzy());
                });
                setChanged();
            }
        });
        return modem;
    }

    // A stopped case has no Lua session. Keep only cards listening for a wake message.
    private final java.util.List<ComponentNetwork.Node> standby = new java.util.ArrayList<>();

    private void clearStandby() {
        standby.forEach(ComponentNetwork.Node::remove);
        standby.clear();
    }

    void updateStandby() {
        clearStandby();
        if (port == null || powered() || isRemoved()) return;
        var cards = new java.util.ArrayList<ItemStack>();
        for (var socket : CaseSocket.values()) {
            if (socket.kind!=li.cil.oc.core.runtime.ComputerCase.Kind.CARD) continue;
            var stack = parts.getItem(socket.ordinal());
            if (socket.accepts(stack,tier(),this instanceof ServerBlade)) cards.add(stack);
        }
        if (this instanceof RobotComputer robot) cards.addAll(robot.bays.getItems());
        for (var stack : cards) {
            if (!(stack.getItem() instanceof HardwareItem item) || item.type != HardwareItem.Type.MODEM && item.type != HardwareItem.Type.WIRELESS
                    && item.type != HardwareItem.Type.LINKED) continue;
            var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
            if (!data.contains("oc_wake")) continue;
            try {
                var id = UUID.fromString(data.getStringOr("oc_id", ""));
                if (grid.network.contains(id)) continue;
                var card = grid.network.addNode(id, NETWORK);
                try {
                    var modem = attachModem(card, stack, item);
                    if (this instanceof ServerBlade blade) blade.patch(modem, stack);
                    card.connect(port);
                    standby.add(card);
                } catch (RuntimeException invalid) {
                    card.remove();
                    throw invalid;
                }
            } catch (IllegalArgumentException invalid) {
                OpenComputers.LOGGER.warn("Invalid wake settings at {}", getBlockPos(), invalid);
            }
        }
    }

    @Override public void clearRemoved() {
        super.clearRemoved();
        updateStandby();
    }

    @Override void removePort() {
        clearStandby();
        if (port != null) reserve = port.buffer().stored();
        super.removePort();
    }

    private void hardwareChanged() {
        awaitExecution();
        if (enabled()) sample();
        else {
            redstone.clear();
            redstone.restore(0,0);
        }
        if (session == null) {
            updateStandby();
            return;
        }
        try {
            session.reconfigure(folder());
            executionFinished(session);
        } catch (Exception failure) {
            report(failure);
            stopCase();
        }
    }

    @Override public ComponentNetwork componentNetwork() { return grid.network; }
    UUID address() { return address; }
    CaseComputer session() { return session; }
    long uptime() { return uptime; }
    Machine.State state() { return session == null ? Machine.State.STOPPED : session.machine.state(); }
    public String error() { return error; }
    void awaitExecution() {
        if (session != null) session.machine.awaitExecution();
    }

    TextScreen screen() {
        awaitExecution();
        return session == null || session.screens.isEmpty() ? null : session.screens.getFirst().display;
    }
    int tier() { return ((ComputerCaseBlock) getBlockState().getBlock()).tier; }
    public boolean powered() { return getBlockState().getValue(LIT); }
    public boolean toggle() { return level.setBlockAndUpdate(getBlockPos(), getBlockState().cycle(LIT)); }

    public boolean accessible(Player player) {
        return Container.stillValidBlockEntity(this, player);
    }

    @Override public Component getDisplayName() { return Component.translatable("container.opencomputers.case"); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CaseMenu(id, inventory, menuLayout(), this);
    }
    int menuLayout() { return tier(); }
    @Override public Integer getExtraData(ServerPlayer player) { return menuLayout(); }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, Integer> getExtraDataCodec() {
        return ByteBufCodecs.VAR_INT;
    }

    @Override public void beep(UUID computer, Beep sound) {
        CaseSignal.send(this, "beep", sound);
    }

    private boolean unlimited() { return tier() == 4 || OCConfig.UNLIMITED_POWER.get(); }

    public void scheduleTick() { grid.ticking.add(this); }

    EnergyBuffer power() { return port.buffer(); }
    void supply(Machine machine) { machine.usePower(power()); }

    void tick() {
        var power = power();
        if (power.unlimited() != unlimited()) power.configure(power.capacity(), power.stored(), unlimited());
        if (power.charge(OCConfig.ENERGY_PER_TICK.get()) > 0) setChanged();
        if (!powered()) return;
        if (session == null && !LuaArchitecture.isAvailable()) {
            error = "Native Lua 5.3 unavailable";
            // Leave saved cases suspended so a compatible server can resume the checkpoint.
            if (checkpoint == null) stopCase();
            return;
        }
        try {
            if (session == null) {
                error = "";
                hdd = floppy = 0;
                session = new CaseComputer(this);
                supply(session.machine);
                uptime = session.boot(folder());
            }
            session.sampleRadios();
            saveDue |= uptime % 100 == 0;
            if (!session.machine.executing()) {
                awaitExecution();
                if (session == null) return;
                session.reconnectFiles();
                session.refreshDisplays();
                if (saveDue) session.save();
                saveDue = false;
            }
            session.machine.tick(level.getGameTime());
            if (session == null) return;
            level.getChunkAt(getBlockPos()).markUnsaved();
            if (uptime++ % 4 == 0) {
                long drive = session.machine.driveAccesses(), disk = session.machine.floppyAccesses();
                if (drive != hdd) CaseSignal.send(this, "hdd_access", null);
                if (disk != floppy) CaseSignal.send(this, "floppy_access", null);
                hdd = drive;
                floppy = disk;
            }
            if (session.machine.lastError() != null) throw session.machine.lastError();
            return;
        } catch (Exception failure) {
            report(failure);
        }
        stopCase();
    }

    void executionFinished(CaseComputer current) {
        if (current != session) return;
        if (current.machine.lastError() != null) report(current.machine.lastError());
        if (state() == Machine.State.STOPPED || state() == Machine.State.CRASHED) stopCase();
        else current.screens.forEach(ScreenEntity::sync);
    }

    private void stopCase() {
        powerOff();
        if (!error.isEmpty()) CaseSignal.send(this, "fault", Beep.fault(error));
        if (powered()) toggle();
    }

    private void report(Exception failure) {
        error = checkpoint != null && uptime == 0 ? "Cannot resume checkpoint"
                : failure instanceof IOException ? "Disk or EEPROM unavailable"
                : failure.getMessage() == null ? "Computer failed" : failure.getMessage();
        OpenComputers.LOGGER.warn("Computer {} at {} failed", address, getBlockPos(), failure);
    }

    void powerOff() {
        redstone.clear();
        if (checkpoint != null && uptime > 0) {
            try { Files.deleteIfExists(folder().resolve(checkpoint + ".ocstate")); }
            catch (IOException failure) { report(failure); }
        }
        checkpoint = null;
        shutdown();
    }

    private void shutdown() {
        if (session != null) {
            var closing = session;
            session = null;
            try { closing.close(); }
            catch (Exception failure) { report(failure); }
        }
        uptime = 0;
        saveDue = false;
    }

    @Override public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (state.getValue(LIT)) feedback.fault = false;
        else {
            feedback.clearDisk();
            powerOff();
        }
        updateStandby();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        powerOff();
        if (!level.isClientSide()) Containers.dropContents(level, pos, parts);
        super.preRemoveSideEffects(pos, state);
    }

    @Override public void setRemoved() {
        shutdown();
        super.setRemoved();
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putBoolean("fault", !powered() && !error.isEmpty());
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        feedback.fault = input.getBooleanOr("fault", false);
        if (level != null && level.isClientSide()) return;
        shutdown();
        reserve = input.getDoubleOr("energy", 0);
        if (!Double.isFinite(reserve) || reserve < 0 || reserve > capacity()) reserve = 0;
        address = input.read("address", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
        checkpoint = input.read("checkpoint", UUIDUtil.CODEC).orElse(null);
        if (!(this instanceof ServerBlade)) {
            parts.getItems().clear();
            ContainerHelper.loadAllItems(input, parts.getItems());
        }
        floppyPresent = !parts.getItem(CaseSocket.FLOPPY.ordinal()).isEmpty();
        updateStandby();
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        awaitExecution();
        if (session != null) {
            try { session.checkpoint(uptime); }
            catch (Exception failure) { report(failure); }
        }
        if (checkpoint != null) output.store("checkpoint", UUIDUtil.CODEC, checkpoint);
        output.putDouble("energy", port == null ? reserve : port.buffer().stored());
        output.store("address", UUIDUtil.CODEC, address);
        if (!(this instanceof ServerBlade)) ContainerHelper.saveAllItems(output, parts.getItems());
    }

    java.util.function.LongSupplier clock = System::nanoTime;
    @Override public long nanoTime() { return clock.getAsLong(); }
    @Override public boolean paused() {
        var server = level.getServer();
        return server.isPaused() || server.tickRateManager().isFrozen() || !level.shouldTickBlocksAt(getBlockPos());
    }

    @Override public long worldTime() { return level.getGameTime(); }

    private Path folder() throws IOException {
        return CaseMedia.folder(level);
    }

    // Only a reference goes in block data. Native continuations must come from server storage.
    @Override public Optional<byte[]> load(UUID computer, String architecture) throws IOException {
        if (!address.equals(computer) || !"lua".equals(architecture) || checkpoint == null) return Optional.empty();
        var path = folder().resolve(checkpoint + ".ocstate");
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Missing computer checkpoint");
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(MAX_IMAGE);
            if (input.read() != -1) throw new IOException("Oversized computer checkpoint");
            return Optional.of(bytes);
        }
    }

    @Override public void save(UUID computer, String architecture, byte[] data) throws IOException {
        if (!address.equals(computer) || !"lua".equals(architecture) || data.length > MAX_IMAGE)
            throw new IOException("Invalid computer checkpoint");
        var id = checkpoint == null ? UUID.randomUUID() : checkpoint;
        var folder = folder();
        var temp = Files.createTempFile(folder, "case-", ".tmp");
        try {
            Files.write(temp, data, NOFOLLOW_LINKS);
            Files.move(temp, folder.resolve(id + ".ocstate"), ATOMIC_MOVE, REPLACE_EXISTING);
            checkpoint = id;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
