package li.cil.oc.world.level.block.entity;

import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.function.BooleanSupplier;

/** Transient state for a single speaker and its drive lights. */
public final class ComputerFeedback {
    public final BlockEntity block;
    private final BooleanSupplier powered;
    private long activityUntil, nextHdd, nextFloppy;
    boolean fault;
    private BooleanSupplier humming = () -> false;
    private Runnable stopTone = () -> {};

    ComputerFeedback(BlockEntity block, BooleanSupplier powered) {
        this.block = block;
        this.powered = powered;
    }

    public boolean powered() { return powered.getAsBoolean(); }
    long worldTime() { return block.getLevel().getGameTime(); }
    void clearDisk() { activityUntil = 0; }
    public boolean hasFault() { return fault; }
    public boolean diskActive() { return worldTime() < activityUntil; }
    public boolean isHumming() { return humming.getAsBoolean(); }
    public void trackHum(BooleanSupplier playing) { humming = playing; }

    public void startTone(boolean fault, Runnable stop) {
        this.fault = fault;
        stopTone.run();
        stopTone = stop;
    }

    public boolean markDiskAccess(boolean hdd) {
        long now = worldTime();
        activityUntil = now + 8;
        if (now < (hdd ? nextHdd : nextFloppy)) return false;
        if (hdd) nextHdd = now + 10;
        else nextFloppy = now + 10;
        return true;
    }
}
