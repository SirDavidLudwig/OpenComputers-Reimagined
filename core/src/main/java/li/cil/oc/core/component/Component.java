package li.cil.oc.core.component;

import java.util.Objects;

/** One device bound to its public contract. */
public final class Component<T> {
    private final ComponentType<T> type;
    private final T device;

    /** A device with a continuous load, billed by the connected machine each tick. */
    public interface PowerConsumer {
        void updatePower(CallContext caller);
    }

    public interface DeviceInfo {
        java.util.Map<String, String> deviceInfo();
    }

    public Component(ComponentType<T> type, T device) {
        this.device = Objects.requireNonNull(device);
        if (type.methods().values().stream().anyMatch(callback -> callback.deviceLimit() != null)) {
            var methods = new java.util.HashMap<>(type.methods());
            methods.replaceAll((name, callback) -> callback.bind(device));
            type = new ComponentType<>(type.name(), methods, type.slotQuarters());
        }
        this.type = type;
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
