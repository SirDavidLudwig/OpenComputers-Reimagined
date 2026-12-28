package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.ScreenLayout.Point;
import li.cil.oc.core.device.ScreenLayout;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.world.inventory.TerminalMenu;
import li.cil.oc.world.level.block.CableBlock;
import li.cil.oc.world.level.block.KeyboardBlock;
import li.cil.oc.world.level.block.ScreenBlock;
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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.nio.ByteBuffer;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static li.cil.oc.core.network.Visibility.NONE;

public class ScreenEntity extends WiredEntity implements ExtendedMenuDataProvider<Optional<BlockPos>> {
    UUID address = UUID.randomUUID();
    private long revision;
    private byte[] frame = new byte[0];
    TextScreen display;
    private TextScreen buffer;
    ScreenLayout tile = ScreenLayout.SINGLE;
    private ScreenLayout assembly;
    private long placement;
    DyeColor color;
    private boolean redstone;
    private boolean pendingRedstone;
    private boolean keyboard;
    private List<ScreenEntity> relays = List.of();
    private final Map<Entity, BlockPos> steps = new WeakHashMap<>();

    public ScreenEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.SCREEN.get(), pos, state);
        color = ((ScreenBlock) state.getBlock()).color;
    }

    ScreenEntity(BlockEntity chassis) {
        super(chassis.getType(), chassis.getBlockPos(), chassis.getBlockState());
        color = DyeColor.WHITE;
    }

    public byte[] frame() { return frame; }

    public DisplayTier tier() { return ((ScreenBlock) getBlockState().getBlock()).tier; }

    public ScreenLayout tile() { return tile; }
    public DyeColor color() { return color; }
    public TextScreen display() { return display; }

    UUID address() { return address; }

    @Override Node createPort() {
        if (grid.network.contains(address)) {
            address = UUID.randomUUID();
            display = null;
            setChanged();
        }
        if (assembly == null) placement = ++grid.nextPlacement;
        grid.screens.put(address, this);
        var node = grid.network.addNode(address, NETWORK);
        buffer = display == null || display.showingError()
                ? new TextScreen(tier()) : display;
        buffer.layout(tile);
        var methods = new HashMap<>(TextScreen.TYPE.methods());
        methods.put("getKeyboards", new Callback<>("Attached keyboard addresses",
                (device, caller, args) -> new Object[]{keyboards().stream()
                        .map(key -> key.node().address().toString()).toList()}));
        node.attach(new Component<>(new ComponentType<>(TextScreen.TYPE.name(), methods), buffer), NONE);
        revision = -1;
        return node;
    }

    public Direction right() {
        return getBlockState().getValue(ScreenBlock.FACING).getCounterClockWise();
    }

    public Direction up() {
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
        var entity = grid != null ? grid.blocks.get(pos) : level.isLoaded(pos) ? level.getBlockEntity(pos) : null;
        if (!(entity instanceof ScreenEntity panel) || !panel.active || (grid != null && panel.port == null)
                || panel.getBlockState() != getBlockState() || panel.color != color) return null;
        return panel.tile.x() == x && panel.tile.y() == y
                && panel.tile.width() == tile.width() && panel.tile.height() == tile.height() ? panel : null;
    }

    public BlockPos originPos() {
        return worldPosition.relative(right(), -tile.x()).relative(up(), -tile.y());
    }

    // One frame per intersecting chunk, including walls crossing a corner on the floor.
    private boolean relay() {
        long chunk = ChunkPos.pack(worldPosition);
        return (tile.x() == 0 || ChunkPos.pack(worldPosition.relative(right(), -1)) != chunk)
                && (tile.y() == 0 || ChunkPos.pack(worldPosition.relative(up(), -1)) != chunk);
    }

    private ScreenEntity source() {
        if (tile.origin()) return this;
        for (int y = 0; y < tile.height(); y++) {
            for (int x = 0; x < tile.width(); x++) {
                var other = panel(x, y);
                if (other != null && other.relay()) return other;
            }
        }
        return null;
    }

    public boolean rendersDisplay() {
        return display != null && relay() && source() == this;
    }

    public TextScreen currentDisplay() {
        var panel = level.isClientSide() ? source() : panel(0, 0);
        return panel == null ? null : panel.display;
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

    public void dye(DyeColor dye) {
        if (color == dye) return;
        color = dye;
        changedWiring();
        publish();
    }

    void rebuild(Set<ScreenEntity> affected) {
        var right = right();
        var up = up();
        var sides = List.of(right, right.getOpposite(), up, up.getOpposite());
        var plane = new TreeSet<ScreenEntity>(Comparator.comparingLong((ScreenEntity s) -> s.placement)
                .thenComparingInt(s -> s.worldPosition.getX())
                .thenComparingInt(s -> s.worldPosition.getY()).thenComparingInt(s -> s.worldPosition.getZ()));
        var queue = new ArrayDeque<ScreenEntity>();
        queue.add(this);
        while (!queue.isEmpty()) {
            var current = queue.remove();
            if (!plane.add(current)) continue;
            affected.remove(current);
            for (var side : sides) {
                var neighbor = grid.blocks.get(current.worldPosition.relative(side));
                if (neighbor instanceof ScreenEntity screen && screen.active && screen.port != null
                        && screen.getBlockState() == getBlockState() && screen.color == color) queue.add(screen);
            }
        }
        var placements = new ArrayList<Point>();
        var layout = new LinkedHashMap<Point, ScreenLayout>();
        for (var screen : plane) {
            var pos = screen.worldPosition;
            var point = new Point(pos.get(right.getAxis()) * right.getAxisDirection().getStep(),
                    pos.get(up.getAxis()) * up.getAxisDirection().getStep());
            if (screen.assembly == null) placements.add(point);
            else layout.put(point, screen.assembly);
        }
        ScreenLayout.merge(layout, placements);
        var tiles = layout.values().iterator();
        for (var screen : plane) screen.apply(tiles.next());
        for (var screen : plane) if (screen.tile.origin()) screen.updateRelays();
        for (var screen : plane) if (screen.pendingRedstone) screen.redstone();
    }

    void deactivate() {
        // A late worker completion may update our frame, never a former neighbor's.
        relays = List.of();
        if (!tile.origin()) frame = new byte[0];
        port.setVisibility(NONE);
    }

    private void updateRelays() {
        var members = panels();
        relays = members.stream().filter(ScreenEntity::relay).toList();
        boolean attached = members.stream().anyMatch(ScreenEntity::localKeyboard);
        for (var relay : relays) {
            if (relay.keyboard != attached || relay.frame != frame) {
                relay.keyboard = attached;
                relay.frame = frame;
                relay.publish();
            }
        }
    }

    // An unloaded chunk can temporarily let another display borrow this panel.
    private boolean awaitingChunk() {
        var origin = worldPosition.relative(right(), -assembly.x()).relative(up(), -assembly.y());
        for (int x = 0; x < assembly.width(); x++) {
            for (int y = 0; y < assembly.height(); y++) {
                var pos = origin.relative(right(), x).relative(up(), y);
                var member = grid.blocks.get(pos);
                if (member == null) {
                    if (!level.isLoaded(pos) || level.getBlockState(pos) == getBlockState()) return true;
                } else if (!member.active) return true;
            }
        }
        return false;
    }

    private void apply(ScreenLayout next) {
        placement = 0;
        if (assembly == null || (!assembly.equals(next) && !awaitingChunk())) assembly = next;
        if (!tile.equals(next)) {
            relays = List.of();
            if (!tile.origin() || !next.origin()) frame = new byte[0];
            if (!next.origin() || next.width() < tile.width() || next.height() < tile.height())
                buffer.setTouchModeInverted(false);
            tile = next;
            buffer.layout(tile);
            if (!tile.origin()) display = null;
            publish();
        } else if (tile.origin() && relays.isEmpty()) publish();
        port.setVisibility(tile.origin() ? NETWORK : NONE);
    }

    void shutdown() {
        if (isRemoved() || port == null || !port.observers().isEmpty()) return;
        if (!display.showingError()) display = null;
        sync();
        // The last case released its device. Start the next session with a fresh buffer.
        grid.network.batch(() -> {
            removePort();
            port = createPort();
            link();
            port.setVisibility(active && tile.origin() ? NETWORK : NONE);
        });
    }

    private boolean keyboardAt(BlockPos pos, Direction side) {
        if (!level.isLoaded(pos)) return false;
        var neighbor = grid.blocks.get(pos);
        if (neighbor != null && !neighbor.active) return false;
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof KeyboardBlock && CableBlock.connects(getBlockState(), side, state);
    }

    private Set<Keyboard> keyboards() {
        var keys = new LinkedHashSet<Keyboard>();
        for (var panel : panels()) keys.addAll(panel.localKeyboards());
        return keys;
    }

    List<Keyboard> localKeyboards() {
        // Older saves have keyboard blocks without block entities. Minecraft creates them on lookup.
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (!grid.blocks.containsKey(pos) && keyboardAt(pos, side)) level.getBlockEntity(pos);
        }
        return port.neighbors(Keyboard.class);
    }

    public boolean hasKeyboard() {
        if (level.isClientSide()) {
            var panel = source();
            return panel != null && panel.keyboard;
        }
        for (var panel : panels()) if (panel.localKeyboard()) return true;
        return false;
    }

    private boolean localKeyboard() {
        for (var side : Direction.values())
            if (keyboardAt(worldPosition.relative(side), side)) return true;
        return false;
    }

    public boolean touch(Player player, Vec3 location, boolean arrow) {
        if (!active || port == null || isRemoved()) return false;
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

    public void walk(Entity entity) {
        if (!active || port == null || isRemoved()) return;
        var origin = panel(0, 0);
        if (origin == null || worldPosition.equals(origin.steps.put(entity, worldPosition))) return;
        int x = tile.x() + 1, y = tile.height() - tile.y();
        if (entity instanceof Player player) origin.port.emit("walk", x, y, player.getName().getString());
        else origin.port.emit("walk", x, y);
    }

    public void redstone() {
        if (isRemoved()) return;
        var origin = panel(0, 0);
        pendingRedstone = !active || port == null || origin == null;
        if (pendingRedstone) return;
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
        var listeners = origin.port.observers();
        origin.buffer.togglePower(listeners.isEmpty() ? (event, args) -> false : listeners.getFirst());
        origin.sync();
    }

    public boolean key(int character, int code, boolean control) {
        if (!active || port == null || isRemoved()) return false;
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
        if (isRemoved() || !tile.origin() || current == revision) return;
        revision = current;
        var next = CaseFrame.encode(display);
        if (Arrays.equals(frame, next)) return;
        frame = next;
        for (var relay : relays) {
            relay.frame = next;
            relay.publish();
        }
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
        tag.putByteArray("display", grid == null || (active && port != null && relay()) ? frame : new byte[0]);
        tag.putBoolean("keyboard", keyboard);
        tag.putString("color", color.getName());
        tag.putIntArray("layout", new int[]{tile.x(), tile.y(), tile.width(), tile.height()});
        return tag;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        // Reloading block data must not replace the buffer or address attached to a live GPU.
        if (port != null) return;
        assembly = input.getIntArray("layout").filter(v -> v.length == 4).map(v -> {
            try {
                return new ScreenLayout(v[0], v[1], v[2], v[3]);
            } catch (IllegalArgumentException ignored) {
                return ScreenLayout.SINGLE;
            }
        }).orElse(ScreenLayout.SINGLE);
        if (level != null && level.isClientSide()) {
            keyboard = input.getBooleanOr("keyboard", false);
            tile = assembly;
        }
        redstone = input.getBooleanOr("redstone", false);
        color = input.read("color", DyeColor.CODEC).orElse(color);
        address = input.read("address", UUIDUtil.CODEC).orElse(address);
        input.read("display", Codec.BYTE_BUFFER).ifPresent(this::receive);
    }

    private void receive(ByteBuffer buffer) {
        var bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        display = CaseFrame.decode(bytes, tier());
        frame = display != null && display.isOn() ? bytes : new byte[0];
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("address", UUIDUtil.CODEC, address);
        output.store("color", DyeColor.CODEC, color);
        output.putBoolean("redstone", redstone);
        if (assembly != null && !assembly.equals(ScreenLayout.SINGLE))
            output.putIntArray("layout", new int[]{assembly.x(), assembly.y(), assembly.width(), assembly.height()});
        // The panel can unload independently of its case, even with the switch off.
        if (tile.origin() && display != null && !display.showingError())
            output.store("display", Codec.BYTE_BUFFER, ByteBuffer.wrap(CaseFrame.snapshot(display)));
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public TerminalMenu createMenu(int id, Inventory inventory, Player player) {
        return new TerminalMenu(id, this);
    }
    @Override public Optional<BlockPos> getExtraData(ServerPlayer player) { return Optional.of(worldPosition); }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, Optional<BlockPos>> getExtraDataCodec() {
        return net.minecraft.network.codec.ByteBufCodecs.optional(BlockPos.STREAM_CODEC);
    }
}
