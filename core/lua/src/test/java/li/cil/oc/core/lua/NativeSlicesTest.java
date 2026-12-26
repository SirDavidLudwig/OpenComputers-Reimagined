package li.cil.oc.core.lua;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class NativeSlicesTest {
    @Test
    void watchdogCanReleaseThePoolWhileNativeCodeIgnoresInterrupts() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new Semaphore(0);
        var finished = new CountDownLatch(1);
        var disposed = new CountDownLatch(1);
        var self = new AtomicReference<NativeSlices>();
        var owner = new AtomicReference<Thread>();
        var vm = new NativeSlices(() -> {
            entered.countDown();
            release.acquireUninterruptibly();
            assertThrows(IllegalStateException.class, () -> self.get().onOwner(() -> fail("late callback")));
            finished.countDown();
        });
        self.set(vm);
        try (var pool = Executors.newSingleThreadExecutor()) {
            try {
                var task = pool.submit(() -> {
                    owner.set(Thread.currentThread());
                    try {
                        assertThrows(IllegalStateException.class, vm::advance);
                        assertTrue(Thread.currentThread().isInterrupted());
                    } finally {
                        vm.shutdown(disposed::countDown);
                    }
                });
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                owner.get().interrupt();
                task.get(2, TimeUnit.SECONDS);
                assertEquals(1, finished.getCount());
                assertEquals(1, disposed.getCount());
                assertFalse(pool.submit(() -> Thread.currentThread().isInterrupted()).get());
            } finally {
                release.release();
            }
        }
        assertTrue(disposed.await(2, TimeUnit.SECONDS));
        assertEquals(0, finished.getCount());
    }

    @Test
    void checkpointWaitEndsEvenWithoutAnExternalWatchdog() throws Exception {
        var gate = new Semaphore(0);
        var self = new AtomicReference<NativeSlices>();
        var vm = new NativeSlices(() -> {
            self.get().pause();
            gate.acquireUninterruptibly();
        });
        self.set(vm);
        try (var pool = Executors.newSingleThreadExecutor()) {
            try {
                vm.advance();
                assertTrue(vm.paused());
                var checkpoint = pool.submit(() -> assertThrows(IllegalStateException.class, vm::advance));
                var failure = checkpoint.get(7, TimeUnit.SECONDS);
                assertInstanceOf(TimeoutException.class, failure.getCause());
                assertThrows(IllegalStateException.class, vm::advance);
                pool.submit(vm::close).get(1, TimeUnit.SECONDS);
            } finally {
                gate.release();
                vm.close();
            }
        }
    }
}
