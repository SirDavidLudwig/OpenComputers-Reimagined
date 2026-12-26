package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import org.junit.jupiter.api.Test;

import static li.cil.oc.core.runtime.ExecutionBudget.Watchdog.*;
import static li.cil.oc.core.runtime.MachineHardware.Cpu.*;
import static org.junit.jupiter.api.Assertions.*;

class ExecutionBudgetTest {
    private static ExecutionBudget budget(MachineHardware.Cpu cpu) {
        return new ExecutionBudget(new MachineHardware(cpu, MachineHardware.Ram.K512),
                new ComputerConfig(1, 256, 2));
    }

    @Test
    void singleInstructionsAndBulkHooksShareOneTieredClock() {
        for (var cpu : new MachineHardware.Cpu[]{ONE, TWO, THREE, CREATIVE}) {
            var clock = budget(cpu);
            int slice = cpu.instructionsPerTick();
            assertEquals(OK, clock.charge(slice - 1));
            assertFalse(clock.takeSlice());
            assertEquals(OK, clock.charge(1));
            assertTrue(clock.takeSlice());
            assertFalse(clock.takeSlice());
            assertEquals(0.05, clock.cpuTime());
            assertEquals(TIMEOUT, clock.charge(slice));
            assertTrue(clock.takeSlice());
            assertEquals(OK, clock.charge(9 * slice));
            assertFalse(clock.expired());
            assertEquals(ABORT, clock.charge(slice));
            assertTrue(clock.expired());
        }
    }

    @Test
    void snapshotsCarryTheRemainingWorkAndOnlyARealYieldResetsTheDeadline() {
        var clock = budget(TWO);
        clock.charge(2 * TWO.instructionsPerTick());
        assertTrue(clock.takeSlice());
        var copy = budget(TWO);
        copy.restore(clock.instructions(), clock.sinceYield(), clock.debt());
        assertEquals(0.1, copy.cpuTime());
        assertTrue(copy.takeSlice());
        assertFalse(copy.takeSlice());
        assertEquals(ABORT, copy.charge(10 * TWO.instructionsPerTick()));
        clock.yielded();
        assertFalse(clock.takeSlice());
        assertEquals(0.1, clock.cpuTime());
        assertEquals(OK, clock.charge(TWO.instructionsPerTick()));
        assertEquals(TIMEOUT, clock.charge(TWO.instructionsPerTick()));
    }

    @Test
    void unevenMeteringCannotSkipTheTimeoutOrDropPartialWork() {
        var clock = budget(TWO);
        assertEquals(OK, clock.charge(2 * TWO.instructionsPerTick() - 1));
        assertTrue(clock.takeSlice());
        assertEquals(TIMEOUT, clock.charge(17));
        assertTrue(clock.takeSlice());
        assertEquals(16, clock.debt());
        assertEquals(OK, clock.charge(1));
        assertEquals(ABORT, clock.charge(10 * TWO.instructionsPerTick()));
    }

    @Test
    void invalidMeteringAndCounterImagesCannotGrantExtraWork() {
        var clock = budget(TWO);
        clock.charge(500);
        assertThrows(IllegalArgumentException.class, () -> clock.charge(-1));
        assertThrows(IllegalArgumentException.class, () -> clock.charge(0));
        assertThrows(IllegalArgumentException.class, () -> clock.restore(1, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> clock.restore(2, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> clock.restore(2, 1, -1));
        assertEquals(500, clock.debt());
        clock.restore(Long.MAX_VALUE, 0, 0);
        assertThrows(ArithmeticException.class, () -> clock.charge(1));
        assertEquals(0, clock.debt());
    }

    @Test
    void smallRefillsCannotMultiplyBulkHookOvershoot() {
        var host = new ComputerRuntimeTest.Host() {
            long now;
            @Override public long nanoTime() { return now; }
        };
        for (var cpu : new MachineHardware.Cpu[]{ONE, TWO, THREE, CREATIVE}) {
            var meter = budget(cpu);
            assertTrue(meter.beginSlice(host));
            meter.charge(cpu.instructionsPerTick());
            assertTrue(meter.takeSlice());
            for (int i = 0; i < 1000; i++) {
                host.now += 10_000;
                if (meter.beginSlice(host)) {
                    do { meter.charge(250); } while (!meter.takeSlice());
                }
            }
            int expected = cpu.instructionsPerTick() + cpu.instructionsPerSecond() / 100;
            assertEquals(expected, meter.instructions() - meter.debt());
            assertTrue(meter.debt() < 250);
        }
    }

    @Test
    void fractionalRefillsPreserveWholeHooksAndCannotCollideWithSnapshotMarkers() {
        var host = new ComputerRuntimeTest.Host() {
            long now;
            @Override public long nanoTime() { return now; }
        };
        var meter = budget(TWO);
        assertTrue(meter.beginSlice(host));
        meter.charge(50_000);
        assertTrue(meter.takeSlice());
        host.now += 1_499_000;
        assertTrue(meter.beginSlice(host));
        do { meter.charge(250); } while (!meter.takeSlice());
        assertEquals(0, meter.debt());
        host.now += 501_000;
        assertTrue(meter.beginSlice(host));
        do { meter.charge(250); } while (!meter.takeSlice());
        assertEquals(52_000, meter.instructions());
    }

    @Test
    void missingProcessorCannotSpendAnySlices() {
        var clock = budget(NONE);
        assertEquals(0, clock.cpuTime());
        assertFalse(clock.takeSlice());
        assertThrows(IllegalStateException.class, () -> clock.charge(1));
    }
}
