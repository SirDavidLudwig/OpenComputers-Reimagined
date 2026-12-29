package li.cil.oc.core.runtime;

/** A request from an engine to the machine driving it. */
public sealed interface ExecutionResult {
    /** A signal may wake the machine early. Non-positive delays yield immediately. */
    record Sleep(int ticks) implements ExecutionResult {}

    record Shutdown(boolean reboot) implements ExecutionResult {}

    /** Run on the host thread before resuming the engine. Unfinished calls may request another tick. */
    @FunctionalInterface
    non-sealed interface HostCall extends ExecutionResult {
        void run() throws Exception;
    }
}
