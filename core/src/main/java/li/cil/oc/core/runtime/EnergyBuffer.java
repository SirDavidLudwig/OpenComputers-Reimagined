package li.cil.oc.core.runtime;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;

/** Physical storage stays local. Linked buffers debit and charge together under one grid lock. */
public final class EnergyBuffer {
    // Fixed point for sub-unit charges, including single-byte I/O and individual GPU cells.
    private static final long SCALE = 3_072_000_000L;
    private long capacity = 500 * SCALE;
    private long stored = capacity;
    private long pending;
    private boolean unlimited = true;

    private final Object grid;
    private List<EnergyBuffer> group = List.of(this);

    public EnergyBuffer() { grid = this; }

    public EnergyBuffer(Object grid) { this.grid = java.util.Objects.requireNonNull(grid); }

    /** Called by the component graph when publishing a merge or split. */
    public static void link(List<EnergyBuffer> buffers) {
        if (buffers.isEmpty()) return;
        var group = List.copyOf(buffers);
        var grid = group.getFirst().grid;
        if (new LinkedHashSet<>(group).size() != group.size() || group.stream().anyMatch(b -> b.grid != grid))
            throw new IllegalArgumentException("Invalid power group");
        synchronized (grid) {
            for (var buffer : group) buffer.group = group;
        }
    }

    /** A removed device may be saved before the graph finishes publishing a batch. */
    public void disconnect() {
        synchronized (grid) {
            if (group.size() == 1) return;
            var remaining = group.stream().filter(cell -> cell != this).toList();
            for (var cell : remaining) cell.group = remaining;
            group = List.of(this);
        }
    }

    /** Retain existing charge when a capacitor loses a neighbor. Excess can only drain. */
    public void resize(double capacity) {
        if (capacity <= 0 || capacity > 1_000_000) throw new IllegalArgumentException("Invalid energy buffer");
        synchronized (grid) { this.capacity = units(capacity); }
    }

    private long size() { return Math.max(capacity, stored); }

    public double capacity() { synchronized (grid) { return (double) size() / SCALE; } }
    public double stored() { synchronized (grid) { return (double) stored / SCALE; } }
    public boolean unlimited() { synchronized (grid) { return unlimited; } }
    public double totalStored() { synchronized (grid) { return (double) total(false) / SCALE; } }
    public double totalCapacity() { synchronized (grid) { return (double) total(true) / SCALE; } }

    private long total(boolean size) {
        long sum = 0;
        for (var cell : group) if (!cell.unlimited) sum += size ? cell.size() : cell.stored;
        return sum;
    }

    public void configure(double capacity, double stored, boolean unlimited) {
        if (capacity <= 0 || capacity > 1_000_000 || stored > capacity)
            throw new IllegalArgumentException("Invalid energy buffer");
        long size = units(capacity);
        long charge = units(stored);
        synchronized (grid) {
            this.capacity = size;
            this.stored = charge;
            this.unlimited = unlimited;
        }
    }

    /** Fill or drain the local buffer first. */
    private long transfer(long amount, boolean fill) {
        long remaining = move(amount, fill);
        for (var cell : group) {
            if (remaining == 0) break;
            if (cell != this && !cell.unlimited) remaining = cell.move(remaining, fill);
        }
        return amount - remaining;
    }

    private long move(long amount, boolean fill) {
        long moved = Math.min(amount, fill ? size() - stored : stored);
        stored += fill ? moved : -moved;
        return amount - moved;
    }

    /** Reserve whole external units without letting workers spend an uncommitted transfer. */
    public long reserve(long offered, int perUnit) {
        if (offered < 0 || perUnit <= 0 || SCALE % perUnit != 0) throw new IllegalArgumentException();
        synchronized (grid) {
            if (unlimited) return 0;
            long room = total(true) - total(false) - reserved();
            long amount = Math.min(offered, Math.max(0, room) / (SCALE / perUnit));
            pending += amount * (SCALE / perUnit);
            return amount;
        }
    }

    private long reserved() {
        long sum = 0;
        for (var cell : group) sum += cell.pending;
        return sum;
    }

    public double projected() {
        synchronized (grid) { return (double) (total(false) + reserved()) / SCALE; }
    }

    public void finish(long amount, int perUnit, boolean commit) {
        synchronized (grid) {
            if (amount < 0 || perUnit <= 0 || SCALE % perUnit != 0 || amount > pending / (SCALE / perUnit))
                throw new IllegalArgumentException();
            long value = amount * (SCALE / perUnit);
            pending -= value;
            if (commit) transfer(value, true);
        }
    }

    public double charge(double offered) {
        long amount = units(offered);
        synchronized (grid) {
            if (unlimited || amount == 0) return 0;
            long available = Math.max(0, total(true) - total(false) - reserved());
            return (double) transfer(Math.min(amount, available), true) / SCALE;
        }
    }

    public boolean consume(double cost) {
        long amount = units(cost);
        synchronized (grid) {
            if (unlimited) return true;
            if (amount > stored && amount > total(false)) return false;
            transfer(amount, false);
            return true;
        }
    }

    /** Balance isolated sides by fill fraction. Multiple sides can touch the same network. */
    public static void balance(List<EnergyBuffer> sides) {
        if (sides.isEmpty()) return;
        var grid = sides.getFirst().grid;
        synchronized (grid) {
            var cells = new LinkedHashSet<EnergyBuffer>();
            for (var side : sides) {
                if (side.grid != grid) throw new IllegalArgumentException("Different power grids");
                for (var cell : side.group) if (!cell.unlimited) cells.add(cell);
            }
            long charge = 0, size = 0;
            for (var cell : cells) {
                charge += cell.stored;
                size += cell.size();
            }
            for (var cell : cells) {
                long capacity = cell.size();
                cell.stored = size == capacity ? charge : Math.round((double) charge / size * capacity);
                charge -= cell.stored;
                size -= capacity;
            }
        }
    }

    public void write(DataOutput out) throws IOException {
        synchronized (grid) {
            out.writeLong(size());
            out.writeLong(stored);
            out.writeBoolean(unlimited);
        }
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
