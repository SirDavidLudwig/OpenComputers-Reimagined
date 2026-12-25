package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Arguments;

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
}
