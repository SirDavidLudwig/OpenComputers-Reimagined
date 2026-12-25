package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Arguments;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record Signal(String name, Arguments arguments) {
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
