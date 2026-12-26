package li.cil.oc;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.core.device.TextScreen;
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
import java.util.Optional;
import java.util.UUID;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

final class ComputerCaseEntity extends BlockEntity implements RuntimeHost, ExtendedMenuDataProvider<Integer> {
    private UUID address = UUID.randomUUID();
    private CaseComputer session;
    private long uptime;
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
    TextScreen screen() { return session == null ? null : session.screen; }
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

    boolean key(int id) {
        if (session == null) return false;
        int character = id >= 256 ? id - 256 : 0;
        if (!Character.isValidCodePoint(character) || character >= 0xd800 && character <= 0xdfff) return false;
        boolean control = id >= 65 && id <= 90;
        int code = switch (id) {
            case 199, 200, 201, 203, 205, 207, 208, 209, 210, 211 -> id;
            case 256 + 8 -> 14;
            case 256 + 9 -> 15;
            case 256 + 13 -> 28;
            case 256 + 32 -> 57;
            default -> {
                if (!control && Character.isISOControl(character)) yield -1;
                int key = control ? id : Character.toUpperCase(character);
                yield Math.max(0, "  1234567890-=  QWERTYUIOP[]  ASDFGHJKL;'`  ZXCVBNM,./".indexOf(key));
            }
        };
        if (code < 0) return false;
        if (control) session.keyboard.keyDown(0, 29);
        session.keyboard.keyDown(character, code);
        session.keyboard.keyUp(character, code);
        if (control) session.keyboard.keyUp(0, 29);
        return true;
    }

    void tick() {
        try {
            if (session == null) {
                error = "";
                session = new CaseComputer(this);
                session.boot(level.getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers"));
            }
            session.machine.tick();
            if (++uptime % 100 == 1) session.save();
            if (session.machine.lastError() != null) throw session.machine.lastError();
            if (session.machine.state() != Machine.State.STOPPED) return;
        } catch (Exception failure) {
            report(failure);
        }
        shutdown();
        level.setBlockAndUpdate(worldPosition, getBlockState().setValue(LIT, false));
    }

    private void report(Exception failure) {
        error = failure instanceof IOException ? "Disk or EEPROM unavailable"
                : failure.getMessage() == null ? "Computer failed" : failure.getMessage();
        OpenComputers.LOGGER.warn("Computer {} at {} failed", address, worldPosition, failure);
    }

    private void shutdown() {
        if (session != null) {
            try { session.close(); }
            catch (Exception failure) { report(failure); }
            session = null;
        }
        uptime = 0;
    }

    @Override public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (!state.getValue(LIT)) shutdown();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        shutdown();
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
        parts.getItems().clear();
        ContainerHelper.loadAllItems(input, parts.getItems());
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (session != null) {
            try { session.save(); }
            catch (IOException failure) { report(failure); }
        }
        output.store("address", UUIDUtil.CODEC, address);
        ContainerHelper.saveAllItems(output, parts.getItems());
    }

    @Override public long worldTime() { return level.getGameTime(); }
    @Override public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
    @Override public void save(UUID computer, String architecture, byte[] data) throws IOException {
        throw new IOException("Live Lua snapshots are unavailable");
    }
}
