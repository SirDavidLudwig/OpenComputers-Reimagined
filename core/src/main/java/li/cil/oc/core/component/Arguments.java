package li.cil.oc.core.component;

import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Callback positions are zero-based in Java and one-based in guest errors. */
public final class Arguments {
    private final Object[] values;

    public Arguments(Object... values) {
        this.values = values.clone();
    }

    public int count() {
        return values.length;
    }

    public boolean isDefined(int index) {
        return index >= 0 && index < values.length && values[index] != null;
    }

    public Object checkAny(int index) {
        return require(index, "value");
    }

    public boolean checkBoolean(int index) {
        if (require(index, "boolean") instanceof Boolean value) return value;
        throw typeError(index, "boolean");
    }

    public double checkDouble(int index) {
        if (require(index, "number") instanceof Number value) return value.doubleValue();
        throw typeError(index, "number");
    }

    public int checkInteger(int index) {
        if (!(require(index, "integer") instanceof Number number)) throw typeError(index, "integer");
        double value = number.doubleValue();
        if (Double.isNaN(value)) {
            throw new IllegalArgumentException("bad argument #" + (index + 1) + " (number has no integer representation)");
        }
        // Legacy programs use math.huge for unbounded reads. Java's cast saturates at the int limits.
        return (int) value;
    }

    public String checkString(int index) {
        return switch (require(index, "string")) {
            case String text -> text;
            case byte[] bytes -> new String(bytes, UTF_8);
            case null, default -> throw typeError(index, "string");
        };
    }

    public byte[] checkByteArray(int index) {
        return switch (require(index, "string")) {
            case String text -> text.getBytes(UTF_8);
            case byte[] bytes -> bytes;
            case null, default -> throw typeError(index, "string");
        };
    }

    public Map<?, ?> checkTable(int index) {
        if (require(index, "table") instanceof Map<?, ?> table) return table;
        throw typeError(index, "table");
    }

    private Object require(int index, String expected) {
        if (index >= values.length) throw typeError(index, expected);
        return values[index];
    }

    private IllegalArgumentException typeError(int index, String expected) {
        String actual = index >= values.length ? "no value" : switch (values[index]) {
            case null -> "nil";
            case Boolean ignored -> "boolean";
            case Byte _, Short _, Integer _, Long _ -> "integer";
            case Number ignored -> "number";
            case String _, byte[] _ -> "string";
            case Map<?, ?> ignored -> "table";
            default -> "userdata";
        };
        return new IllegalArgumentException("bad argument #" + (index + 1) + " (" + expected + " expected, got " + actual + ")");
    }
}
