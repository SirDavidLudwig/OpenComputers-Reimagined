package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Robot;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ExecutionResult.HostCall;
import li.cil.oc.core.runtime.ExecutionResult.Shutdown;
import li.cil.oc.core.runtime.ExecutionResult.Sleep;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import static li.cil.oc.core.runtime.Machine.State.*;
import static org.junit.jupiter.api.Assertions.*;

class MachineTest {
    private final UUID id = UUID.randomUUID();
    private final ArrayList<ExecutionContext> boots = new ArrayList<>();
    private int steps;
    private int closes;

    private ComputerRuntime runtime(Architecture.Factory factory) {
        return ComputerRuntime.builder(new ComputerRuntimeTest.Host())
                .config(new ComputerConfig(1, 257)).architecture("test", context -> {
                    boots.add(context);
                    return factory.open(context);
                }).build();
    }

    @Test
    void signalCodecPreservesTypesAndLargeIntegerKeys() throws Exception {
        var values = new Object[]{(byte)2, (short)3, 4, Long.MAX_VALUE, 0.25f, 1.25, null, "☃",
                Map.of(Long.MAX_VALUE, "one", Long.MAX_VALUE-1, "two")};
        var out = new java.io.ByteArrayOutputStream();
        Signal.snapshot("mixed", values).write(new java.io.DataOutputStream(out));
        var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(out.toByteArray()));
        var signal = Signal.read(in, 192 * 1024);
        for (int i = 0; i < values.length; i++) assertEquals(values[i], signal.arguments().checkAny(i));
    }

    @Test
    void signalsAlsoHaveAPerMachineByteLimitReleasedByPollingAndRestart() {
        var hardware = new MachineHardware(MachineHardware.Cpu.ONE, MachineHardware.Ram.K192);
        try (var pc = runtime(context -> () -> new Sleep(1)).createMachine("test", id, hardware)) {
            pc.start();
            var data = new byte[100000];
            var repeated = java.util.Collections.nCopies(100, data).toArray();
            assertFalse(pc.signal("many", repeated));
            if (java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                    && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
                long before = bean.getCurrentThreadAllocatedBytes();
                assertFalse(pc.signal("many", repeated));
                assertTrue(bean.getCurrentThreadAllocatedBytes() - before < hardware.memoryBytes());
            }
            assertTrue(pc.signal("packet", Map.of("data", data)));
            assertFalse(pc.signal("overflow", data));
            assertEquals("packet", boots.getFirst().pollSignal().name());
            assertTrue(pc.signal("more", data));
            pc.stop();
            assertTrue(pc.start());
            assertFalse(pc.signal("oversized", "x".repeat(200000)));
            assertTrue(pc.signal("after", data));
            assertEquals("after", boots.getLast().pollSignal().name());
        }
    }

    @Test
    void unmanagedEnginesSeeTheirOwnRuntimeSettings() throws Exception {
        var runtime = runtime(context -> () -> new Sleep(0));
        try (var raw = runtime.openArchitecture("test", id, (name, args) -> false)) {
            assertSame(runtime.config(), boots.getFirst().config());
        }
    }

    @Test
    void resumesAfterDeferredCallAndReleasesTheAddressOnlyOnClose() {
        var runtime = runtime(context -> new Architecture() {
            public ExecutionResult resume() {
                return switch (++steps) {
                    case 1 -> new Sleep(2);
                    case 2 -> (HostCall) () -> steps++;
                    case 4 -> new Shutdown(true);
                    default -> new Shutdown(false);
                };
            }
            public void close() { closes++; }
        });
        assertThrows(NoSuchElementException.class, () -> runtime.createMachine("missing", id));
        var machine = runtime.createMachine("test", id);
        assertEquals(STOPPED, machine.state());
        assertFalse(machine.signal("ignored"));
        assertTrue(machine.start());
        assertFalse(machine.start());
        assertEquals(id, boots.getFirst().address());
        assertEquals(0, boots.getFirst().uptimeTicks());
        machine.tick();
        assertEquals(SLEEPING, machine.state());
        machine.tick();
        assertEquals(1, steps);
        machine.tick();
        assertEquals(2, steps);
        assertTrue(machine.signal("old"));
        machine.tick();
        assertEquals(4, steps);
        assertEquals(2, boots.size());
        assertEquals(4, boots.getFirst().uptimeTicks());
        assertEquals(0, boots.getLast().uptimeTicks());
        assertEquals(1, closes);
        assertEquals(RUNNING, machine.state());
        assertNull(boots.getLast().pollSignal());
        assertFalse(boots.getFirst().signal("stale"));
        assertThrows(IllegalStateException.class, () -> boots.getFirst().save(new byte[0]));
        machine.tick();
        assertEquals(STOPPED, machine.state());
        assertEquals(2, closes);
        machine.close();
        machine.close();
        assertEquals(CLOSED, machine.state());
        assertFalse(machine.start());
        runtime.createMachine("test", id).close();
    }

    @Test
    void deviceDelayBlocksSignalsButDoesNotSurvivePowerOff() {
        var runtime = runtime(context -> () -> {
            steps++;
            context.pause(3);
            return new Sleep(0);
        });
        try (var machine = runtime.createMachine("test", id)) {
            assertTrue(machine.start());
            machine.tick();
            assertTrue(machine.signal("queued"));
            machine.tick();
            machine.tick();
            assertEquals(1, steps);
            assertEquals(SLEEPING, machine.state());
            machine.tick();
            assertEquals(2, steps);
            assertEquals(4, boots.getFirst().uptimeTicks());
            assertEquals("queued", boots.getFirst().pollSignal().name());
            machine.stop();
            assertTrue(machine.start());
            machine.tick();
            assertEquals(3, steps);
        }
    }

    @Test
    void checkpointSurvivesADeviceDelayLongerThanGuestSleep() throws Exception {
        var runtime = runtime(context -> new Architecture() {
            public ExecutionResult resume() {
                steps++;
                context.pause(4);
                return new Sleep(1);
            }
            public byte[] snapshot() { return new byte[0]; }
            public HostCall restore(byte[] data, boolean pending) { return null; }
        });
        try (var machine = runtime.createMachine("test", id)) {
            assertTrue(machine.start());
            assertThrows(IllegalArgumentException.class, () -> machine.pause(0));
            machine.tick();
            machine.tick();
            machine.tick();
            var image = machine.snapshot();
            machine.stop();
            machine.restore(image);
            machine.tick();
            assertEquals(1, steps);
            machine.tick();
            assertEquals(2, steps);
        }
    }

    @Test
    void cleanupCanReadStateAfterTheExecutionContextIsReleased() {
        try (var machine = runtime(context -> () -> new Shutdown(false)).createMachine("test", id)) {
            assertTrue(machine.start());
            machine.onShutdown(c -> assertNotNull(machine.state()));
            machine.tick();
            assertEquals(STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
        }
    }

    @Test
    void signalsWakeSleepAndSnapshotBinaryAndTableDataInFifoOrder() throws Exception {
        var machine = runtime(context -> () -> { steps++; return new Sleep(100); }).createMachine("test", id);
        machine.start();
        machine.tick();
        var context = boots.getFirst();
        byte[] bytes = {5};
        var table = new java.util.HashMap<>(Map.of("a", "b"));
        assertTrue(machine.signal("first", true, null, bytes, table));
        bytes[0] = 0;
        table.clear();
        for (int i = 1; i <= 256; i++) assertTrue(context.signal("more", i));
        assertFalse(machine.signal("overflow"));
        machine.tick();
        assertEquals(2, steps);
        var event = context.pollSignal();
        assertEquals("first", event.name());
        var args = event.arguments();
        assertTrue(args.checkBoolean(0));
        assertFalse(args.isDefined(1));
        assertEquals(5, args.checkByteArray(2)[0]);
        assertEquals(Map.of("a", "b"), args.checkTable(3));
        for (int i = 1; i <= 256; i++) assertEquals(i, context.pollSignal().arguments().checkInteger(0));
        assertThrows(IllegalArgumentException.class, () -> machine.signal("bad", new Object()));
        assertNull(context.pollSignal());
        assertTrue(machine.signal("last"));
        machine.stop();
        assertFalse(machine.signal("later"));
        assertTrue(machine.start());
        assertNull(boots.getLast().pollSignal());
        machine.close();
    }

    @Test
    void failedOpenResumeAndHostCallAreRecoverableAndCloseExactlyOnce() {
        var failure = new Exception("failure");
        var machine = runtime(context -> {
            if (boots.size() == 1) throw failure;
            return new Architecture() {
                public ExecutionResult resume() throws Exception {
                    if (boots.size() == 2) throw failure;
                    return (HostCall) () -> { throw failure; };
                }
                public void close() {
                    closes++;
                    if (boots.size() == 2) throw new IllegalStateException();
                }
            };
        }).createMachine("test", id);
        assertFalse(machine.start());
        assertEquals(CRASHED, machine.state());
        assertFalse(boots.getFirst().signal("stale"));
        assertSame(failure, machine.lastError());
        assertTrue(machine.start());
        assertNull(machine.lastError());
        machine.tick();
        assertEquals(CRASHED, machine.state());
        assertSame(failure, machine.lastError());
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(machine.start());
        machine.tick();
        machine.tick();
        assertEquals(CRASHED, machine.state());
        assertEquals(2, closes);
        assertTrue(machine.start());
        machine.tick();
        machine.stop();
        machine.tick();
        assertEquals(STOPPED, machine.state());
        machine.close();
        assertEquals(3, closes);
    }

    @Test
    void miningHoldsTheHostCallUntilTheBlockBreaksOrTheSwingFails() {
        var address = UUID.randomUUID();
        var host = new Robot.Host() {
            public boolean move(Robot.Direction direction) { return false; }
            public Robot.Detection detect(Robot.Direction direction) { return new Robot.Detection(true, "solid"); }
            public Robot.Result interact(Robot.Interaction request) {
                return ++steps < 3 ? null : new Robot.Result(false, "interrupted");
            }
        };
        var runtime = runtime(context -> new Architecture() {
            Object[] result;
            public ExecutionResult resume() {
                if (result == null) return (HostCall) () -> result = context.tryInvoke(address, "swing", 3);
                assertArrayEquals(new Object[]{false, "interrupted"}, result);
                return new Shutdown(false);
            }
        });
        var node = runtime.network().addNode(address, Visibility.NETWORK);
        node.attach(new Component<>(Robot.TYPE, new Robot(host, "Test", Robot.Direction.NORTH)), Visibility.NETWORK);
        try (var machine = runtime.createMachine("test", id)) {
            machine.start();
            machine.node().connect(node);
            machine.tick();
            for (int tick = 1; tick <= 3; tick++) {
                machine.signal("wake");
                machine.tick();
                assertNull(machine.lastError());
                assertEquals(tick, steps);
                assertEquals(tick == 3 ? STOPPED : RUNNING, machine.state());
            }
        }
    }

    @Test
    void chargesSharedDirectBudgetAndRechecksVisibilityOnDeferredCalls() {
        var device = UUID.randomUUID();
        var runtime = runtime(context -> () -> {
            assertEquals("card", context.components().get(device));
            assertTrue(context.type(device).methods().containsKey("slow"));
            int before = steps;
            assertEquals(before + 1, context.tryInvoke(device, "fast")[0]);
            assertEquals(before + 2, context.tryInvoke(device, "fast")[0]);
            assertNull(context.tryInvoke(device, "fast"));
            assertNull(context.tryInvoke(device, "slow"));
            return (HostCall) () -> context.tryInvoke(device, "slow");
        });
        var node = runtime.network().addNode(device, Visibility.NETWORK);
        node.attach(new Component<>(new ComponentType<>("card", Map.of(
                "fast", new Callback<>("", 2, Callback.Access.METHOD, (d,c,a) -> new Object[]{++steps}),
                "slow", new Callback<>("", (d,c,a) -> new Object[]{++steps}))), "card"), Visibility.NETWORK);
        try (var machine = runtime.createMachine("test", id)) {
            machine.start();
            machine.node().connect(node);
            assertEquals("component_added", boots.getFirst().pollSignal().name());
            machine.tick();
            assertEquals(2, steps);
            machine.tick();
            assertEquals(5, steps); // One synchronized call, then two direct calls in the new tick.
            node.remove();
            machine.tick();
            assertInstanceOf(NoSuchElementException.class, machine.lastError());
            assertEquals(5, steps);
            assertThrows(IllegalStateException.class, () -> boots.getFirst().components());
        }
    }

    @Test
    void rawEngineDelegatesSignalsEvenWhenItsReceiverIsAMachine() throws Exception {
        var runtime = runtime(context -> () -> new Sleep(0));
        try (var machine = runtime.createMachine("test", id);
             var raw = runtime.openArchitecture("test", UUID.randomUUID(), machine)) {
            machine.start();
            assertTrue(boots.getFirst().signal("forward"));
            assertEquals("forward", boots.getLast().pollSignal().name());
        }
    }

    @Test
    void stopClosesOpenFilesEvenWhenTheDiskIsDisconnected() throws Exception {
        var disk = new li.cil.oc.core.device.MemoryFileSystem(4096);
        var device = new Component<>(li.cil.oc.core.device.MemoryFileSystem.TYPE, disk);
        var machine = runtime(context -> () -> new Sleep(1)).createMachine("test", id);
        machine.start();
        Object handle = device.invoke("open", machine, "file", "w")[0];
        assertNotNull(handle);
        machine.stop();
        machine.start();
        assertNull(device.invoke("write", machine, handle, "stale")[0]);
        assertEquals(true, device.invoke("remove", machine, "file")[0]);
        machine.close();
    }

    @Test
    void cleanupFailureCannotSkipOtherResourcesOrTriggerReboot() {
        var machine = runtime(context -> () -> new Shutdown(true)).createMachine("test", id);
        machine.start();
        machine.onShutdown(c -> { throw new IllegalStateException("cleanup"); });
        machine.onShutdown(c -> closes++);
        machine.tick();
        assertEquals(CRASHED, machine.state());
        assertEquals(1, boots.size());
        assertEquals(1, closes);
        assertEquals("cleanup", machine.lastError().getMessage());
        machine.close();
        assertEquals(1, closes);
    }

    @Test
    void concurrentSendersCannotOverfillOrLoseAcceptedSignals() throws Exception {
        try (var machine = runtime(context -> () -> new Sleep(1)).createMachine("test", id)) {
            machine.start();
            var accepted = java.util.concurrent.ConcurrentHashMap.<Integer>newKeySet();
            try (var threads = java.util.concurrent.Executors.newFixedThreadPool(4)) {
                var jobs = new ArrayList<java.util.concurrent.Future<?>>();
                for (int i = 0; i < 1000; i++) {
                    int number = i;
                    jobs.add(threads.submit(() -> {
                        if (machine.signal("event", number)) accepted.add(number);
                    }));
                }
                for (var job : jobs) job.get();
            }
            assertEquals(257, accepted.size());
            var context = boots.getFirst();
            for (Signal signal; (signal = context.pollSignal()) != null;) {
                assertTrue(accepted.remove(signal.arguments().checkInteger(0)));
            }
            assertTrue(accepted.isEmpty());
        }
    }

    @Test
    void unawareEngineUsesOrdinaryDeferredCallsForDeviceWaitsWithoutRepeatingEffects() {
        var address = UUID.randomUUID();
        var runtime = runtime(context -> new Architecture() {
            Object[] result;
            public ExecutionResult resume() throws Exception {
                steps++;
                if (result == null) {
                    result = context.tryInvoke(address, "write");
                    if (result == null) return (HostCall) () -> result = context.tryInvoke(address, "write");
                }
                assertArrayEquals(new Object[]{"saved"}, result);
                return new Shutdown(false);
            }
        });
        var writes = new int[1];
        var drive = runtime.network().addNode(address, Visibility.NETWORK);
        var type = new ComponentType<int[]>("storage", Map.of("write",
                new Callback<>("Write", 2, Callback.Access.METHOD, (d, c, a) -> {
                    d[0]++;
                    c.pause(2);
                    return new Object[]{"saved"};
                })));
        drive.attach(new Component<>(type, writes), Visibility.NEIGHBORS);
        try (var machine = runtime.createMachine("test", id)) {
            machine.node().connect(drive);
            assertTrue(machine.start());
            machine.tick();
            assertEquals(SLEEPING, machine.state());
            assertTrue(machine.signal("event"));
            machine.tick();
            assertEquals(1, steps);
            machine.tick();
            assertEquals(STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
            assertEquals(2, steps);
            assertEquals(1, writes[0]);
        }
    }
}
