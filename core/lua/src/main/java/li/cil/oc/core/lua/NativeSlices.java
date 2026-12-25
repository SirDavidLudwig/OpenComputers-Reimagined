package li.cil.oc.core.lua;

import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Lua 5.3 cannot yield through a debug hook. Park the native stack at the hook instead.
 * The tick owner and the VM take turns. Only the VM touches JNLua during a resume.
 */
final class NativeSlices implements AutoCloseable {
    private final Semaphore cpu = new Semaphore(0);
    private final Semaphore owner = new Semaphore(0);
    private final Thread worker;
    private FutureTask<?> request;
    private Throwable failure;
    private boolean paused;
    private boolean closing;

    NativeSlices(Runnable resume) {
        worker = Thread.ofPlatform().daemon().name("OpenComputers Lua").start(() -> {
            try {
                while (!closing) {
                    cpu.acquireUninterruptibly();
                    if (closing) break;
                    resume.run();
                    owner.release();
                }
            } catch (Throwable error) {
                failure = error;
                owner.release();
            }
        });
    }

    /** Run until the Lua resume returns or its instruction budget expires. */
    void advance() {
        do {
            cpu.release();
            owner.acquireUninterruptibly();
            if (failure != null) throw new IllegalStateException("Native Lua worker failed", failure);
            if (request == null) return;
            request.run();
            request = null;
        } while (true);
    }

    boolean paused() { return paused; }

    boolean pause() {
        if (closing) return false;
        paused = true;
        owner.release();
        cpu.acquireUninterruptibly();
        paused = false;
        return !closing;
    }

    <T> T onOwner(Supplier<T> action) {
        if (closing) throw new IllegalStateException("Machine stopping");
        var call = new FutureTask<>(action::get);
        request = call;
        owner.release();
        cpu.acquireUninterruptibly();
        if (call.state() == java.util.concurrent.Future.State.FAILED) {
            var cause = call.exceptionNow();
            if (cause instanceof RuntimeException error) throw error;
            throw new IllegalStateException(cause);
        }
        return call.resultNow();
    }

    @Override public void close() {
        closing = true;
        cpu.release();
        boolean interrupted = false;
        while (worker.isAlive()) {
            try { worker.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
