package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ExecutionResult.HostCall;
import li.cil.oc.core.runtime.ExecutionResult.Sleep;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.runtime.Machine.State.*;
import static org.junit.jupiter.api.Assertions.*;

class MachineEnergyTest {
    private final UUID id = UUID.randomUUID();
    private final ComputerRuntimeTest.Host host = new ComputerRuntimeTest.Host();
    private int steps;

    private ComputerRuntime runtime(Architecture.Factory factory) {
        return ComputerRuntime.builder(host).architecture("test", factory).build();
    }

    @Test
    void hostsCanMeterEachComputerIndependently() {
        var runtime = runtime(ctx -> () -> new Sleep(0));
        try (var pc = runtime.createMachine("test", id);
             var other = runtime.createMachine("test", UUID.randomUUID())) {
            assertEquals(Double.POSITIVE_INFINITY, other.energy());
            assertEquals(500, other.maxEnergy());
            pc.power().configure(20, 10, false);
            assertEquals(20, pc.maxEnergy());
            assertTrue(pc.consumeEnergy(7.25));
            assertEquals(2.75, pc.energy());
            assertFalse(pc.consumeEnergy(3));
            assertEquals(17.25, pc.power().charge(25));
            assertEquals(20, pc.energy());
            assertEquals(0, pc.power().charge(1));
            assertTrue(other.consumeEnergy(5000));
            assertEquals(500, other.power().stored());
        }
    }

    @Test
    void exactByteRatesAndInvalidTransfers() {
        var power = new EnergyBuffer();
        power.configure(1, 0.1, false);
        for (int i = 0; i < 1024; i++) assertTrue(power.consume(0.1 / 1024));
        assertEquals(0, power.stored());
        for (double n : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> power.charge(n));
            assertThrows(IllegalArgumentException.class, () -> power.consume(n));
            assertThrows(IllegalArgumentException.class, () -> power.configure(n, 0, false));
        }
        assertThrows(IllegalArgumentException.class, () -> power.configure(1, 2, true));
        assertThrows(IllegalArgumentException.class, () -> power.configure(0, 0, true));
        assertEquals(0, power.stored());
        assertEquals(1, power.capacity());
        assertFalse(power.unlimited());
    }

    @Test
    void sleepingSavesPowerButWakingAndDeviceWaitsCostAnActiveTick() {
        var runtime = runtime(ctx -> () -> {
            steps++;
            if (steps == 2) {
                assertEquals("wake", ctx.pollSignal().name());
                ctx.pause(3);
                return new Sleep(0);
            }
            return new Sleep(5);
        });
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(5, 5, false);
            assertTrue(pc.start());
            assertEquals(5, pc.energy());
            pc.tick();
            assertEquals(4.5, pc.energy());
            pc.tick();
            assertEquals(4.45, pc.energy());
            pc.signal("wake");
            pc.tick();
            assertEquals(3.95, pc.energy());
            pc.tick();
            pc.tick();
            assertEquals(2, steps);
            assertEquals(2.95, pc.energy());
            pc.tick();
            assertEquals(3, steps);
            for (int i = 0; i < 5; i++) pc.tick();
            assertEquals(4, steps);
            assertEquals(1.75, pc.energy());
        }
    }

    @Test
    void runningOutOfPowerCancelsPendingWorkAndRequiresAChargedRestart() {
        int[] cleanups = {0};
        var runtime = runtime(ctx -> () -> {
            assertEquals(0, ctx.energy());
            assertEquals(2, ctx.maxEnergy());
            return (HostCall) () -> steps++;
        });
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(2, 0, false);
            assertFalse(pc.start());
            assertEquals(CRASHED, pc.state());
            assertEquals("not enough energy", pc.lastError().getMessage());
            pc.power().charge(0.5);
            assertTrue(pc.start());
            pc.onShutdown(ignored -> cleanups[0]++);
            pc.tick();
            assertEquals(RUNNING, pc.state());
            pc.tick();
            assertEquals(CRASHED, pc.state());
            assertEquals(0, steps);
            assertEquals(1, cleanups[0]);
            pc.power().charge(0.5);
            pc.tick();
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.start());
            pc.tick();
            assertNull(pc.lastError());
            assertEquals(0, steps);
        }
    }

    @Test
    void zeroAndOneTickSleepsNeverEarnTheDiscount() {
        var runtime = runtime(ctx -> () -> new Sleep(steps++ % 2));
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(2, 2, false);
            assertTrue(pc.start());
            for (int i = 0; i < 5; i++) pc.tick();
            assertEquals(4, steps);
            assertEquals(CRASHED, pc.state());
        }
    }

    @Test
    void sharedScreenHasOneActivePowerSourceEvenDuringSleep() {
        var runtime = runtime(ctx -> () -> new Sleep(20));
        var panel = runtime.network().addNode(Visibility.NETWORK);
        Component.PowerConsumer display = caller -> assertTrue(caller.consumeEnergy(0.25));
        panel.attach(new Component<>(new ComponentType<>("screen", Map.of()), display), Visibility.NEIGHBORS);
        try (var a = runtime.createMachine("test", new UUID(0, 1));
             var b = runtime.createMachine("test", new UUID(0, 2))) {
            for (var pc : new Machine[]{a, b}) {
                pc.node().connect(panel);
                pc.power().configure(5, 5, false);
                assertTrue(pc.start());
            }
            b.tick();
            a.tick();
            assertEquals(4.25, a.energy());
            assertEquals(4.5, b.energy());
            a.stop();
            host.tick++;
            b.tick();
            assertEquals(4.2, b.energy());
            b.node().disconnect(panel);
            b.tick(); // component_removed wakes the sleeping machine.
            assertEquals(3.7, b.energy());
        }
    }

    @Test
    void checkpointCanResumeBelowTheBootThresholdIncludingWhenChargeIsZero() throws Exception {
        var runtime = runtime(ctx -> new Architecture() {
            public ExecutionResult resume() { return new Sleep(20); }
            public byte[] snapshot() { return new byte[0]; }
            public HostCall restore(byte[] image, boolean pending) { return null; }
        });
        byte[] image;
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(8, 0.55, false);
            assertTrue(pc.start());
            pc.tick();
            image = pc.snapshot();
            assertEquals(0.05, pc.energy());
        }
        try (var pc = runtime.createMachine("test", id)) {
            pc.restore(image);
            assertEquals(8, pc.maxEnergy());
            assertEquals(0.05, pc.energy());
            pc.tick();
            assertEquals(0, pc.energy());
            var empty = pc.snapshot();
            pc.stop();
            assertFalse(pc.start());
            pc.restore(empty);
            assertEquals(SLEEPING, pc.state());
            pc.tick();
            assertEquals(CRASHED, pc.state());
            pc.power().charge(0.5);
            assertTrue(pc.start());
        }
    }

    @Test
    void failedRestoreDoesNotReplaceTheHostBuffer() throws Exception {
        var runtime = runtime(ctx -> new Architecture() {
            public ExecutionResult resume() { return new Sleep(0); }
            public byte[] snapshot() { return new byte[0]; }
            public HostCall restore(byte[] data, boolean pending) throws IOException { throw new IOException("bad engine"); }
        });
        try (var pc = runtime.createMachine("test", id)) {
            pc.start();
            var image = pc.snapshot();
            pc.stop();
            pc.power().configure(23, 2, false);
            assertThrows(IOException.class, () -> pc.restore(image));
            assertEquals(23, pc.maxEnergy());
            assertEquals(2, pc.energy());
        }
    }

    @Test
    void sharedScreenIsBilledOnceEvenIfTheOwnerShutsDownDuringTheTick() {
        var runtime = runtime(ctx -> () -> ctx.address().getLeastSignificantBits() == 1
                ? new ExecutionResult.Shutdown(false) : new Sleep(0));
        var panel = runtime.network().addNode(Visibility.NETWORK);
        Component.PowerConsumer display = caller -> assertTrue(caller.consumeEnergy(0.25));
        panel.attach(new Component<>(new ComponentType<>("screen", Map.of()), display), Visibility.NEIGHBORS);
        try (var a = runtime.createMachine("test", new UUID(0, 1));
             var b = runtime.createMachine("test", new UUID(0, 2))) {
            for (var pc : new Machine[]{a, b}) {
                pc.node().connect(panel);
                pc.power().configure(5, 5, false);
                assertTrue(pc.start());
            }
            a.tick();
            assertEquals(STOPPED, a.state());
            b.tick();
            assertEquals(4.25, a.energy());
            assertEquals(4.5, b.energy());
            host.tick++;
            assertTrue(a.start());
            assertTrue(a.consumeEnergy(4));
            b.tick();
            a.tick();
            assertEquals(CRASHED, a.state());
            assertEquals(3.75, b.energy());
        }
    }
}
