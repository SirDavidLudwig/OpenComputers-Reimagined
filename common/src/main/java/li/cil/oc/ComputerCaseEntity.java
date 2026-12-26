package li.cil.oc;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.RuntimeHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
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
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

final class ComputerCaseEntity extends BlockEntity implements RuntimeHost, ExtendedMenuDataProvider<Integer> {
    private static final int MAX_IMAGE = 24 * 1024 * 1024;
    private UUID checkpoint;
    private UUID address = UUID.randomUUID();
    private CaseComputer session;
    private long uptime;
    private boolean refreshDue, saveDue;
    private String error = "";
    final SimpleContainer parts = new SimpleContainer(CaseSocket.values().length) {
        @Override public void setChanged() {
            super.setChanged();
            ComputerCaseEntity.this.setChanged();
        }
    };

    ComputerCaseEntity(BlockPos pos, BlockState state) {
        super(OpenComputers.CASE_ENTITY.get(), pos, state);
    }

    UUID address() { return address; }
    long uptime() { return uptime; }
    Machine.State state() { return session == null ? Machine.State.STOPPED : session.machine.state(); }
    String error() { return error; }
    void awaitExecution() {
        if (session != null) session.machine.awaitExecution();
    }

    TextScreen screen() {
        awaitExecution();
        return session == null || session.screens.isEmpty() ? null : session.screens.getFirst().display;
    }
    int tier() { return ((ComputerCaseBlock) getBlockState().getBlock()).tier; }
    boolean powered() { return getBlockState().getValue(LIT); }
    boolean toggle() { return level.setBlockAndUpdate(worldPosition, getBlockState().cycle(LIT)); }

    @Override public Component getDisplayName() { return Component.translatable("container.opencomputers.case"); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CaseMenu(id, inventory, tier(), this);
    }
    @Override public Integer getExtraData(ServerPlayer player) { return tier(); }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, Integer> getExtraDataCodec() {
        return ByteBufCodecs.VAR_INT;
    }

    void tick() {
        if (session == null && !LuaArchitecture.isAvailable()) {
            error = "Native Lua 5.3 unavailable";
            // Leave saved cases suspended so a compatible server can resume the checkpoint.
            if (checkpoint == null) stopCase();
            return;
        }
        try {
            if (session == null) {
                error = "";
                session = new CaseComputer(this);
                uptime = session.boot(folder());
            } else {
                refreshDue |= uptime % 4 == 0;
            }
            saveDue |= uptime % 100 == 0;
            if (!session.machine.executing()) {
                awaitExecution();
                if (session == null) return;
                if (refreshDue) session.refreshDisplays();
                if (saveDue) session.save();
                refreshDue = saveDue = false;
            }
            session.machine.tick();
            if (session == null) return;
            level.getChunkAt(worldPosition).markUnsaved();
            uptime++;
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
        level.setBlockAndUpdate(worldPosition, getBlockState().setValue(LIT, false));
    }

    private void report(Exception failure) {
        error = checkpoint != null && uptime == 0 ? "Cannot resume checkpoint"
                : failure instanceof IOException ? "Disk or EEPROM unavailable"
                : failure.getMessage() == null ? "Computer failed" : failure.getMessage();
        OpenComputers.LOGGER.warn("Computer {} at {} failed", address, worldPosition, failure);
    }

    private void powerOff() {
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
        refreshDue = saveDue = false;
    }

    @Override public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (!state.getValue(LIT)) powerOff();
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

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        shutdown();
        address = input.read("address", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
        checkpoint = input.read("checkpoint", UUIDUtil.CODEC).orElse(null);
        parts.getItems().clear();
        ContainerHelper.loadAllItems(input, parts.getItems());
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        awaitExecution();
        if (session != null) {
            try { session.checkpoint(uptime); }
            catch (Exception failure) { report(failure); }
        }
        if (checkpoint != null) output.store("checkpoint", UUIDUtil.CODEC, checkpoint);
        output.store("address", UUIDUtil.CODEC, address);
        ContainerHelper.saveAllItems(output, parts.getItems());
    }

    java.util.function.LongSupplier clock = System::nanoTime;
    @Override public long nanoTime() { return clock.getAsLong(); }
    @Override public boolean paused() {
        var server = level.getServer();
        return server.isPaused() || server.tickRateManager().isFrozen() || !level.shouldTickBlocksAt(worldPosition);
    }

    @Override public long worldTime() { return level.getGameTime(); }

    private Path folder() throws IOException {
        var folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Invalid computer folder");
        return folder;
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
