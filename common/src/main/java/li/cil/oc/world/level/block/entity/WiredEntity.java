package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.TunnelNetwork;
import li.cil.oc.core.device.WirelessNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.world.level.block.CableBlock;
import li.cil.oc.world.level.block.KeyboardBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static li.cil.oc.core.network.Visibility.*;

/** Translates loaded block faces to core links. Never load a chunk to find a neighbor. */
public class WiredEntity extends BlockEntity {
    TunnelNetwork tunnels() {
        return LevelComputers.grid(level.getServer().overworld()).tunnels;
    }

    static final class Grid {
        final Map<net.minecraft.server.level.ServerPlayer,Node> debuggers = new HashMap<>();
        final Map<net.minecraft.server.level.ServerPlayer,Nanomachines> nanos = new HashMap<>();
        final Map<net.minecraft.world.level.ChunkPos,Integer> loaders = new HashMap<>();
        final Map<net.minecraft.world.item.ItemStack,TabletComputer> tablets = new java.util.IdentityHashMap<>();
        final Set<AdvancedRedstone> radios = new LinkedHashSet<>();
        final TunnelNetwork tunnels = new TunnelNetwork();
        final Set<PowerEntity> powerBlocks = new LinkedHashSet<>();
        boolean capacityChanged;
        final Set<RelayEntity> relays = new LinkedHashSet<>();
        final CableNetwork cables = new CableNetwork();
        final ComponentNetwork network = new ComponentNetwork();
        private WirelessNetwork air;
        private InternetAccess internet;

        InternetAccess internet() {
            if (internet == null) internet = new InternetAccess(li.cil.oc.config.OCConfig.INTERNET_ORIGINS.get());
            return internet;
        }

        void closeInternet() {
            if (internet != null) internet.close();
        }

        WirelessNetwork air(net.minecraft.world.level.Level level) {
            if (air == null) air = new WirelessNetwork((x,y,z) -> {
                var pos = new BlockPos(x, y, z);
                return level.isLoaded(pos) ? level.getBlockState(pos).getDestroySpeed(level, pos) : 0;
            });
            return air;
        }
        final Map<BlockPos, WiredEntity> blocks = new HashMap<>();
        final Map<UUID, DiskDriveEntity> drives = new HashMap<>();
        final Map<UUID, ScreenEntity> screens = new HashMap<>();
        long nextPlacement;
        final Set<ComputerCaseEntity> ticking = new LinkedHashSet<>();
        private final Set<WiredEntity> pending = new LinkedHashSet<>();

        // Minecraft can drop a chunk below FULL without disposing its block entities.
        void update(Predicate<BlockPos> loaded) {
            for (var block : blocks.values()) {
                boolean available = loaded.test(block.worldPosition);
                if (available) block.checkCharge();
                if (available != block.active) {
                    block.active = available;
                    if (block instanceof PowerEntity) capacityChanged = true;
                    if (block instanceof RelayEntity relay) relay.relay.active(available);
                    pending.add(block);
                }
            }
            flush();
            for (var block : powerBlocks) if (block.active) block.tickPower();
            for (var relay : relays) if (relay.active && !relay.isRemoved()) relay.tick();
            relays.clear();
            // Only run cases Minecraft ticked, after all peripherals have joined.
            for (var pc : ticking) if (pc.active && !pc.isRemoved()) pc.tick();
            ticking.clear();
            tablets.values().removeIf(tablet -> !tablet.update());
        }

        void flush() {
            if (capacityChanged) {
                for (var block : powerBlocks) if (block.active) block.updateCapacity();
                capacityChanged = false;
            }
            if (pending.isEmpty() && !cables.pending()) return;
            var changes = new LinkedHashSet<>(pending);
            pending.clear();
            network.batch(() -> {
                // Release old addresses before registering replacements from the same save.
                for (var block : changes) {
                    if (blocks.get(block.worldPosition) != block) block.removePort();
                }
                cables.rebuild(this);
                var affected = new LinkedHashSet<ScreenEntity>();
                for (var block : changes) {
                    if (blocks.get(block.worldPosition) == block) {
                        if (block.port == null) block.port = block.createPort();
                        block.link();
                        if (block instanceof ScreenEntity screen) {
                            if (screen.active) affected.add(screen);
                            else screen.deactivate();
                        }
                    }
                    for (var side : Direction.values()) {
                        var neighbor = blocks.get(block.worldPosition.relative(side));
                        if (neighbor instanceof ScreenEntity screen && screen.active) affected.add(screen);
                    }
                }
                while (!affected.isEmpty()) affected.getFirst().rebuild(affected);
            });
        }
    }

    Grid grid;
    private long inputTick = Long.MIN_VALUE;
    private long accepted;
    private double lastCharge;

    EnergyBuffer battery() { return port == null ? null : port.buffer(); }

    long reserveInput(long offered, int limit) {
        long tick = level.getGameTime();
        if (tick != inputTick) {
            accepted = 0;
            inputTick = tick;
        }
        long received = battery().reserve(Math.min(offered, limit - accepted), PowerInput.RATIO);
        accepted += received;
        return received;
    }

    void cancelInput(long amount) { accepted -= amount; }

    private void checkCharge() {
        if (battery() == null || this instanceof PowerEntity) return;
        double current = battery().stored();
        if (lastCharge != current) {
            lastCharge = current;
            level.getChunkAt(worldPosition).markUnsaved();
        }
    }
    boolean active = true;
    Node port;
    private UUID keyboardId;

    public WiredEntity(BlockPos pos, BlockState state) {
        this(OCBlockEntityTypes.WIRE.get(), pos, state);
    }

    WiredEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    // Embedded servers share their rack's location and manage their own port lifetime.
    final void clearRemovalFlag() { super.clearRemoved(); }

    @Override public void clearRemoved() {
        clearRemovalFlag();
        if (level == null || level.isClientSide() || (grid != null && grid.blocks.get(worldPosition) == this)) return;
        grid = LevelComputers.grid(level);
        var previous = grid.blocks.put(worldPosition, this);
        if (previous != null && previous != this) previous.leave();
        if (this instanceof ScreenEntity) {
            grid.pending.add(this);
        } else {
            port = createPort();
            if (this instanceof PowerEntity block) {
                grid.powerBlocks.add(block);
                grid.capacityChanged = true;
            }
            link();
            if (getBlockState().getBlock() instanceof KeyboardBlock) grid.pending.add(this);
        }
    }

    Node createPort() {
        if (!(getBlockState().getBlock() instanceof KeyboardBlock)) return grid.network.addNode(NONE);
        if (keyboardId == null) {
            // Suspended OpenOS sessions cache the old screen-relative keyboard address.
            for (var side : KeyboardBlock.preferredScreens(getBlockState())) {
                if (grid.blocks.get(worldPosition.relative(side)) instanceof ScreenEntity screen) {
                    var name = screen.address() + "/" + side.getOpposite().getName();
                    keyboardId = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
                    break;
                }
            }
        }
        if (keyboardId == null || grid.network.contains(keyboardId)) keyboardId = UUID.randomUUID();
        var node = grid.network.addNode(keyboardId, NETWORK);
        node.attach(new Component<>(Keyboard.TYPE, new Keyboard(node)), NETWORK);
        return node;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (port == null && getBlockState().getBlock() instanceof KeyboardBlock)
            keyboardId = input.read("keyboard", UUIDUtil.CODEC).orElse(null);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (keyboardId != null) output.store("keyboard", UUIDUtil.CODEC, keyboardId);
    }

    void changedWiring() {
        if (grid != null) grid.pending.add(this);
    }

    // Repair old boolean arms when either neighboring chunk loads last.
    boolean connectCable(Direction side) {
        var pos = worldPosition.relative(side);
        if (!active || !level.isLoaded(pos)) return false;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof CableBlock)) return false;
        var face = side.getOpposite();
        var updated = CableBlock.connect(state, face, getBlockState());
        if (updated != state) level.setBlock(pos, updated, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        return updated.getValue(CableBlock.side(face)) == CableBlock.Connection.DEVICE;
    }

    Node port(Direction side) { return port; }

    void link() {
        // One cable group may touch both a permitted face and the front of this device.
        var routes = new HashMap<Node, Boolean>();
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            var other = grid.blocks.get(pos);
            if (other == null) {
                var cable = grid.cables.port(pos);
                if (cable != null) {
                    if (this instanceof RelayEntity || this instanceof PowerEntity || this instanceof MicrocontrollerEntity) {
                        if (connectCable(side)) port(side).connect(cable);
                        else port(side).disconnect(cable);
                    } else routes.merge(cable, connectCable(side), Boolean::logicalOr);
                }
                continue;
            }
            if (other.port == null) continue;
            if (active && other.active && CableBlock.connects(getBlockState(), side, other.getBlockState())) port(side).connect(other.port(side.getOpposite()));
            else port(side).disconnect(other.port(side.getOpposite()));
        }
        routes.forEach((node, connected) -> {
            if (connected) port.connect(node);
            else port.disconnect(node);
        });
    }

    @Override public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (grid == null) return;
        if (this instanceof ScreenEntity || state.getBlock() instanceof KeyboardBlock) grid.pending.add(this);
        else if (port != null) link();
    }

    void leave() {
        if (grid == null) return;
        grid.blocks.remove(worldPosition, this);
        if (grid.powerBlocks.remove(this)) grid.capacityChanged = true;
        if (this instanceof ScreenEntity || getBlockState().getBlock() instanceof KeyboardBlock) grid.pending.add(this);
        if (!(this instanceof ScreenEntity)) removePort();
    }

    void removePort() {
        if (port == null) return;
        grid.screens.remove(port.address());
        port.remove();
        port = null;
    }

    @Override public void setRemoved() {
        leave();
        super.setRemoved();
    }
}
