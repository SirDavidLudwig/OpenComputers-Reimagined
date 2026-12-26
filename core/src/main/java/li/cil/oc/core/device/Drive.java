package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.ComponentType;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import static java.util.Map.entry;

/** Raw, one-based block storage. Only a host can supply or retrieve the entire medium. */
public final class Drive {
    public static final int SECTOR = 512;
    public static final ComponentType<Drive> TYPE = new ComponentType<>("drive", Map.ofEntries(
            entry("getCapacity", direct(64, "Size in bytes", (d,c,a) -> new Object[]{d.data.length})),
            entry("getSectorSize", direct(64, "Bytes per sector", (d,c,a) -> new Object[]{SECTOR})),
            entry("getPlatterCount", direct(64, "Platter count", (d,c,a) -> new Object[]{1})),
            entry("readSector", direct(10, "Read one sector", (d,c,a) -> {
                int start = d.offset(integer(a, 0), SECTOR);
                d.access(start, false);
                return new Object[]{Arrays.copyOfRange(d.data, start, start + SECTOR)};
            })),
            entry("writeSector", direct(5, "Overwrite up to one sector", (d,c,a) -> {
                int start = d.offset(integer(a, 0), SECTOR);
                byte[] value = a.checkByteArray(1);
                if (value.length > SECTOR) throw new IllegalArgumentException("sector overflow");
                d.access(start, true);
                System.arraycopy(value, 0, d.data, start, value.length);
                return new Object[]{true};
            })),
            entry("readByte", direct(48, "Read an unsigned byte", (d,c,a) -> {
                int start = d.offset(integer(a, 0), 1);
                d.access(start, false);
                return new Object[]{Byte.toUnsignedInt(d.data[start])};
            })),
            entry("writeByte", direct(24, "Write an unsigned byte", (d,c,a) -> {
                int value = integer(a, 1);
                if (value < 0 || value > 255) throw new IllegalArgumentException("invalid byte");
                int start = d.offset(integer(a, 0), 1);
                d.access(start, true);
                d.data[start] = (byte) value;
                return new Object[]{true};
            }))
    ), 1);

    private final byte[] data;

    public Drive(int sectors) {
        if (sectors <= 0 || sectors > Integer.MAX_VALUE / SECTOR) throw new IllegalArgumentException("invalid capacity");
        data = new byte[sectors * SECTOR];
    }

    public Drive(byte[] image) {
        if (image.length == 0 || image.length % SECTOR != 0) throw new IllegalArgumentException("invalid drive length");
        data = image.clone();
    }

    public int sectors() { return data.length / SECTOR; }
    public byte[] image() {
        for (var range : claimed) range.flush.run();
        return data.clone();
    }

    // A mounted block range has one writer. Raw reads still see the latest bytes.
    private final ArrayList<Range> claimed = new ArrayList<>();
    private record Range(int start, int end, Runnable flush) {}

    private void access(int offset, boolean write) {
        for (var range : claimed) {
            if (offset < range.start || offset >= range.end) continue;
            if (write) throw new IllegalArgumentException("drive range in use");
            range.flush.run();
        }
    }

    ByteBuffer slice(int first, int count) {
        int start = offset(first, SECTOR);
        if (count < 1 || count > sectors() - first + 1) throw new IllegalArgumentException("outside drive");
        int end = start + count * SECTOR;
        for (var range : claimed) {
            if (start < range.end && end > range.start) throw new IllegalArgumentException("drive range in use");
        }
        return ByteBuffer.wrap(data).slice(start, end - start);
    }

    void claim(ByteBuffer slice, Runnable flush) {
        int start = slice.arrayOffset();
        claimed.add(new Range(start, start + slice.capacity(), flush));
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
        if (index < 1 || index > data.length / unit) throw new IllegalArgumentException("outside drive");
        return (index - 1) * unit;
    }

    private static Callback<Drive> direct(int rate, String doc, Callback.Handler<Drive> handler) {
        return new Callback<>(doc, rate, Callback.Access.METHOD, handler);
    }
}
