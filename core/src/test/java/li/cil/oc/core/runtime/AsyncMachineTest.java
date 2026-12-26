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
    private long nanos;
    private boolean frozen;
    private final Thread owner = Thread.currentThread();
    private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

    private Machine machine(Architecture.Factory factory) {
        var host = new ComputerRuntimeTest.Host() {
            @Override public long nanoTime() { return nanos; }
            @Override public boolean paused() { return frozen; }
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
            used.add(budget.instructions());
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
            nanos += 50_000_000;
            pc.tick();
            pump();
            assertEquals(java.util.List.of(1L, 1L, 2L), times);
        }
    }

    @Test
    void cooperativeYieldCanResumeBetweenTicksButDevicePausesCannot() throws Exception {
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
            nanos += 50_000_000;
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
    void cpuRefillsContinuouslyWithoutTickBonusesAndFreezesWithTheHost() {
        var work = new AtomicInteger();
        try (var pc = machine(ctx -> () -> {
            do {
                ctx.budget().charge(250);
                work.addAndGet(250);
            } while (!ctx.budget().takeSlice());
            return new ExecutionResult.Sleep(0);
        })) {
            pc.runAsync(Runnable::run, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pc.awaitExecution();
            assertEquals(50_000, work.get());
            pc.tick();
            pc.awaitExecution();
            assertEquals(50_000, work.get(), "an extra tick cannot grant CPU credit");
            nanos += 15_000_000;
            pc.signal("key");
            pc.wake();
            pc.awaitExecution();
            assertEquals(65_000, work.get());
            frozen = true;
            nanos += 1_000_000_000;
            pc.wake();
            pc.awaitExecution();
            frozen = false;
            nanos += 1_000_000_000;
            pc.tick();
            pc.awaitExecution();
            assertEquals(65_000, work.get());
            nanos += 5_000_000_000L;
            pc.tick();
            pc.awaitExecution();
            assertEquals(115_000, work.get(), "idle credit is bounded");
        }
    }

    @Test
    void restoringADepletedComputerDoesNotMintAnotherSlice() throws Exception {
        var calls = new AtomicInteger();
        try (var pc = machine(ctx -> new Architecture() {
            public ExecutionResult resume() {
                calls.incrementAndGet();
                ctx.budget().charge(50_000);
                ctx.budget().takeSlice();
                return new ExecutionResult.Sleep(0);
            }
            public byte[] snapshot() { return new byte[0]; }
            public ExecutionResult.HostCall restore(byte[] data, boolean deferred) { return null; }
        })) {
            pc.runAsync(Runnable::run, tasks::add, () -> {});
            pc.start();
            pc.tick();
            var image = pc.snapshot();
            pc.stop();
            nanos += 500_000_000;
            pc.restore(image);
            pc.tick();
            pc.awaitExecution();
            assertEquals(1, calls.get());
            nanos += 50_000_000;
            pc.tick();
            pc.awaitExecution();
            assertEquals(2, calls.get());
        }
    }

    @Test
    void busyMachinesRejoinTheTailAndKeepRunningBetweenTicks() throws Exception {
        var jobs = new LinkedBlockingQueue<Runnable>();
        var order = new StringBuilder();
        try (var a = machine(ctx -> () -> {
            order.append('a');
            ctx.budget().charge(50_000);
            ctx.budget().takeSlice();
            return new ExecutionResult.Sleep(0);
        }); var b = machine(ctx -> () -> {
            order.append('b');
            return new ExecutionResult.Sleep(20);
        })) {
            for (var pc : java.util.List.of(a, b)) {
                pc.runAsync(jobs::add, tasks::add, () -> {});
                pc.start();
                pc.tick();
            }
            jobs.remove().run();
            nanos += 50_000_000;
            pump();
            jobs.remove().run();
            pump();
            for (int i = 0; i < 5; i++) {
                if (jobs.isEmpty()) pump();
                assertEquals(1, jobs.size());
                jobs.remove().run();
                nanos += 50_000_000;
                pump();
            }
            assertEquals("abaaaaa", order.toString());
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
    void busyTicksAdvanceTimeReleasePausesAndBillWithoutTouchingTheWorker() throws Exception {
        var ctx = new AtomicReference<ExecutionContext>();
        var jobs = new LinkedBlockingQueue<Runnable>();
        try (var pc = machine(context -> {
            ctx.set(context);
            return () -> new ExecutionResult.Sleep(0);
        })) {
            pc.power().configure(10, 10, false);
            pc.runAsync(jobs::add, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pc.pause(2);
            for (int i = 2; i <= 20; i++) pc.tick();
            jobs.remove().run();
            assertEquals(20, ctx.get().uptimeTicks());
            assertEquals(0, ctx.get().pauseTicks());
            assertEquals(0, pc.energy());
            assertTrue(jobs.isEmpty());
            pump();
            pc.tick();
            pc.tick(30);
            jobs.remove().run();
            pump();
            assertEquals(Machine.State.CRASHED, pc.state());
            assertEquals("not enough energy", pc.lastError().getMessage());
            assertTrue(jobs.isEmpty());
        }
    }

    @Test
    void wallWatchdogInterruptsAStuckWorkerEvenWithNoGuestInstructions() throws Exception {
        var unwound = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor(); var pc = machine(ctx -> () -> {
            try {
                new CountDownLatch(1).await(7, TimeUnit.SECONDS);
            } catch (InterruptedException expected) {
                if (ctx.budget().expired() && ctx.budget().takeSlice()) unwound.countDown();
            }
            return new ExecutionResult.Sleep(0);
        })) {
            pc.runAsync(workers, tasks::add, () -> {});
            pc.start();
            pc.tick();
            pc.awaitExecution();
            assertEquals(0, unwound.getCount());
            assertEquals(Machine.State.CRASHED, pc.state());
            assertInstanceOf(TimeoutException.class, pc.lastError());
            assertFalse(workers.submit(() -> Thread.currentThread().isInterrupted()).get());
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
