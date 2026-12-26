package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;

/** One virtual CPU shared by every thread and coroutine in an architecture. */
public final class ExecutionBudget {
    public static final int WORKER_TIMEOUT_SECONDS = 5;
    public enum Watchdog { OK, TIMEOUT, ABORT }

    private final int slice;
    private final long deadline;
    private long instructions, sinceYield, debt;
    // Keep fractional instructions across refills. At most 50 ms of work can accumulate.
    private static final long PERIOD = 50_000_000L;
    private long credit, lastSample;
    private boolean started, frozen;
    private int limit;
    private volatile boolean aborted;

    public ExecutionBudget(MachineHardware hardware, ComputerConfig config) {
        slice = hardware.cpu().instructionsPerTick();
        limit = slice;
        credit = slice * PERIOD;
        deadline = (long) config.yieldTimeoutTicks() * slice;
    }

    /** Report completed work. Raise a guest error once, then force termination if it cannot unwind. */
    public Watchdog charge(int count) {
        if (count < 1) throw new IllegalArgumentException("Instruction count must be positive");
        if (slice == 0) throw new IllegalStateException("no CPU");
        instructions = Math.addExact(instructions, count);
        long before = sinceYield;
        sinceYield += count;
        debt += count;
        if (expired()) return Watchdog.ABORT;
        return before < deadline && sinceYield >= deadline ? Watchdog.TIMEOUT : Watchdog.OK;
    }

    /** Consume at most one tick. A forced suspension never resets the watchdog. */
    public boolean takeSlice() {
        if (aborted) return true;
        if (limit == 0 || debt < limit) return false;
        if (started) credit -= limit * PERIOD;
        debt -= limit;
        return true;
    }

    void abort() { aborted = true; }

    public boolean expired() { return aborted || sinceYield >= deadline + 10L * slice; }

    /** Report a guest wait or deferred host call, including a zero-duration guest wait. */
    public void yielded() {
        if (started) credit -= debt * PERIOD;
        sinceYield = debt = 0;
    }

    boolean beginSlice(RuntimeHost host) {
        long now = host.nanoTime();
        boolean paused = host.paused();
        if (started && !frozen && !paused) {
            long elapsed = Math.clamp(now - lastSample, 0L, PERIOD);
            credit = Math.min(slice * PERIOD, credit + elapsed * slice);
        }
        started = true;
        lastSample = now;
        frozen = paused;
        // Whole milliseconds keep every CPU tier aligned to bulk instruction hooks.
        int perMillis = slice / 50;
        limit = perMillis == 0 ? 0 : (int) (credit / PERIOD / perMillis) * perMillis;
        return !paused && limit > 0;
    }

    long credit() { return credit; }

    void restoreCredit(long saved) throws java.io.IOException {
        if (saved < 0 || saved > slice * PERIOD) throw new java.io.IOException("Invalid CPU credit");
        credit = saved;
    }

    public double cpuTime() { return slice == 0 ? 0 : instructions / (20.0 * slice); }
    public long instructions() { return instructions; }
    public long sinceYield() { return sinceYield; }
    public long debt() { return debt; }

    public void restore(long instructions, long sinceYield, long debt) {
        if (debt < 0 || debt > sinceYield || sinceYield > instructions)
            throw new IllegalArgumentException("Invalid execution counters");
        this.instructions = instructions;
        this.sinceYield = sinceYield;
        this.debt = debt;
    }
}
