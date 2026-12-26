package li.cil.oc.core.runtime;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** Per-machine power storage. Hosts supply energy on the machine thread, including while stopped. */
public final class EnergyBuffer {
    // Fixed point for sub-unit charges, including single-byte I/O and individual GPU cells.
    private static final long SCALE = 3_072_000_000L;
    private long capacity = 500 * SCALE;
    private long stored = capacity;
    private boolean unlimited = true;

    public synchronized double capacity() { return (double) capacity / SCALE; }
    public synchronized double stored() { return (double) stored / SCALE; }
    public synchronized boolean unlimited() { return unlimited; }

    /** Set hardware and initial charge together. Unlimited operation leaves the reserve untouched. */
    public synchronized void configure(double capacity, double stored, boolean unlimited) {
        if (capacity <= 0 || capacity > 1_000_000 || stored > capacity)
            throw new IllegalArgumentException("Invalid energy buffer");
        long size = units(capacity);
        long charge = units(stored);
        this.capacity = size;
        this.stored = charge;
        this.unlimited = unlimited;
    }

    /** Return the amount actually accepted, so an external supply can retain the rest. */
    public synchronized double charge(double offered) {
        long amount = Math.min(units(offered), capacity - stored);
        if (unlimited) return 0;
        stored += amount;
        return (double) amount / SCALE;
    }

    /** Debit in full or leave the balance unchanged. */
    public synchronized boolean consume(double cost) {
        long amount = units(cost);
        if (unlimited) return true;
        if (amount > stored) return false;
        stored -= amount;
        return true;
    }

    public void write(DataOutput out) throws IOException {
        out.writeLong(capacity);
        out.writeLong(stored);
        out.writeBoolean(unlimited);
    }

    public static EnergyBuffer read(DataInput in) throws IOException {
        long capacity = in.readLong();
        long stored = in.readLong();
        int mode = in.readUnsignedByte();
        if (capacity <= 0 || capacity > 1_000_000 * SCALE || stored < 0 || stored > capacity || mode > 1)
            throw new IOException("Invalid saved energy buffer");
        var buffer = new EnergyBuffer();
        buffer.capacity = capacity;
        buffer.stored = stored;
        buffer.unlimited = mode == 1;
        return buffer;
    }

    private static long units(double value) {
        if (!Double.isFinite(value) || value < 0 || (value > 0 && value * SCALE < 0.5))
            throw new IllegalArgumentException("Invalid energy amount");
        return Math.round(value * SCALE);
    }
}
