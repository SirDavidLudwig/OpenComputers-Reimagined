package li.cil.oc.world.level.block.entity;

import li.cil.oc.config.OCConfig;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.world.level.block.ComputerCaseBlock;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.Direction;

/** A loader transaction reserves input against the whole network and the block's shared tick limit. */
public final class PowerInput {
    static final int RATIO = 10;
    private final WiredEntity block;
    private final EnergyBuffer buffer;
    private final int limit;
    private long pending;

    private PowerInput(WiredEntity block, int rate) {
        this.block = block;
        buffer = block.battery();
        limit = rate * RATIO;
    }

    public static PowerInput find(WiredEntity block, Direction side) {
        var state = block.getBlockState();
        if (state.getBlock() instanceof ComputerCaseBlock pc) {
            if (pc.tier == 4 || state.getValue(ComputerCaseBlock.FACING) == side) return null;
            return new PowerInput(block, 5 << (pc.tier - 1));
        }
        if (block instanceof RackEntity)
            return state.getValue(ComputerCaseBlock.FACING) == side ? null : new PowerInput(block, 80);
        if (block instanceof RelayEntity) return new PowerInput(block, 10);
        return state.is(OCBlocks.CONVERTER.get()) ? new PowerInput(block, 500) : null;
    }

    private boolean live() {
        return buffer != null && block.active && !block.isRemoved() && block.port != null
                && block.battery() == buffer && !buffer.unlimited() && !OCConfig.UNLIMITED_POWER.get()
                && block.getLevel().isLoaded(block.getBlockPos());
    }

    public long amount() { return live() ? (long) (buffer.projected() * RATIO) : 0; }
    public long capacity() { return live() ? (long) (buffer.totalCapacity() * RATIO) : 0; }
    public long pending() { return pending; }

    public long insert(long offered) {
        if (offered < 0) throw new IllegalArgumentException("Negative energy");
        if (!live()) return 0;
        long received = block.reserveInput(offered, limit);
        pending += received;
        return received;
    }

    public void rollback(long previous) {
        if (pending == previous) return;
        buffer.finish(pending - previous, RATIO, false);
        block.cancelInput(pending - previous);
        pending = previous;
    }

    public void commit() {
        if (pending == 0) return;
        buffer.finish(pending, RATIO, true);
        pending = 0;
        block.setChanged();
    }
}
