package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;

/** One virtual CPU shared by every thread and coroutine in an architecture. */
public final class ExecutionBudget {
    public enum Watchdog { OK, TIMEOUT, ABORT }

    private final int slice;
    private final long deadline;
    private long instructions, sinceYield, debt;
    private long spent;
    private boolean exhausted;

    public ExecutionBudget(MachineHardware hardware, ComputerConfig config) {
        slice = hardware.cpu().instructionsPerTick();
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
        if (slice == 0 || debt < slice) return false;
        exhausted = true;
        debt -= slice;
        return true;
    }

    public boolean expired() { return sinceYield >= deadline + 10L * slice; }

    /** Report a guest wait or deferred host call, including a zero-duration guest wait. */
    public void yielded() {
        spent = debt;
        sinceYield = debt = 0;
    }

    boolean exhausted() { return exhausted; }

    void beginTick() {
        spent = 0;
        exhausted = false;
    }

    // A real wait resets the watchdog, but a wake in this tick must still pay for prior work.
    boolean continueSlice() {
        if (exhausted) return false;
        debt += spent;
        spent = 0;
        return true;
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
