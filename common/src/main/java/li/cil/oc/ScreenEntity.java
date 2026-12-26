package li.cil.oc;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.Machine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.ByteBuffer;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;

final class ScreenEntity extends BlockEntity implements ExtendedMenuDataProvider<BlockPos> {
    private UUID address = UUID.randomUUID();
    private final Map<BlockPos, Keyboard> keyboards = new LinkedHashMap<>();
    private CaseComputer session;
    private Node panel;
    private long revision;
    private byte[] frame = new byte[0];
    TextScreen display;

    ScreenEntity(BlockPos pos, BlockState state) {
        super(OpenComputers.SCREEN_ENTITY.get(), pos, state);
    }

    UUID address() { return address; }

    ComputerCaseEntity computer() {
        ComputerCaseEntity owner = null;
        for (var direction : Direction.values()) {
            if (direction == getBlockState().getValue(ScreenBlock.FACING)) continue;
            var pos = worldPosition.relative(direction);
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof ComputerCaseEntity computer) {
                // A physical screen cannot bridge two private runtimes.
                if (owner != null) return null;
                owner = computer;
            }
        }
        return owner;
    }

    void connect(CaseComputer computer) {
        if (session != null) disconnect(session);
        // Structure copies can carry the address of an already connected screen.
        if (computer.machine.node().canReach(address)) {
            address = UUID.randomUUID();
            display = null;
            setChanged();
        }
        panel = computer.neighbor(address);
        session = computer;
        revision = -1;
        if (display == null || display.showingError())
            display = new TextScreen(((ScreenBlock) getBlockState().getBlock()).tier);
        var methods = new HashMap<>(TextScreen.TYPE.methods());
        methods.put("getKeyboards", new Callback<>("Attached keyboard addresses", 16, Callback.Access.METHOD,
                (device, caller, args) -> new Object[]{keyboards.values().stream()
                        .map(key -> key.node().address().toString()).toList()}));
        panel.attach(new Component<>(new ComponentType<>(TextScreen.TYPE.name(), methods), display), NEIGHBORS);
    }

    void disconnect(CaseComputer computer) {
        if (session != computer) return;
        session.machine.awaitExecution();
        if (session != computer) return;
        keyboards.values().forEach(key -> key.node().remove());
        keyboards.clear();
        panel.remove();
        panel = null;
        session = null;
        // A network disconnect leaves the physical screen intact. Shutdown clears it unless it crashed.
        if (computer.machine.state() == Machine.State.CLOSED && !display.showingError()) display = null;
        if (!isRemoved()) level.blockEntityChanged(worldPosition);
        sync();
    }

    void refresh() {
        for (var direction : Direction.values()) {
            var pos = worldPosition.relative(direction);
            if (worldPosition.equals(KeyboardBlock.screen(level, pos))) {
                keyboards.computeIfAbsent(pos, key -> {
                    var keyboard = new Keyboard(session.neighbor(address, direction.getName()), session.machine);
                    keyboard.node().attach(new Component<>(Keyboard.TYPE, keyboard), NEIGHBORS);
                    return keyboard;
                });
            } else {
                var removed = keyboards.remove(pos);
                if (removed != null) removed.node().remove();
            }
        }
    }

    boolean hasKeyboard() {
        for (var direction : Direction.values())
            if (worldPosition.equals(KeyboardBlock.screen(level, worldPosition.relative(direction)))) return true;
        return false;
    }

    Keyboard keyboard() {
        if (session == null || computer() != session.owner || !session.owner.powered()) return null;
        for (var entry : keyboards.entrySet())
            if (worldPosition.equals(KeyboardBlock.screen(level, entry.getKey()))) return entry.getValue();
        return null;
    }

    void wake() { session.machine.wake(); }

    void sync() {
        long current = display == null ? 0 : display.revision();
        if (isRemoved() || current == revision) return;
        revision = current;
        var next = CaseFrame.encode(display);
        if (Arrays.equals(frame, next)) return;
        frame = next;
        level.blockEntityChanged(worldPosition);
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putByteArray("display", frame);
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        // Reloading block data must not replace the buffer or address attached to a live GPU.
        if (session != null) return;
        address = input.read("address", UUIDUtil.CODEC).orElse(address);
        input.read("display", Codec.BYTE_BUFFER).ifPresent(this::receive);
    }

    private void receive(ByteBuffer buffer) {
        var bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        display = CaseFrame.decode(bytes, ((ScreenBlock) getBlockState().getBlock()).tier);
        frame = display != null && display.isOn() ? bytes : new byte[0];
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("address", UUIDUtil.CODEC, address);
        // The panel can unload independently of its case, even with the switch off.
        if (session != null) session.machine.awaitExecution();
        if (display != null && !display.showingError())
            output.store("display", Codec.BYTE_BUFFER, ByteBuffer.wrap(CaseFrame.snapshot(display)));
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public TerminalMenu createMenu(int id, Inventory inventory, Player player) {
        return new TerminalMenu(id, this);
    }
    @Override public BlockPos getExtraData(ServerPlayer player) { return worldPosition; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, BlockPos> getExtraDataCodec() {
        return BlockPos.STREAM_CODEC;
    }
}
