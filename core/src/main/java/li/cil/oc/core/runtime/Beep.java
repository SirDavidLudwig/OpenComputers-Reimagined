package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Arguments;

/** One speaker request. Dashes last twice as long as dots, with 50 ms between notes. */
public record Beep(int frequency, int milliseconds, String pattern) {
    public Beep {
        if (frequency < 20 || frequency > 2000) throw new IllegalArgumentException("invalid frequency, must be in [20, 2000]");
        if (milliseconds < 50 || milliseconds > 5000 || !pattern.matches("[.\\-]{1,32}"))
            throw new IllegalArgumentException("invalid beep duration or pattern");
    }

    static Beep parse(Arguments args) {
        if (args.count() == 1 && args.isDefined(0) && !(args.checkAny(0) instanceof Number))
            return new Beep(1000, 200, args.checkString(0));
        int frequency = args.isDefined(0) ? args.checkInteger(0) : 440;
        double seconds = args.isDefined(1) ? args.checkDouble(1) : 0.1;
        if (!Double.isFinite(seconds)) throw new IllegalArgumentException("invalid duration");
        return new Beep(frequency, Math.clamp((int) (seconds * 1000), 50, 5000), ".");
    }

    public static Beep fault(String error) {
        if ("not enough energy".equals(error)) return null;
        return new Beep(1000, 200, switch (error) {
            case "no CPU" -> "-";
            case "no RAM" -> "-.";
            case "too many components" -> "-..";
            case null, default -> "--";
        });
    }
}
