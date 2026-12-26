package li.cil.oc.core.lua;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static li.cil.oc.core.runtime.ExecutionBudget.WORKER_TIMEOUT_SECONDS;

/**
 * Lua 5.3 cannot yield through a debug hook. Park the native stack at the hook instead.
 * The tick owner and the VM take turns. Only the VM touches JNLua during a resume.
 */
final class NativeSlices implements AutoCloseable {
    private final Semaphore cpu = new Semaphore(0);
    private final Semaphore owner = new Semaphore(0);
    private final FutureTask<Void> worker;
    private FutureTask<?> request;
    private Throwable failure;
    private boolean paused;
    private volatile boolean closing, abandoned;
    private final Runnable resume;
    private Runnable action, dispose;

    NativeSlices(Runnable resume) {
        this.resume = resume;
        worker = new FutureTask<>(() -> {
            while (!closing) {
                cpu.acquireUninterruptibly();
                if (closing) break;
                var next = action;
                action = null;
                try { next.run(); }
                catch (Throwable error) { failure = error; }
                owner.release();
            }
            // This is the only thread that can know the native stack has unwound.
            if (dispose != null) dispose.run();
            return null;
        });
        Thread.ofPlatform().daemon().name("OpenComputers Lua").start(worker);
    }

    boolean stopped() { return closing || abandoned; }

    void checkRunning() {
        if (stopped()) throw new IllegalStateException("Native Lua worker stopped");
    }

    /** Run until the Lua resume returns or its instruction budget expires. */
    void advance() { advance(resume); }

    void advance(Runnable next) {
        checkRunning();
        action = next;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WORKER_TIMEOUT_SECONDS);
        do {
            cpu.release();
            try {
                if (!owner.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))
                    throw new TimeoutException("Native Lua worker timed out");
            } catch (InterruptedException | TimeoutException timeout) {
                abandoned = true;
                if (timeout instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IllegalStateException("Native Lua worker did not return", timeout);
            }
            if (failure != null) throw new IllegalStateException("Native Lua worker failed", failure);
            if (request == null) return;
            request.run();
            request = null;
        } while (true);
    }

    boolean paused() { return paused; }

    boolean pause() {
        if (stopped()) return false;
        paused = true;
        owner.release();
        cpu.acquireUninterruptibly();
        paused = false;
        return !stopped();
    }

    <T> T onOwner(Supplier<T> action) {
        checkRunning();
        var call = new FutureTask<>(action::get);
        request = call;
        owner.release();
        cpu.acquireUninterruptibly();
        checkRunning();
        if (call.state() == java.util.concurrent.Future.State.FAILED) {
            var cause = call.exceptionNow();
            if (cause instanceof RuntimeException error) throw error;
            throw new IllegalStateException(cause);
        }
        return call.resultNow();
    }

    @Override public void close() { shutdown(null); }

    void shutdown(Runnable dispose) {
        if (closing) return;
        this.dispose = dispose;
        closing = true;
        cpu.release();
        if (abandoned) return;
        try {
            worker.get(WORKER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException("Native Lua shutdown failed", failure);
        }
    }
}
