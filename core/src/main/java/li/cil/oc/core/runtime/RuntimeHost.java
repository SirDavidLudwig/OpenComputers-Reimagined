package li.cil.oc.core.runtime;

import li.cil.oc.core.network.ComponentNetwork;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/** A world or standalone host owns the clock and storage namespace for its runtime. */
public interface RuntimeHost {
    /** Return a shared graph for machines on the same host thread, or an isolated graph by default. */
    default ComponentNetwork componentNetwork() { return new ComponentNetwork(); }

    /** Monotonic CPU clock, sampled on the host thread. */
    default long nanoTime() { return System.nanoTime(); }

    default boolean paused() { return false; }

    /** Play a speaker request on the host thread. */
    default void beep(UUID computer, Beep sound) {}

    /** Current world time in ticks. This clock may jump when the host changes the time. */
    long worldTime();

    /** An empty result means no snapshot exists. Read failures must propagate. */
    Optional<byte[]> load(UUID computer, String architecture) throws IOException;

    /** Replace this snapshot atomically, keeping the previous one if writing fails. */
    void save(UUID computer, String architecture, byte[] data) throws IOException;
}
