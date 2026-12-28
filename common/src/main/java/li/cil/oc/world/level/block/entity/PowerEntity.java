package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;

public class PowerEntity extends WiredEntity {
    private final List<Node> ports = new ArrayList<>();
    private final List<EnergyBuffer> cells = new ArrayList<>();
    private final double[] saved = new double[6];

    public PowerEntity(BlockPos pos, BlockState state) {
        this(OCBlockEntityTypes.POWER.get(), pos, state);
    }

    PowerEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override Node createPort() {
        boolean distributor = this instanceof RackEntity || getBlockState().is(OCBlocks.DISTRIBUTOR.get());
        int size = distributor ? 500 : getBlockState().is(OCBlocks.CONVERTER.get()) ? 1000 : 8800;
        for (int i = 0; i < (distributor ? 6 : 1); i++) {
            var node = grid.network.addNode(Visibility.NONE);
            ports.add(node);
            var cell = node.addBuffer();
            cell.configure(size, Math.min(size, saved[i]), false);
            cells.add(cell);
        }
        return ports.getFirst();
    }

    @Override Node port(Direction side) { return ports.size() == 1 ? port : ports.get(side.ordinal()); }

    void updateCapacity() {
        if (!getBlockState().is(OCBlocks.CAPACITOR.get())) return;
        int size = 1600;
        for (var side : Direction.values()) {
            for (int distance = 1; distance <= 2; distance++) {
                var neighbor = grid.blocks.get(worldPosition.relative(side, distance));
                if (neighbor != null && neighbor.active && neighbor.getBlockState() == getBlockState())
                    size += 800 / distance;
            }
        }
        cells.getFirst().resize(size);
    }

    void balance(List<EnergyBuffer> cells) { EnergyBuffer.balance(cells); }

    void tickPower() {
        if (cells.size() > 1) balance(cells);
        for (int i = 0; i < cells.size(); i++) {
            double current = cells.get(i).stored();
            if (current != saved[i]) {
                saved[i] = current;
                level.getChunkAt(worldPosition).markUnsaved();
            }
        }
    }

    @Override void removePort() {
        for (int i = 0; i < cells.size(); i++) {
            saved[i] = cells.get(i).stored();
            ports.get(i).remove();
        }
        ports.clear();
        cells.clear();
        port = null;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (port != null) return;
        for (int i = 0; i < saved.length; i++) {
            double value = input.getDoubleOr("energy" + i, 0);
            saved[i] = Double.isFinite(value) && value >= 0 ? value : 0;
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        for (int i = 0; i < saved.length; i++)
            output.putDouble("energy" + i, i < cells.size() ? cells.get(i).stored() : saved[i]);
    }
}
