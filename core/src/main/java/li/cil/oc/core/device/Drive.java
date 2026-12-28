package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

import static java.util.Map.entry;
import static java.util.Objects.checkFromIndexSize;

/** Raw, one-based block storage. Only a host can supply or retrieve the entire medium. */
public final class Drive implements Callback.DirectCost, Component.Shared {
    public static final int SECTOR = 512;
    private static final int READ_RATE = 10;
    private static final int WRITE_RATE = 5;
    public static final ComponentType<Drive> TYPE = new ComponentType<>("drive", Map.ofEntries(
            entry("getSmart", direct(10, "Physical disk health and access counters", (d,c,a) ->
                    d.data instanceof RaidController ? new Object[]{null, "use raid.getSmart(bay)"} : new Object[]{d.health.smart()})),
            entry("getHealth", direct(10, "Remaining durability in percent", (d,c,a) ->
                    d.data instanceof RaidController ? new Object[]{null, "use raid.getSmart(bay)"} : new Object[]{d.health.percent()})),
            entry("getCapacity", direct(Integer.MAX_VALUE, "Size in bytes", (d,c,a) -> new Object[]{d.data.capacity()})),
            entry("getSectorSize", direct(Integer.MAX_VALUE, "Bytes per sector", (d,c,a) -> new Object[]{SECTOR})),
            entry("getPlatterCount", direct(Integer.MAX_VALUE, "Platter count", (d,c,a) -> new Object[]{d.performance.platters()})),
            entry("readSector", new Callback<Drive>("Read one sector", READ_RATE, Callback.Access.METHOD, (d,c,a) -> {
                int start = d.offset(integer(a, 0), SECTOR);
                d.access(start, false);
                d.charge(c, SECTOR, false);
                byte[] result = d.read(start, SECTOR);
                d.health.access(false);
                d.complete(c, start / SECTOR);
                return new Object[]{result};
            }, d -> d.performance.sectorReads())),
            entry("writeSector", new Callback<Drive>("Overwrite up to one sector", WRITE_RATE, Callback.Access.METHOD, (d,c,a) -> {
                int start = d.offset(integer(a, 0), SECTOR);
                byte[] value = a.checkByteArray(1);
                if (value.length > SECTOR) throw new IllegalArgumentException("sector overflow");
                d.access(start, true);
                d.charge(c, value.length, true);
                d.data.write(start, ByteBuffer.wrap(value));
                if (value.length > 0) d.health.access(true);
                d.complete(c, start / SECTOR);
                return new Object[]{true};
            }, d -> d.performance.sectorWrites())),
            entry("readByte", new Callback<Drive>("Read an unsigned byte", 48, Callback.Access.METHOD, (d,c,a) -> {
                int start = d.offset(integer(a, 0), 1);
                d.access(start, false);
                d.charge(c, 1, false);
                int value = Byte.toUnsignedInt(d.read(start, 1)[0]);
                d.health.access(false);
                d.complete(c, start / SECTOR);
                return new Object[]{value};
            }, d -> d.performance.byteReads())),
            entry("writeByte", new Callback<Drive>("Write an unsigned byte", 24, Callback.Access.METHOD, (d,c,a) -> {
                int value = integer(a, 1);
                if (value < 0 || value > 255) throw new IllegalArgumentException("invalid byte");
                int start = d.offset(integer(a, 0), 1);
                d.access(start, true);
                d.charge(c, 1, true);
                d.data.write(start, ByteBuffer.wrap(new byte[]{(byte) value}));
                d.health.access(true);
                d.complete(c, start / SECTOR);
                return new Object[]{true};
            }, d -> d.performance.byteWrites()))
    ), 1);

    @Override public void detach(CallContext caller) {}
    @Override public Object mutex() { return data instanceof RaidController ? data : this; }

    int cost(boolean write) { return data instanceof RaidController raid ? raid.cost(write) : 1; }

    private void charge(CallContext caller, int length, boolean write) {
        if (data instanceof RaidController && !caller.consumeEnergy(length * (write ? 0.25 : 0.1) / 1024 * cost(write)))
            throw new IllegalArgumentException("not enough energy");
    }

    private final DriveHealth health;
    private final BlockDevice data;
    private final DrivePerformance performance;
    private final int tracks;
    private int head;

    public Drive(int sectors) {
        if (sectors <= 0 || sectors > Integer.MAX_VALUE / SECTOR) throw new IllegalArgumentException("invalid capacity");
        this(ByteBuffer.allocate(sectors * SECTOR));
    }

    public Drive(byte[] image) {
        if (image.length == 0 || image.length % SECTOR != 0) throw new IllegalArgumentException("invalid drive length");
        this(ByteBuffer.wrap(image.clone()));
    }

    public Drive(ByteBuffer data) {
        this(BlockDevice.wrap(data));
    }

    public Drive(BlockDevice data) {
        this(data, READ_RATE, WRITE_RATE);
    }

    public Drive(BlockDevice data, int readRate, int writeRate) {
        this(data, new DrivePerformance(readRate, writeRate, 48, 24, readRate, writeRate, 1, 0, 0));
    }

    public Drive(BlockDevice data, DrivePerformance performance) {
        this(data, performance, new DriveHealth());
    }

    public Drive(BlockDevice data, DrivePerformance performance, DriveHealth health) {
        this.health = Objects.requireNonNull(health);
        if (data.capacity() <= 0 || data.capacity() % SECTOR != 0) throw new IllegalArgumentException("invalid drive length");
        this.data = data;
        this.performance = Objects.requireNonNull(performance);
        tracks = Math.ceilDiv(sectors(), performance.platters());
    }

    public int sectors() { return data.capacity() / SECTOR; }

    public int headPosition() { return head; }

    public void restoreHeadPosition(int position) {
        if (position < 0 || position >= tracks) throw new IllegalArgumentException("invalid head position");
        head = position;
    }

    DrivePerformance performance() { return performance; }

    @Override public double directCost(String method, Arguments args, double standard) {
        return switch (method) {
            case "readSector", "readByte" -> standard * cost(false) + DrivePerformance.CALLBACK_COST;
            case "writeSector", "writeByte" -> standard + DrivePerformance.CALLBACK_COST;
            default -> standard;
        };
    }

    private void complete(CallContext caller, int sector) {
        boolean seek = Math.abs(sector % tracks - head) > 128;
        access(caller, sector, seek ? performance.seekTicks() : 0, null);
    }

    // Only raw operations pay mechanical seek time. Managed files use the filesystem call budget.
    void fileAccess(CallContext caller, int sector, Runnable activity) {
        access(caller, sector, 0, activity);
    }

    private void access(CallContext caller, int sector, int seekTicks, Runnable activity) {
        long ticks = (long) performance.accessTicks() + seekTicks;
        head = sector % tracks;
        if (activity == null) caller.diskAccess(performance == DrivePerformance.FLOPPY);
        else activity.run();
        if (ticks > 0) caller.pause((int) Math.min(Integer.MAX_VALUE, ticks));
    }

    public void flush() {
        for (var range : claimed) range.flush.run();
    }

    public byte[] image() {
        flush();
        return read(0, data.capacity());
    }

    private byte[] read(int start, int length) {
        var target = ByteBuffer.allocate(length);
        data.read(start, target);
        return target.array();
    }

    // A mounted block range has one writer. Raw reads still see the latest bytes.
    private final ArrayList<Range> claimed = new ArrayList<>();
    private record Range(int start, int end, Runnable flush) {}

    boolean failed() {
        return data instanceof RaidController raid ? !raid.volume().online() : health.failed();
    }

    void requireAvailable() {
        if (failed()) throw new IllegalArgumentException("drive failed");
    }

    void beginFileTransfer() {
        if (data instanceof RaidController raid) raid.volume().beginAccess();
    }

    void endFileTransfer() {
        if (data instanceof RaidController raid) raid.volume().endAccess(this);
    }

    void fileTransfer(boolean write) { health.access(write); }

    // Mounts, checksums and checkpoint compaction are host bookkeeping.
    private BlockDevice volume() {
        return data instanceof RaidController raid ? raid.volume() : data;
    }

    private void access(int offset, boolean write) {
        requireAvailable();
        for (var range : claimed) {
            if (offset < range.start || offset >= range.end) continue;
            if (write) throw new IllegalArgumentException("drive range in use");
            range.flush.run();
            return;
        }
    }

    private int rangeStart(int first, int count) {
        int start = offset(first, SECTOR);
        if (count < 1 || count > sectors() - first + 1) throw new IllegalArgumentException("outside drive");
        int end = start + count * SECTOR;
        for (var range : claimed) {
            if (start < range.end && end > range.start) throw new IllegalArgumentException("drive range in use");
        }
        return start;
    }

    BlockDevice slice(int first, int count) {
        int start = rangeStart(first, count);
        int length = count * SECTOR;
        return new BlockDevice() {
            @Override public int capacity() { return length; }
            @Override public void read(int offset, ByteBuffer target) {
                volume().read(start + checkFromIndexSize(offset, target.remaining(), length), target);
            }
            @Override public void write(int offset, ByteBuffer source) {
                volume().write(start + checkFromIndexSize(offset, source.remaining(), length), source);
            }
        };
    }

    void claim(int first, int count, Runnable flush) {
        int start = rangeStart(first, count);
        claimed.add(new Range(start, start + count * SECTOR, flush));
    }

    void release(int first) {
        claimed.removeIf(range -> range.start == (first - 1) * SECTOR);
    }

    // Unlike legacy reads, block I/O cannot safely truncate a fractional address.
    static int integer(Arguments args, int index) {
        double n = args.checkDouble(index);
        if (n != (int) n) throw new IllegalArgumentException("expected integer");
        return (int) n;
    }

    private int offset(int index, int unit) {
        if (index < 1 || index > data.capacity() / unit) throw new IllegalArgumentException("outside drive");
        return (index - 1) * unit;
    }

    private static Callback<Drive> direct(int rate, String doc, Callback.Handler<Drive> handler) {
        return new Callback<>(doc, rate, Callback.Access.METHOD, handler);
    }
}
