package li.cil.oc;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.ScreenLayout.Point;
import li.cil.oc.core.device.ScreenLayout;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static li.cil.oc.core.network.Visibility.NONE;

final class ScreenEntity extends WiredEntity implements ExtendedMenuDataProvider<BlockPos> {
    private UUID address = UUID.randomUUID();
    private long revision;
    private byte[] frame = new byte[0];
    TextScreen display;
    private TextScreen buffer;
    ScreenLayout tile = ScreenLayout.SINGLE;
    DyeColor color;
    private boolean redstone;
    private long joinedAt;
    private final Map<Entity, BlockPos> steps = new WeakHashMap<>();

    ScreenEntity(BlockPos pos, BlockState state) {
        super(OpenComputers.SCREEN_ENTITY.get(), pos, state);
        color = ((ScreenBlock) state.getBlock()).color;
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
        buffer = display == null || display.showingError()
                ? new TextScreen(((ScreenBlock) getBlockState().getBlock()).tier) : display;
        buffer.layout(tile);
        var methods = new HashMap<>(TextScreen.TYPE.methods());
        methods.put("getKeyboards", new Callback<>("Attached keyboard addresses",
                (device, caller, args) -> new Object[]{keyboards().stream()
                        .map(key -> key.node().address().toString()).toList()}));
        node.attach(new Component<>(new ComponentType<>(TextScreen.TYPE.name(), methods), buffer), NONE);
        revision = -1;
        return node;
    }

    Direction right() {
        return getBlockState().getValue(ScreenBlock.FACING).getCounterClockWise();
    }

    Direction up() {
        var state = getBlockState();
        return switch (state.getValue(ScreenBlock.PITCH)) {
            case UP -> state.getValue(ScreenBlock.FACING).getOpposite();
            case DOWN -> state.getValue(ScreenBlock.FACING);
            default -> Direction.UP;
        };
    }

    private ScreenEntity panel(int x, int y) {
        if (tile.x() == x && tile.y() == y) return this;
        var pos = worldPosition.relative(right(), x - tile.x()).relative(up(), y - tile.y());
        var entity = port != null ? grid.blocks.get(pos) : level.isLoaded(pos) ? level.getBlockEntity(pos) : null;
        return entity instanceof ScreenEntity panel && panel.getBlockState() == getBlockState() && panel.color == color ? panel : null;
    }

    TextScreen currentDisplay() {
        var origin = panel(0, 0);
        return origin == null ? null : origin.display;
    }

    private List<ScreenEntity> panels() {
        if (tile.equals(ScreenLayout.SINGLE)) return List.of(this);
        var members = new ArrayList<ScreenEntity>();
        for (int y = 0; y < tile.height(); y++) {
            for (int x = 0; x < tile.width(); x++) {
                var panel = panel(x, y);
                if (panel != null) members.add(panel);
            }
        }
        return members;
    }

    @Override public void clearRemoved() {
        boolean joining = port == null;
        super.clearRemoved();
        if (joining && port != null) {
            joinedAt = level.getGameTime();
            rebuild(List.of(this));
        }
    }

    @Override void leave() {
        if (port == null) return;
        var old = panels();
        super.leave();
        tile = ScreenLayout.SINGLE;
        rebuildOthers(old);
    }

    private void rebuildOthers(List<ScreenEntity> old) {
        for (var screen : old) screen.buffer.setTouchModeInverted(false);
        if (old.size() <= 1) return;
        old.remove(this);
        rebuild(old);
    }

    void dye(DyeColor dye) {
        if (color == dye) return;
        var old = panels();
        color = dye;
        rebuildOthers(old);
        rebuild(List.of(this));
        publish();
    }

    @Override public void setBlockState(BlockState state) {
        var old = port != null && state != getBlockState() ? panels() : null;
        super.setBlockState(state);
        if (old != null) {
            rebuildOthers(old);
            rebuild(List.of(this));
        }
    }

    private void rebuild(List<ScreenEntity> broken) {
        var first = broken.getFirst();
        var right = first.right();
        var up = first.up();
        var sides = List.of(right, right.getOpposite(), up, up.getOpposite());
        var plane = new TreeSet<ScreenEntity>(Comparator.comparingInt((ScreenEntity s) -> s.worldPosition.getX())
                .thenComparingInt(s -> s.worldPosition.getY()).thenComparingInt(s -> s.worldPosition.getZ()));
        var queue = new ArrayDeque<>(broken);
        while (!queue.isEmpty()) {
            var current = queue.remove();
            if (!plane.add(current)) continue;
            for (var side : sides) {
                var neighbor = grid.blocks.get(current.worldPosition.relative(side));
                if (neighbor instanceof ScreenEntity screen && screen.port != null
                        && screen.getBlockState() == first.getBlockState() && screen.color == first.color) queue.add(screen);
            }
        }
        // A chunk's block entities arrive one at a time. Match the original end-of-tick merge order.
        boolean fresh = plane.stream().allMatch(screen -> screen.joinedAt == level.getGameTime());
        var layout = new LinkedHashMap<Point, ScreenLayout>();
        for (var screen : plane) {
            var pos = screen.worldPosition;
            var point = new Point(pos.get(right.getAxis()) * right.getAxisDirection().getStep(),
                    pos.get(up.getAxis()) * up.getAxisDirection().getStep());
            layout.put(point, fresh || broken.contains(screen) ? ScreenLayout.SINGLE : screen.tile);
        }
        ScreenLayout.merge(layout);
        var tiles = layout.values().iterator();
        for (var screen : plane) screen.apply(tiles.next());
    }

    private void apply(ScreenLayout next) {
        if (!tile.equals(next)) {
            tile = next;
            // During chunk load an apparent secondary can still become the final origin.
            if (tile.origin()) buffer.layout(tile);
            else if (display != null && joinedAt == level.getGameTime())
                level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
            else clearSecondary();
            publish();
        }
        port.setVisibility(tile.origin() ? NETWORK : NONE);
    }

    void clearSecondary() {
        if (port == null || tile.origin()) return;
        buffer.layout(tile);
        display = null;
        frame = new byte[0];
    }

    void shutdown() {
        if (isRemoved() || port == null || !port.observers().isEmpty()) return;
        if (!display.showingError()) display = null;
        sync();
        // The last case released its device. Start the next session with a fresh buffer.
        super.leave();
        super.clearRemoved();
        port.setVisibility(NETWORK);
    }

    private boolean keyboardAt(BlockPos pos, Direction side) {
        if (!level.isLoaded(pos)) return false;
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof KeyboardBlock && CableBlock.connects(getBlockState(), side, state);
    }

    private Set<Keyboard> keyboards() {
        var keys = new LinkedHashSet<Keyboard>();
        for (var panel : panels()) keys.addAll(panel.localKeyboards());
        return keys;
    }

    private List<Keyboard> localKeyboards() {
        // Older saves have keyboard blocks without block entities. Minecraft creates them on lookup.
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (!grid.blocks.containsKey(pos) && keyboardAt(pos, side)) level.getBlockEntity(pos);
        }
        return port.neighbors(Keyboard.class);
    }

    boolean hasKeyboard() {
        for (var panel : panels()) if (panel.localKeyboard()) return true;
        return false;
    }

    private boolean localKeyboard() {
        for (var side : Direction.values())
            if (keyboardAt(worldPosition.relative(side), side)) return true;
        return false;
    }

    boolean touch(Player player, Vec3 location, boolean arrow) {
        if (port == null) return false;
        var origin = panel(0, 0);
        if (origin == null) return false;
        if (!arrow && (hasKeyboard() ? player.isCrouching() == origin.buffer.inverted() : player.isCrouching()))
            return false;
        var offset = location.subtract(Vec3.atCenterOf(worldPosition));
        var point = origin.buffer.touch(tile.x() + 0.5 + offset.dot(right().getUnitVec3()),
                tile.height() - tile.y() - 0.5 - offset.dot(up().getUnitVec3()));
        if (point == null) return false;
        origin.port.emit("touch", point[0], point[1], 0, player.getName().getString());
        return true;
    }

    void walk(Entity entity) {
        if (port == null) return;
        var origin = panel(0, 0);
        if (origin == null || worldPosition.equals(origin.steps.put(entity, worldPosition))) return;
        int x = tile.x() + 1, y = tile.height() - tile.y();
        if (entity instanceof Player player) origin.port.emit("walk", x, y, player.getName().getString());
        else origin.port.emit("walk", x, y);
    }

    void redstone() {
        if (port == null) return;
        boolean powered = false;
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (level.isLoaded(pos) && level.hasSignal(pos, side)) {
                powered = true;
                break;
            }
        }
        if (redstone == powered) return;
        redstone = powered;
        setChanged();
        if (!powered) return;
        for (var member : panels()) if (member != this && member.redstone) return;
        var origin = panel(0, 0);
        if (origin == null) return;
        var listeners = origin.port.observers();
        origin.buffer.togglePower(listeners.isEmpty() ? (event, args) -> false : listeners.getFirst());
        origin.sync();
    }

    boolean key(int character, int code, boolean control) {
        if (port == null) return false;
        if (!tile.origin()) {
            var origin = panel(0, 0);
            return origin != null && origin.tile.origin() && origin.key(character, code, control);
        }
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
        publish();
    }

    private void publish() {
        level.blockEntityChanged(worldPosition);
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putByteArray("display", tile.origin() ? frame : new byte[0]);
        tag.putString("color", color.getName());
        tag.putIntArray("layout", new int[]{tile.x(), tile.y(), tile.width(), tile.height()});
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        // Reloading block data must not replace the buffer or address attached to a live GPU.
        if (port != null) return;
        // Geometry comes from the server's loaded network, never from saved block data.
        if (level != null && level.isClientSide()) {
            input.getIntArray("layout").ifPresent(v -> tile = new ScreenLayout(v[0], v[1], v[2], v[3]));
        }
        redstone = input.getBooleanOr("redstone", false);
        color = input.read("color", DyeColor.CODEC).orElse(color);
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
        output.store("color", DyeColor.CODEC, color);
        output.putBoolean("redstone", redstone);
        // The panel can unload independently of its case, even with the switch off.
        if (tile.origin() && display != null && !display.showingError())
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
