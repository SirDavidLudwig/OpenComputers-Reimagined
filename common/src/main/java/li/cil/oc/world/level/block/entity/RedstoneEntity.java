package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.level.redstone.Redstone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

public class RedstoneEntity extends WiredEntity implements Redstone.Host {
    final Redstone redstone = new Redstone(this);
    private UUID id = UUID.randomUUID();

    public RedstoneEntity(BlockPos pos, BlockState state) {
        this(OCBlockEntityTypes.REDSTONE_IO.get(),pos,state);
    }

    RedstoneEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) { super(type,pos,state); }

    @Override Node createPort() {
        if (grid.network.contains(id)) id = UUID.randomUUID();
        var node = grid.network.addNode(id, NETWORK);
        node.attach(new Component<>(Redstone.TYPE,redstone),NETWORK);
        return node;
    }

    @Override public void clearRemoved() {
        super.clearRemoved();
        sample();
    }

    boolean enabled() { return true; }
    Direction direction(int side) { return Direction.values()[side]; }

    public void sample() {
        if (active && port != null && !isRemoved() && enabled()) redstone.sample();
    }

    public int signal(Direction side) {
        if (enabled()) for (int i=0;i<6;i++) if (direction(i) == side) return redstone.output(i);
        return 0;
    }

    @Override public int input(int side) {
        var dir = direction(side);
        var pos = getBlockPos().relative(dir);
        return level.isLoaded(pos) ? level.getSignal(pos,dir) : 0;
    }

    @Override public int comparator(int side) {
        var dir = direction(side);
        var pos = getBlockPos().relative(dir);
        if (!level.isLoaded(pos)) return 0;
        var state = level.getBlockState(pos);
        return state.hasAnalogOutputSignal() ? state.getAnalogOutputSignal(level,pos,dir.getOpposite()) : 0;
    }

    @Override public void changed() {
        setChanged();
        if (port != null && !isRemoved()) level.updateNeighborsAt(getBlockPos(),getBlockState().getBlock(),null);
    }

    @Override public void event(int side, int old, int value) {
        port.emit("redstone_changed",side,old,value);
    }

    @Override public void wake() {
        var network = port.connected();
        for (var entity : grid.blocks.values()) {
            if (!entity.active) continue;
            if (entity instanceof ComputerCaseEntity pc && pc.port != null && network.contains(pc.port)) pc.wake();
            if (entity instanceof RackEntity rack) {
                for (int i = 0; i < RackEntity.BAYS; i++) {
                    var blade = rack.blade(i);
                    if (blade != null && blade.port != null && network.contains(blade.port)) blade.wake();
                }
            }
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        id = input.read("io",UUIDUtil.CODEC).orElse(id);
        redstone.restore(input.getIntOr("outputs",0),input.getIntOr("wakeThreshold",0));
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("io",UUIDUtil.CODEC,id);
        output.putInt("outputs",redstone.outputs());
        output.putInt("wakeThreshold",redstone.threshold());
    }
}
