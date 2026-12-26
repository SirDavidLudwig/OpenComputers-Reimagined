package li.cil.oc.core.runtime;

/** A single computer's execution engine. The caller owns it from creation until close. */
@FunctionalInterface
public interface Architecture extends AutoCloseable {
    @FunctionalInterface
    interface Factory {
        Architecture open(ExecutionContext context) throws Exception;
    }

    /** Run one bounded slice. Exceptions propagate to the machine driving this engine. */
    ExecutionResult resume() throws Exception;

    /** Apply a live memory change between slices. Throw if the guest no longer fits. */
    default void resizeMemory(int bytes) {}

    /** Save the engine and any pending host request between ticks. */
    default byte[] snapshot() throws java.io.IOException {
        throw new java.io.IOException("Architecture does not support live snapshots");
    }

    /** Rebuild the continuation without dispatching a pending call. */
    default ExecutionResult.HostCall restore(byte[] data, boolean pending) throws java.io.IOException {
        throw new java.io.IOException("Architecture does not support live snapshots");
    }

    @Override
    default void close() {}
}
