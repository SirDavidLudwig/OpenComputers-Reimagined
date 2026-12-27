package li.cil.oc;

import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import li.cil.oc.core.network.ComponentNetwork.Node;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static li.cil.oc.core.network.Visibility.NONE;

/** Server-only index. Each connected cable group within a chunk shares one hidden port. */
public final class CableNetwork {
    private static final class Wires {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();
        final Map<BlockPos, Node> ports = new HashMap<>();
        boolean active;
    }

    private final Map<ChunkPos, Wires> chunks = new HashMap<>();
    private final Set<ChunkPos> dirty = new LinkedHashSet<>();

    public static CableNetwork get(Level level) {
        return OpenComputers.WIRING.getOrCreate((InjectedAttachmentHolderExtension) level).cables;
    }

    void load(LevelChunk chunk) {
        unload(chunk.getPos());
        chunk.findBlocks(state -> state.getBlock() instanceof CableBlock, (pos, state) -> changed(chunk, pos, state));
    }

    void unload(ChunkPos pos) {
        var wires = chunks.get(pos);
        if (wires == null) return;
        wires.blocks.clear();
        dirty.add(pos);
    }

    public void changed(LevelChunk chunk, BlockPos pos, BlockState state) {
        var key = chunk.getPos();
        if (state.getBlock() instanceof CableBlock) {
            var wires = chunks.computeIfAbsent(key, ignored -> new Wires());
            wires.active = chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL);
            wires.blocks.put(pos.immutable(), state);
        } else {
            var wires = chunks.get(key);
            if (wires == null || wires.blocks.remove(pos) == null) return;
        }
        dirty.add(key);
    }

    public void available(ChunkPos key, boolean active) {
        var wires = chunks.get(key);
        if (wires != null && wires.active != active) {
            wires.active = active;
            dirty.add(key);
        }
    }

    boolean pending() { return !dirty.isEmpty(); }

    Node port(BlockPos pos) {
        var key = ChunkPos.containing(pos);
        // A new device must wait for the batch instead of joining a route being removed.
        if (dirty.contains(key)) return null;
        var wires = chunks.get(key);
        return wires == null ? null : wires.ports.get(pos);
    }

    void rebuild(WiredEntity.Grid grid) {
        // All edits share the grid's batch. An alternate route never generates a transient disconnect.
        for (var key : dirty) {
            var wires = chunks.get(key);
            new LinkedHashSet<>(wires.ports.values()).forEach(Node::remove);
            wires.ports.clear();
            if (wires.blocks.isEmpty()) chunks.remove(key);
        }
        for (var key : dirty) {
            var wires = chunks.get(key);
            if (wires == null || !wires.active) continue;
            for (var pos : wires.blocks.keySet()) {
                if (!wires.ports.containsKey(pos)) flood(grid, key, wires, pos);
            }
        }
        dirty.clear();
    }

    private void flood(WiredEntity.Grid grid, ChunkPos key, Wires wires, BlockPos start) {
        var port = grid.network.addNode(NONE);
        var queue = new ArrayDeque<BlockPos>();
        wires.ports.put(start, port);
        queue.add(start);
        while (!queue.isEmpty()) {
            var pos = queue.remove();
            var state = wires.blocks.get(pos);
            for (var side : Direction.values()) {
                var next = pos.relative(side);
                var other = key.contains(next) ? wires : chunks.get(ChunkPos.containing(next));
                var cable = other == null ? null : other.blocks.get(next);
                if (cable == null) {
                    var device = grid.blocks.get(next);
                    if (device != null && device.active && device.port != null &&
                            CableBlock.connects(state, side, device.getBlockState())) port.connect(device.port);
                } else if (CableBlock.connects(state, side, cable)) {
                    if (other == wires) {
                        if (wires.ports.putIfAbsent(next, port) == null) queue.add(next);
                    } else {
                        // Whichever chunk builds last connects the two ports.
                        var neighbor = other.ports.get(next);
                        if (neighbor != null) port.connect(neighbor);
                    }
                }
            }
        }
    }
}
