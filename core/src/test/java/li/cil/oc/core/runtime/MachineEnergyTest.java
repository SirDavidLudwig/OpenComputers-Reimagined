package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ExecutionResult.HostCall;
import li.cil.oc.core.runtime.ExecutionResult.Sleep;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static li.cil.oc.core.runtime.Machine.State.*;
import static org.junit.jupiter.api.Assertions.*;

class MachineEnergyTest {
    private final UUID id = UUID.randomUUID();
    private int steps;

    private ComputerRuntime runtime(Architecture.Factory factory) {
        return ComputerRuntime.builder(new ComputerRuntimeTest.Host()).architecture("test", factory).build();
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

    @Test void robotUsesItsOwnRunAndSleepRatesAndStartupThreshold() {
        var runtime = runtime(ctx -> () -> new Sleep(100));
        var battery = new EnergyBuffer();
        battery.configure(20000, 2.25, false);
        try (var pc = runtime.createMachine("test", id)) {
            pc.usePower(battery, li.cil.oc.core.device.Robot.COST_PER_TICK);
            assertFalse(pc.start());
            battery.charge(0.25);
            assertTrue(pc.start());
            battery.charge(1);
            pc.tick(10);
            assertEquals(1, battery.stored());
            pc.tick(20);
            assertEquals(0.75, battery.stored());
            assertThrows(IllegalStateException.class, () -> pc.usePower(new EnergyBuffer(), 1));
            pc.stop();
            pc.usePower(battery);
            for (double rate : new double[]{0, -1, 1e-11, Double.NaN, Double.POSITIVE_INFINITY})
                assertThrows(IllegalArgumentException.class, () -> pc.usePower(battery, rate));
            assertFalse(pc.start(), "a regular case requires five units");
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

    private static void advance(Machine pc, int ticks) {
        for (int i = 0; i < ticks; i++) pc.tick();
    }

    @Test
    void originalRunningRateIsFivePerTenTicksAtEveryCpuTier() {
        var runtime = runtime(ctx -> () -> new Sleep(0));
        for (var cpu : MachineHardware.Cpu.values()) {
            if (cpu == MachineHardware.Cpu.NONE) continue;
            var hardware = new MachineHardware(cpu, MachineHardware.Ram.K512);
            try (var pc = runtime.createMachine("test", id, hardware)) {
                pc.power().configure(20, 4.999999, false);
                assertFalse(pc.start());
                pc.power().charge(0.000001);
                assertTrue(pc.start());
                assertEquals(5, pc.energy());
                pc.power().charge(15);
                advance(pc, 9);
                assertEquals(20, pc.energy());
                pc.tick();
                assertEquals(15, pc.energy());
                advance(pc, 10);
                assertEquals(10, pc.energy());
            }
        }
    }

    @Test
    void sampleUsesSleepOnlyWhileStillIdleAndExemptsDevicePauses() {
        var runtime = runtime(ctx -> () -> {
            switch (++steps) {
                case 1 -> { return new Sleep(40); }
                case 2 -> {
                    assertEquals("wake", ctx.pollSignal().name());
                    ctx.pause(11);
                    return new Sleep(0);
                }
                default -> { return new Sleep(9); }
            }
        });
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(20, 20, false);
            assertTrue(pc.start());
            advance(pc, 10);
            assertEquals(19.5, pc.energy());
            advance(pc, 9);
            pc.signal("wake");
            pc.tick(); // Signal on the sample tick.
            assertEquals(14.5, pc.energy());
            advance(pc, 10); // Tick 30 is a device pause.
            assertEquals(2, steps);
            assertEquals(14.5, pc.energy());
            advance(pc, 10); // Sleep from tick 31 expires on tick 40.
            assertEquals(4, steps);
            assertEquals(9.5, pc.energy());
        }
    }

    @Test
    void runningOutOfPowerCancelsPendingWorkAndRequiresAChargedRestart() {
        int[] cleanups = {0};
        var runtime = runtime(ctx -> () -> {
            assertEquals(5, ctx.maxEnergy());
            if (ctx.uptimeTicks() == 9) return (HostCall) () -> steps++;
            return new Sleep(0);
        });
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(5, 0, false);
            assertFalse(pc.start());
            assertEquals(CRASHED, pc.state());
            assertEquals("not enough energy", pc.lastError().getMessage());
            pc.power().charge(5);
            assertTrue(pc.start());
            pc.onShutdown(ignored -> cleanups[0]++);
            advance(pc, 9);
            assertEquals(RUNNING, pc.state());
            assertTrue(pc.consumeEnergy(1));
            pc.tick();
            assertEquals(CRASHED, pc.state());
            assertEquals(4, pc.energy());
            assertEquals(0, steps);
            assertEquals(1, cleanups[0]);
            pc.power().charge(1);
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
            pc.power().configure(5, 5, false);
            assertTrue(pc.start());
            advance(pc, 10);
            assertEquals(0, pc.energy());
            advance(pc, 10);
            assertEquals(19, steps);
            assertEquals(CRASHED, pc.state());
        }
    }

    @Test
    void rebootDoesNotRestartTheBillingPeriod() {
        var runtime = runtime(ctx -> () -> ++steps == 6 ? new ExecutionResult.Shutdown(true) : new Sleep(0));
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(10, 10, false);
            assertTrue(pc.start());
            advance(pc, 9);
            assertEquals(10, pc.energy());
            pc.tick();
            assertEquals(10, steps);
            assertEquals(5, pc.energy());
        }
    }

    @Test
    void busyTicksRenewDirectCallsAndSettleEachDisplayBillAfterTheWorkerReturns() throws Exception {
        var ready = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var screen = UUID.randomUUID();
        var runtime = runtime(ctx -> () -> {
            assertNotNull(ctx.tryInvoke(screen, "touch"));
            assertNull(ctx.tryInvoke(screen, "touch"));
            ready.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            assertNotNull(ctx.tryInvoke(screen, "touch"));
            return new Sleep(20);
        });
        var panel = runtime.network().addNode(screen, Visibility.NETWORK);
        Component.PowerConsumer display = caller -> assertTrue(caller.consumeEnergy(0.25));
        var touch = new Callback<Component.PowerConsumer>("", 1, Callback.Access.METHOD, (d, c, a) -> new Object[0]);
        panel.attach(new Component<>(new ComponentType<>("screen", Map.of("touch", touch)), display), Visibility.NEIGHBORS);
        try (var workers = Executors.newSingleThreadExecutor();
             var pc = runtime.createMachine("test", id)) {
            pc.node().connect(panel);
            pc.power().configure(20, 20, false);
            pc.runAsync(workers, ignored -> {}, () -> {});
            assertTrue(pc.start());
            pc.tick();
            assertTrue(ready.await(2, TimeUnit.SECONDS));
            advance(pc, 19);
            assertEquals(10, pc.energy());
            release.countDown();
            pc.awaitExecution();
            assertNull(pc.lastError());
            assertEquals(9.5, pc.energy());
        }
    }

    @Test
    void pausedHostLeavesSharedScreenPowerToAnActiveNeighbor() {
        var active = runtime(ctx -> () -> new Sleep(20));
        var paused = ComputerRuntime.builder(new ComputerRuntimeTest.Host() {
            @Override public boolean paused() { return true; }
            @Override public ComponentNetwork componentNetwork() { return active.network(); }
        }).architecture("test", ctx -> () -> new Sleep(20)).build();
        var panel = active.network().addNode(Visibility.NETWORK);
        Component.PowerConsumer display = caller -> assertTrue(caller.consumeEnergy(0.25));
        panel.attach(new Component<>(new ComponentType<>("screen", Map.of()), display), Visibility.NETWORK);
        try (var a = paused.createMachine("test", new UUID(0, 1));
             var b = active.createMachine("test", new UUID(0, 2))) {
            a.node().connect(panel);
            b.node().connect(panel);
            b.power().configure(10, 10, false);
            assertTrue(a.start());
            assertTrue(b.start());
            advance(b, 10);
            assertEquals(9.25, b.energy());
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
                pc.power().configure(10, 10, false);
                assertTrue(pc.start());
            }
            advance(b, 10);
            advance(a, 10);
            assertEquals(9.25, a.energy());
            assertEquals(9.5, b.energy());
            a.stop();
            advance(b, 10);
            assertEquals(8.75, b.energy());
            advance(b, 9);
            b.node().disconnect(panel);
            b.tick(); // component_removed wakes the sleeping machine.
            assertEquals(3.75, b.energy());
        }
    }

    @Test
    void checkpointCanResumeBelowTheBootThresholdIncludingWhenChargeIsZero() throws Exception {
        var runtime = runtime(ctx -> new Architecture() {
            public ExecutionResult resume() { return new Sleep(50); }
            public byte[] snapshot() { return new byte[0]; }
            public HostCall restore(byte[] image, boolean pending) { return null; }
        });
        byte[] image;
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(8, 5, false);
            assertTrue(pc.start());
            advance(pc, 9);
            assertTrue(pc.consumeEnergy(4.5));
            image = pc.snapshot();
            assertEquals(0.5, pc.energy());
        }
        try (var pc = runtime.createMachine("test", id)) {
            var live = new EnergyBuffer();
            live.configure(25, 17, false);
            pc.usePower(live);
            pc.restore(image);
            assertEquals(17, pc.energy());
            assertEquals(25, pc.maxEnergy());
        }
        try (var pc = runtime.createMachine("test", id)) {
            pc.restore(image);
            assertEquals(8, pc.maxEnergy());
            assertEquals(0.5, pc.energy());
            pc.tick();
            assertEquals(0, pc.energy());
            var empty = pc.snapshot();
            pc.stop();
            assertFalse(pc.start());
            pc.restore(empty);
            assertEquals(SLEEPING, pc.state());
            advance(pc, 10);
            assertEquals(CRASHED, pc.state());
            pc.power().charge(5);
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
        var runtime = runtime(ctx -> () -> ctx.address().getLeastSignificantBits() == 1 && ctx.uptimeTicks() == 10
                ? new ExecutionResult.Shutdown(false) : new Sleep(0));
        var panel = runtime.network().addNode(Visibility.NETWORK);
        Component.PowerConsumer display = caller -> assertTrue(caller.consumeEnergy(0.25));
        panel.attach(new Component<>(new ComponentType<>("screen", Map.of()), display), Visibility.NEIGHBORS);
        try (var a = runtime.createMachine("test", new UUID(0, 1));
             var b = runtime.createMachine("test", new UUID(0, 2))) {
            for (var pc : new Machine[]{a, b}) {
                pc.node().connect(panel);
                pc.power().configure(10, 10, false);
                assertTrue(pc.start());
            }
            advance(a, 10);
            assertEquals(STOPPED, a.state());
            advance(b, 10);
            assertEquals(4.75, a.energy());
            assertEquals(5, b.energy());
            a.power().charge(1);
            b.power().charge(5);
            assertTrue(a.start());
            assertTrue(a.consumeEnergy(4));
            advance(b, 10);
            advance(a, 10);
            assertEquals(CRASHED, a.state());
            assertEquals(4.75, b.energy());
        }
    }

    @Test
    void hostClockAlignsLateStartsWithoutReadingTheGuestClock() {
        var runtime = runtime(ctx -> () -> new Sleep(0));
        try (var pc = runtime.createMachine("test", id)) {
            pc.power().configure(20, 20, false);
            assertTrue(pc.start());
            pc.tick(119);
            assertEquals(20, pc.energy());
            pc.tick(120);
            assertEquals(15, pc.energy());
        }
    }

    @Test
    void eepromProgrammingPaysOnlyTheWriteCostDuringItsPause() throws Exception {
        var runtime = runtime(ctx -> () -> new Sleep(0));
        try (var pc = runtime.createMachine("test", id)) {
            var eeprom = runtime.network().addNode(Visibility.NETWORK);
            eeprom.attach(new Component<>(Eeprom.TYPE, new Eeprom()), Visibility.NEIGHBORS);
            pc.node().connect(eeprom);
            pc.power().configure(120, 120, false);
            assertTrue(pc.start());
            pc.node().invoke(eeprom.address(), "set", "program");
            assertEquals(70, pc.energy());
            advance(pc, 40);
            assertEquals(70, pc.energy());
            pc.node().invoke(eeprom.address(), "setData", "disk");
            advance(pc, 20);
            assertEquals(20, pc.energy());
            advance(pc, 10);
            assertEquals(15, pc.energy());
        }
    }

    @Test void linkedReservesSplitAndBalanceWithoutCreatingEnergy() {
        var graph = new ComponentNetwork();
        var left = graph.addNode(Visibility.NONE);
        var right = graph.addNode(Visibility.NONE);
        var a = left.addBuffer();
        var b = right.addBuffer();
        a.configure(10, 2, false);
        b.configure(30, 8, false);
        left.connect(right);
        assertEquals(10, a.totalStored());
        assertEquals(40, b.totalCapacity());
        assertFalse(a.consume(11));
        assertEquals(2, a.stored());
        assertTrue(a.consume(7.5));
        assertEquals(2.5, b.stored());
        assertEquals(37.5, b.charge(50));
        left.disconnect(right);
        assertEquals(10, a.totalStored());
        assertTrue(b.consume(30));
        EnergyBuffer.balance(java.util.List.of(a, b, a));
        assertEquals(2.5, a.stored());
        assertEquals(7.5, b.stored());
        left.connect(right);
        right.remove();
        assertEquals(2.5, a.totalStored());
        assertEquals(7.5, b.totalStored());
    }

    @Test void machineCanRunOffAConnectedBuffer() throws Exception {
        var runtime = runtime(ctx -> () -> new Sleep(20));
        var plug = runtime.network().addNode(Visibility.NONE);
        var supply = runtime.network().addNode(Visibility.NONE);
        var power = plug.addBuffer();
        power.configure(10, 0, false);
        supply.addBuffer().configure(100, 25, false);
        plug.connect(supply);
        try (var pc = runtime.createMachine("test", id)) {
            pc.usePower(power);
            assertEquals(25, pc.energy());
            assertEquals(110, pc.maxEnergy());
            assertTrue(pc.start());
            assertTrue(pc.consumeEnergy(8));
            assertEquals(17, power.totalStored());
            plug.disconnect(supply);
            assertFalse(pc.consumeEnergy(1));
        }
    }

    @Test void hiddenCableFollowsEnergyWithoutComponentDiscovery() {
        var graph = new ComponentNetwork();
        var cable = graph.addNode(Visibility.NONE);
        var source = graph.addNode(Visibility.NONE);
        var cell = source.addBuffer();
        cell.configure(1, 0, false);
        cable.connect(source);
        assertSame(cell, cable.networkPower());
        cable.disconnect(source);
        assertNull(cable.networkPower());
    }

    @Test void pendingInputsShareRoomAndStayUnavailableUntilCommit() {
        var graph = new ComponentNetwork();
        var left = graph.addNode(Visibility.NONE);
        var right = graph.addNode(Visibility.NONE);
        var a = left.addBuffer();
        var b = right.addBuffer();
        a.configure(1, 0.125, false);
        b.configure(1, 0, false);
        left.connect(right);
        assertEquals(13, a.reserve(13, 10));
        assertEquals(5, b.reserve(Long.MAX_VALUE, 10));
        assertFalse(b.consume(1));
        assertEquals(0.075, a.charge(5), 1e-10);
        a.finish(13, 10, false);
        b.finish(5, 10, true);
        assertEquals(0.7, b.totalStored(), 1e-10);
        assertThrows(IllegalArgumentException.class, () -> b.finish(1, 10, true));
        assertEquals(b.totalStored(), b.projected());
    }

    @Test void removingStorageDuringABatchCannotSpendItTwice() {
        var graph = new ComponentNetwork();
        var left = graph.addNode(Visibility.NONE);
        var right = graph.addNode(Visibility.NONE);
        var a = left.addBuffer();
        var b = right.addBuffer();
        a.configure(1, 0, false);
        b.configure(1, 1, false);
        left.connect(right);
        graph.batch(() -> {
            right.remove();
            assertFalse(a.consume(1));
            assertEquals(1, b.stored());
        });
    }
}
