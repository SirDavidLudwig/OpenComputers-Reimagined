package li.cil.oc;

import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.*;

/** Translates loaded block faces to core links. Never load a chunk to find a neighbor. */
class WiredEntity extends BlockEntity {
    static final class Grid {
        final ComponentNetwork network = new ComponentNetwork();
        final Map<BlockPos, WiredEntity> blocks = new HashMap<>();
        final Map<UUID, ScreenEntity> screens = new HashMap<>();
    }

    Grid grid;
    Node port;
    Keyboard keyboard;
    private UUID keyboardId;

    WiredEntity(BlockPos pos, BlockState state) {
        this(OpenComputers.WIRE_ENTITY.get(), pos, state);
    }

    WiredEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override public void clearRemoved() {
        super.clearRemoved();
        if (level == null || level.isClientSide() || port != null) return;
        grid = OpenComputers.WIRING.getOrCreate((InjectedAttachmentHolderExtension) level);
        var previous = grid.blocks.put(worldPosition, this);
        if (previous != null && previous != this) previous.leave();
        port = createPort();
        link();
    }

    Node createPort() {
        if (!(getBlockState().getBlock() instanceof KeyboardBlock)) return grid.network.addNode(NONE);
        if (keyboardId == null) {
            // Suspended OpenOS sessions cache the old screen-relative keyboard address.
            for (var side : Direction.values()) {
                if (grid.blocks.get(worldPosition.relative(side)) instanceof ScreenEntity screen) {
                    var name = screen.address() + "/" + side.getOpposite().getName();
                    keyboardId = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
                    break;
                }
            }
        }
        if (keyboardId == null || grid.network.contains(keyboardId)) keyboardId = UUID.randomUUID();
        var node = grid.network.addNode(keyboardId, NETWORK);
        keyboard = new Keyboard(node);
        node.attach(new Component<>(Keyboard.TYPE, keyboard), NETWORK);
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

    private void link() {
        for (var side : Direction.values()) {
            var other = grid.blocks.get(worldPosition.relative(side));
            if (other == null) continue;
            if (CableBlock.connects(getBlockState(), side, other.getBlockState())) port.connect(other.port);
            else port.disconnect(other.port);
        }
    }

    @Override public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (port != null && !(state.getBlock() instanceof CableBlock)) link();
    }

    void leave() {
        if (port == null) return;
        grid.blocks.remove(worldPosition, this);
        grid.screens.remove(port.address());
        port.remove();
        port = null;
        keyboard = null;
    }

    @Override public void setRemoved() {
        leave();
        super.setRemoved();
    }
}
