package li.cil.oc.core.component;

/** Services provided by the computer making this call, not by the device. */
@FunctionalInterface
public interface CallContext {
    /** Request a cold start, for example after a modem receives its wake message. */
    default boolean start() { return false; }

    default double energy() { return Double.POSITIVE_INFINITY; }
    default double maxEnergy() { return 500; }

    /** Debit before committing a device operation. Unmetered host calls always succeed. */
    default boolean consumeEnergy(double amount) { return true; }

    /** Direct-call units available each tick, before any calls have been made. */
    default double callBudget() { return 1; }

    /** A guest operation reached physical media. May run on the machine worker. */
    default void diskAccess(boolean floppy) {}

    /** Delay the caller after this operation. Queued signals cannot shorten the wait. */
    default void pause(int ticks) {}

    /** Repeat this unfinished host call next tick without resuming the guest. */
    default void retryNextTick() {}

    /** Managed machines run each cleanup once on shutdown. Raw callers must close resources themselves. */
    default void onShutdown(java.util.function.Consumer<CallContext> cleanup) {}

    /** Drop the hook when the final resource has already been closed. */
    default void cancelShutdown(java.util.function.Consumer<CallContext> cleanup) {}

    /** Host-only lookup, or null if the device is not visible to this computer. */
    default Object device(java.util.UUID address) { return null; }

    /** Broadcast a visible device's event to its observers on the host network. */
    default void emitFrom(java.util.UUID address, String name, Object... args) {}

    boolean signal(String name, Object... args);
}
