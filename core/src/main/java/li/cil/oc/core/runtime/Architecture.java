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

    @Override
    default void close() {}
}
