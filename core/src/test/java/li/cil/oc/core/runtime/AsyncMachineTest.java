package li.cil.oc.core.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class AsyncMachineTest {
    private final Thread owner = Thread.currentThread();
    private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

    private Machine machine(Architecture.Factory factory) {
        var host = new ComputerRuntimeTest.Host() {
            @Override public long worldTime() {
                assertSame(owner, Thread.currentThread());
                return tick;
            }
        };
        host.tick = 42;
        var runtime = ComputerRuntime.builder(host).architecture("test", factory).build();
        return runtime.createMachine("test", UUID.randomUUID());
    }

    private void pump() throws InterruptedException {
        var task = tasks.poll(2, TimeUnit.SECONDS);
        assertNotNull(task, "worker never returned to the host");
        task.run();
    }

    @Test
    void tickDispatchesAndOnlyTheOwnerHandlesDeferredCallsAndShutdown() throws Exception {
        var thread = new AtomicReference<Thread>();
        var calls = new AtomicInteger();
        var release = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> () -> {
            thread.set(Thread.currentThread());
            if (!release.await(2, TimeUnit.SECONDS)) throw new IOException("tick blocked on guest");
            if (ctx.worldTime() != 42) throw new IOException("wrong world time");
            if (calls.get() != 0) return new ExecutionResult.Shutdown(false);
            return (ExecutionResult.HostCall) () -> {
                assertSame(owner, Thread.currentThread());
                calls.incrementAndGet();
            };
        })) {
            pc.runAsync(workers, tasks::add, () -> assertSame(owner, Thread.currentThread()));
            assertTrue(pc.start());
            pc.tick();
            release.countDown();
            assertNull(pc.lastError(), "tick blocked on guest");
            pump();
            assertNotSame(owner, thread.get());
            assertEquals(0, calls.get());
            pc.tick();
            assertEquals(1, calls.get());
            pump();
            assertEquals(Machine.State.STOPPED, pc.state());
        }
    }

    @Test
    void inputWakesWithoutAdvancingTimeOrRefillingTheSlice() throws Exception {
        var times = new java.util.ArrayList<Long>();
        var used = new java.util.ArrayList<Long>();
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> () -> {
            times.add(ctx.uptimeTicks());
            ctx.pollSignal();
            var budget = ctx.budget();
            int half = ctx.hardware().cpu().instructionsPerTick() / 2;
            budget.charge(half);
            used.add(budget.debt());
            if (budget.takeSlice()) return new ExecutionResult.Sleep(0);
            budget.yielded();
            return new ExecutionResult.Sleep(100);
        })) {
            pc.runAsync(workers, tasks::add, () -> {});
            assertTrue(pc.start());
            pc.tick();
            pump();
            assertTrue(pc.signal("key"));
            pc.wake();
            pump();
            assertEquals(java.util.List.of(1L, 1L), times);
            assertEquals(java.util.List.of(25000L, 50000L), used);
            pc.signal("another");
            pc.wake();
            pc.awaitExecution();
            assertEquals(2, times.size());
            pc.tick();
            pump();
            assertEquals(java.util.List.of(1L, 1L, 2L), times);
        }
    }

    @Test
    void cooperativeYieldCanResumeBetweenTicksButExhaustionAndDevicePausesCannot() throws Exception {
        var calls = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> () -> {
            switch (calls.incrementAndGet()) {
                case 1 -> ctx.budget().yielded();
                case 2 -> {
                    ctx.budget().charge(ctx.hardware().cpu().instructionsPerTick());
                    ctx.budget().takeSlice();
                }
                case 3 -> {
                    ctx.pause(2);
                    return new ExecutionResult.Sleep(1);
                }
            }
            return new ExecutionResult.Sleep(0);
        })) {
            pc.runAsync(workers, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pump(); // first resume completed
            pump(); // delayed cooperative continuation
            pump(); // second resume completed
            assertEquals(2, calls.get());
            assertNull(tasks.poll(60, TimeUnit.MILLISECONDS));
            pc.tick();
            pump();
            pc.signal("key");
            pc.wake();
            pc.tick();
            pc.awaitExecution();
            assertEquals(3, calls.get());
            pc.tick();
            pc.awaitExecution();
            assertEquals(4, calls.get());
        }
    }

    @Test
    void slowComputerCannotHoldTheNextHostTickOrRunTwoSlicesAtOnce() throws Exception {
        var calls = new AtomicInteger();
        var release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2); var pc = machine(ctx -> () -> {
            calls.incrementAndGet();
            if (!release.await(2, TimeUnit.SECONDS)) throw new IOException("next tick waited for worker");
            return new ExecutionResult.Sleep(1);
        })) {
            pc.runAsync(workers, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pc.tick();
            release.countDown();
            pc.awaitExecution();
            assertNull(pc.lastError());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void anUnreadSignalCannotScheduleUnboundedExtraWork() throws Exception {
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> () -> new ExecutionResult.Sleep(20))) {
            pc.runAsync(workers, tasks::add, () -> {});
            pc.start();
            pc.signal("unread");
            pc.tick();
            pump();
            assertNull(tasks.poll(100, TimeUnit.MILLISECONDS), "same unread signal woke the guest again");
        }
    }

    @Test
    void savingAndStoppingJoinWorkersAndIgnoreOldCompletions() throws Exception {
        var events = new StringBuilder();
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> new Architecture() {
            public ExecutionResult resume() {
                events.append("run ");
                return new ExecutionResult.Sleep(10);
            }
            public byte[] snapshot() { events.append("save "); return new byte[0]; }
            public void close() { events.append("close "); }
        })) {
            pc.runAsync(workers, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pc.snapshot();
            assertEquals("run save ", events.toString());
            pc.stop();
            pc.start();
            pc.tick();
            pc.stop();
            tasks.forEach(Runnable::run);
            assertEquals("run save close run close ", events.toString());
            assertEquals(Machine.State.STOPPED, pc.state());
        }
    }
}
