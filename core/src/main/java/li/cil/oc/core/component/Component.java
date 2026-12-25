package li.cil.oc.core.component;

import java.util.Objects;

/** One device bound to its public contract. */
public final class Component<T> {
    private final ComponentType<T> type;
    private final T device;

    public Component(ComponentType<T> type, T device) {
        this.type = Objects.requireNonNull(type);
        this.device = Objects.requireNonNull(device);
    }

    /** Trusted host access only. Guest dispatch is limited to the callbacks on type(). */
    public T device() { return device; }

    public ComponentType<T> type() {
        return type;
    }

    /** Host dispatch only. The machine checks visibility and schedules the call before dispatch. */
    public Object[] invoke(String method, CallContext caller, Object... args) throws Exception {
        Callback<T> callback = type.methods().get(method);
        if (callback == null) throw new NoSuchMethodException(method);
        Object[] result = callback.handler().call(device, Objects.requireNonNull(caller), new Arguments(args));
        return result == null ? new Object[0] : result;
    }
}
