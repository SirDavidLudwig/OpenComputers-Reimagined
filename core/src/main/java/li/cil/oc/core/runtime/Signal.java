package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Arguments;

import li.cil.oc.core.device.DeviceImage;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record Signal(String name, Arguments arguments) {
    /** Logical payload size including each copy of a binary string in a flat table. */
    public long sizeBytes() {
        long size = sizeOf(name);
        for (int i = 0; i < arguments.count(); i++) size += sizeOf(arguments.checkAny(i));
        return size;
    }

    static long sizeBytes(String name, Object[] args) {
        long size = sizeOf(name);
        for (var value : args) size += sizeOf(value);
        return size;
    }

    private static long sizeOf(Object arg) {
        if (!(arg instanceof Map<?, ?> table)) return scalarSize(arg);
        long size = 40;
        for (var item : table.entrySet()) size += 8 + scalarSize(item.getKey()) + scalarSize(item.getValue());
        return size;
    }

    private static long scalarSize(Object value) {
        return switch (value) {
            case String text -> 16L + text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            case byte[] bytes -> 16L + bytes.length;
            case null, default -> 8L;
        };
    }

    static Signal snapshot(String name, Object[] values) {
        Object[] copy = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            if (values[i] instanceof Map<?, ?> table) {
                var entries = new LinkedHashMap<>();
                table.forEach((key, value) -> entries.put(scalar(key), scalar(value)));
                copy[i] = Map.copyOf(entries);
            } else {
                copy[i] = scalar(values[i]);
            }
        }
        return new Signal(Objects.requireNonNull(name), new Arguments(copy));
    }

    private static Object scalar(Object value) {
        return switch (value) {
            case null -> null;
            case String _, Boolean _, Byte _, Short _, Integer _, Long _, Float _, Double _ -> value;
            case byte[] bytes -> bytes.clone();
            default -> throw new IllegalArgumentException("Unsupported signal value");
        };
    }

    public void write(DataOutputStream out) throws IOException {
        writeValue(out, name);
        out.writeInt(arguments.count());
        for (int i = 0; i < arguments.count(); i++) writeValue(out, arguments.checkAny(i));
    }

    private static void writeValue(DataOutputStream out, Object value) throws IOException {
        switch (value) {
            case null -> out.writeByte(0);
            case Boolean b -> { out.writeByte(1); out.writeBoolean(b); }
            case Double n -> { out.writeByte(2); out.writeDouble(n); }
            case Byte n -> { out.writeByte(6); out.writeByte(n); }
            case Short n -> { out.writeByte(7); out.writeShort(n); }
            case Integer n -> { out.writeByte(8); out.writeInt(n); }
            case Long n -> { out.writeByte(9); out.writeLong(n); }
            case Float n -> { out.writeByte(10); out.writeFloat(n); }
            case String s -> {
                out.writeByte(3);
                byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                out.writeInt(bytes.length);
                out.write(bytes);
            }
            case byte[] b -> { out.writeByte(4); out.writeInt(b.length); out.write(b); }
            case Map<?, ?> map -> {
                out.writeByte(5);
                out.writeInt(map.size());
                for (var e : map.entrySet()) { writeValue(out, e.getKey()); writeValue(out, e.getValue()); }
            }
            default -> throw new IOException("Invalid signal");
        }
    }

    public static Signal read(DataInputStream in, int limit) throws IOException {
        if (!(readValue(in, limit, false) instanceof String name)) throw new IOException("Invalid event name");
        int count = in.readInt();
        if (count < 0 || count > limit / 8 || count > in.available()) throw new IOException("Invalid event size");
        var args = new Object[count];
        for (int i = 0; i < count; i++) args[i] = readValue(in, limit, true);
        return new Signal(name, new Arguments(args));
    }

    private static Object readValue(DataInputStream in, int limit, boolean allowMap) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 0 -> null;
            case 1 -> in.readBoolean();
            case 2 -> in.readDouble();
            case 3 -> new String(DeviceImage.read(in, in.readInt(), limit), java.nio.charset.StandardCharsets.UTF_8);
            case 4 -> DeviceImage.read(in, in.readInt(), limit);
            case 5 -> {
                int count = in.readInt();
                if (!allowMap || count < 0 || count > limit / 24) throw new IOException("Invalid event table");
                var map = new LinkedHashMap<>();
                for (int i = 0; i < count; i++) {
                    var key = readValue(in, limit, false);
                    var value = readValue(in, limit, false);
                    if (key == null || value == null || map.put(key, value) != null)
                        throw new IOException("Invalid event entry");
                }
                yield Map.copyOf(map);
            }
            case 6 -> in.readByte();
            case 7 -> in.readShort();
            case 8 -> in.readInt();
            case 9 -> in.readLong();
            case 10 -> in.readFloat();
            default -> throw new IOException("Invalid event argument");
        };
    }
}
