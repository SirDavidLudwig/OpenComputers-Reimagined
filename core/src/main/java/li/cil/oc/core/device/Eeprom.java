package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.io.IOException;
import java.util.Map;
import java.util.zip.CRC32;

/** Firmware and writable boot data belong to the chip, independent of machine power. */
public final class Eeprom {
    private static final double WRITE_COST = 50;
    private static final int SIZE = 4096;
    private static final int DATA_SIZE = 256;
    public static final ComponentType<Eeprom> TYPE = new ComponentType<>("eeprom", Map.of(
            "get", new Callback<>("Read firmware", 8, Callback.Access.METHOD, (d,c,a) -> new Object[]{d.code.clone()}),
            "set", new Callback<>("Replace firmware", (d,c,a) -> {
                if (d.locked) return readOnly();
                var code = bytes(a, SIZE);
                if (!c.consumeEnergy(WRITE_COST)) return new Object[]{null, "not enough energy"};
                d.code = code;
                c.pause(40);
                return null;
            }),
            "getSize", new Callback<>("Firmware capacity", (d,c,a) -> new Object[]{SIZE}),
            "getData", new Callback<>("Read boot data", Integer.MAX_VALUE, Callback.Access.METHOD, (d,c,a) -> new Object[]{d.data.clone()}),
            "setData", new Callback<>("Replace boot data", (d,c,a) -> {
                var data = bytes(a, DATA_SIZE);
                if (!c.consumeEnergy(WRITE_COST)) return new Object[]{null, "not enough energy"};
                d.data = data;
                c.pause(20);
                return null;
            }),
            "getDataSize", new Callback<>("Boot data capacity", (d,c,a) -> new Object[]{DATA_SIZE}),
            "getChecksum", new Callback<>("Firmware CRC32", (d,c,a) -> new Object[]{d.checksum()}),
            "makeReadonly", new Callback<>("Permanently lock firmware and label", (d,c,a) -> {
                if (!d.checksum().equals(a.checkString(0))) return new Object[]{null, "incorrect checksum"};
                d.locked = true;
                return new Object[]{true};
            }),
            "getLabel", new Callback<>("Read label", (d,c,a) -> new Object[]{d.label}),
            "setLabel", new Callback<>("Replace label", (d,c,a) -> {
                if (d.locked) return readOnly();
                var label = a.isDefined(0) ? a.checkString(0).strip() : "";
                d.label = label.isEmpty() ? "EEPROM" : label.substring(0, label.offsetByCodePoints(0,
                        Math.min(24, label.codePointCount(0, label.length()))));
                return new Object[]{d.label};
            })
    ));

    private byte[] code = {};
    private byte[] data = {};
    private String label = "EEPROM";
    private boolean locked;

    private static Object[] readOnly() {
        return new Object[]{null, "storage is readonly"};
    }

    private static byte[] bytes(Arguments args, int limit) {
        byte[] value = args.isDefined(0) ? args.checkByteArray(0) : new byte[0];
        if (value.length > limit) throw new IllegalArgumentException("not enough space");
        return value.clone();
    }

    private String checksum() {
        var crc = new CRC32();
        crc.update(code);
        // Legacy Guava HashCode prints the low byte first.
        return "%08x".formatted(Integer.reverseBytes((int) crc.getValue()));
    }

    private static final int FORMAT = 0x45455001; // EEP v1

    public byte[] snapshot() throws IOException {
        return DeviceImage.encode(FORMAT, out -> {
            out.writeUTF(label);
            out.writeBoolean(locked);
            out.writeInt(code.length);
            out.write(code);
            out.writeInt(data.length);
            out.write(data);
        });
    }

    public static Eeprom restore(byte[] image) throws IOException {
        var in = DeviceImage.open(FORMAT, image);
        var chip = new Eeprom();
        chip.label = in.readUTF();
        if (chip.label.isBlank() || chip.label.codePointCount(0, chip.label.length()) > 24) {
            throw new IOException("Invalid EEPROM label");
        }
        chip.locked = in.readBoolean();
        chip.code = DeviceImage.read(in, in.readInt(), SIZE);
        chip.data = DeviceImage.read(in, in.readInt(), DATA_SIZE);
        if (in.available() != 0) throw new IOException("Trailing EEPROM data");
        return chip;
    }
}
