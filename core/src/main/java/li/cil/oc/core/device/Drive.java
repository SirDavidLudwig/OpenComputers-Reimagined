package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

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
                int start = d.offset(a.checkInteger(0), SECTOR);
                return new Object[]{Arrays.copyOfRange(d.data, start, start + SECTOR)};
            })),
            entry("writeSector", direct(5, "Overwrite up to one sector", (d,c,a) -> {
                int start = d.offset(a.checkInteger(0), SECTOR);
                byte[] value = a.checkByteArray(1);
                if (value.length > SECTOR) throw new IllegalArgumentException("sector overflow");
                System.arraycopy(value, 0, d.data, start, value.length);
                return new Object[]{true};
            })),
            entry("readByte", direct(48, "Read an unsigned byte", (d,c,a) ->
                    new Object[]{Byte.toUnsignedInt(d.data[d.offset(a.checkInteger(0), 1)])})),
            entry("writeByte", direct(24, "Write an unsigned byte", (d,c,a) -> {
                int value = a.checkInteger(1);
                if (value < 0 || value > 255) throw new IllegalArgumentException("invalid byte");
                d.data[d.offset(a.checkInteger(0), 1)] = (byte) value;
                return new Object[]{true};
            }))
    ));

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
    public byte[] image() { return data.clone(); }

    private int offset(int index, int unit) {
        if (index < 1 || index > data.length / unit) throw new IllegalArgumentException("outside drive");
        return (index - 1) * unit;
    }

    private static Callback<Drive> direct(int rate, String doc, Callback.Handler<Drive> handler) {
        return new Callback<>(doc, rate, Callback.Access.METHOD, handler);
    }
}
