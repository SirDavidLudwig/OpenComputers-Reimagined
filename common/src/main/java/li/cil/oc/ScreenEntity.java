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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.ByteBuffer;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NETWORK;

final class ScreenEntity extends WiredEntity implements ExtendedMenuDataProvider<BlockPos> {
    private UUID address = UUID.randomUUID();
    private long revision;
    private byte[] frame = new byte[0];
    TextScreen display;

    ScreenEntity(BlockPos pos, BlockState state) {
        super(OpenComputers.SCREEN_ENTITY.get(), pos, state);
    }

    UUID address() { return address; }

    @Override Node createPort() {
        if (grid.network.contains(address)) {
            address = UUID.randomUUID();
            display = null;
            setChanged();
        }
        grid.screens.put(address, this);
        var node = grid.network.addNode(address, NETWORK);
        var buffer = display == null || display.showingError()
                ? new TextScreen(((ScreenBlock) getBlockState().getBlock()).tier) : display;
        var methods = new HashMap<>(TextScreen.TYPE.methods());
        methods.put("getKeyboards", new Callback<>("Attached keyboard addresses",
                (device, caller, args) -> new Object[]{keyboards().stream()
                        .map(key -> key.node().address().toString()).toList()}));
        node.attach(new Component<>(new ComponentType<>(TextScreen.TYPE.name(), methods), buffer), NETWORK);
        revision = -1;
        return node;
    }

    void shutdown() {
        if (isRemoved() || port == null || !port.observers().isEmpty()) return;
        if (!display.showingError()) display = null;
        sync();
        // The last case released its device. Start the next session with a fresh buffer.
        leave();
        clearRemoved();
    }

    private boolean keyboardAt(BlockPos pos, Direction side) {
        if (!level.isLoaded(pos)) return false;
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof KeyboardBlock && CableBlock.connects(getBlockState(), side, state);
    }

    private List<Keyboard> keyboards() {
        // Older saves have keyboard blocks without block entities. Minecraft creates them on lookup.
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (!grid.blocks.containsKey(pos) && keyboardAt(pos, side)) level.getBlockEntity(pos);
        }
        return port.neighbors(Keyboard.class);
    }

    boolean hasKeyboard() {
        for (var side : Direction.values())
            if (keyboardAt(worldPosition.relative(side), side)) return true;
        return false;
    }

    boolean key(int character, int code, boolean control) {
        if (port == null) return false;
        var keys = keyboards();
        var listeners = port.observers();
        if (keys.isEmpty() || listeners.isEmpty()) return false;
        if (control) keys.forEach(key -> key.keyDown(0, 29));
        keys.forEach(key -> key.keyDown(character, code));
        keys.forEach(key -> key.keyUp(character, code));
        if (control) keys.forEach(key -> key.keyUp(0, 29));
        for (var listener : listeners) if (listener instanceof Machine machine) machine.wake();
        return true;
    }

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
        if (port != null) return;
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
