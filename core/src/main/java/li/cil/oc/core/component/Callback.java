package li.cil.oc.core.component;

import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * An unbound guest operation. A zero limit requests host-thread execution.
 * For direct calls the machine charges 1 / directLimit against its own tick budget.
 */
public record Callback<T>(String doc, int directLimit, Access access, Handler<T> handler,
                          ToIntFunction<T> deviceLimit) {
    /** Optional per-invocation pricing. Must not change device state before the call is accepted. */
    public interface DirectCost {
        double directCost(String method, Arguments args, double standard);

        default double directCost(CallContext caller, String method, Arguments args, double standard) {
            return directCost(method, args, standard);
        }
    }

    public enum Access { METHOD, GETTER, SETTER, GETTER_SETTER }

    @FunctionalInterface
    public interface Handler<T> {
        Object[] call(T device, CallContext caller, Arguments args) throws Exception;
    }

    public Callback {
        Objects.requireNonNull(doc);
        Objects.requireNonNull(access);
        Objects.requireNonNull(handler);
        if (directLimit < 0) throw new IllegalArgumentException("Negative direct call limit");
    }

    public Callback(String doc, int directLimit, Access access, Handler<T> handler) {
        this(doc, directLimit, access, handler, null);
    }

    Callback<T> bind(T device) {
        return deviceLimit == null ? this : new Callback<>(doc, deviceLimit.applyAsInt(device), access, handler);
    }

    public Callback(String doc, Handler<T> handler) {
        this(doc, 0, Access.METHOD, handler);
    }

    public boolean direct() {
        return directLimit > 0;
    }
}
