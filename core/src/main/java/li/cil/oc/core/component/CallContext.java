package li.cil.oc.core.component;

/** Services provided by the computer making this call, not by the device. */
@FunctionalInterface
public interface CallContext {
    /** Managed machines run each cleanup once on shutdown. Raw callers must close resources themselves. */
    default void onShutdown(java.util.function.Consumer<CallContext> cleanup) {}

    boolean signal(String name, Object... args);
}
