package li.cil.oc.standalone;

import li.cil.oc.core.runtime.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PowerTest {
    @TempDir Path folder;

    @Test
    void rechargeWhileOffAndRestartManually() throws Exception {
        try (var pc = Computer.open(folder)) {
            assertTrue(pc.unlimited());
            pc.configureEnergy(1, 0, false);
            for (int i = 0; i < 5; i++) pc.tick();
            assertEquals(Machine.State.CRASHED, pc.state());
            assertTrue(pc.error().contains("not enough energy"));
            pc.power("start");
            assertFalse(pc.running());
            double balance = pc.energy();
            pc.configureEnergy(500, 1, true);
            pc.tick();
            pc.configureEnergy(500, 1, false);
            assertEquals(balance, pc.energy());
            pc.tick();
            assertEquals(balance + 1, pc.energy(), 1e-9);
            assertFalse(pc.running());
            pc.power("start");
            pc.tick();
            assertTrue(pc.running(), pc.error());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void checkpointsAndColdStartsPreserveSupplyAndBalance(boolean openOS) throws Exception {
        double remaining;
        try (var pc = Computer.open(folder, openOS)) {
            pc.configureEnergy(350, 0.012345, false);
            if (openOS) OpenOSTest.awaitBoot(pc);
            else for (int i = 0; i < 15; i++) pc.tick();
            remaining = pc.energy();
            assertTrue(remaining < 350 && remaining > 0);
        }
        try (var pc = Computer.open(folder, openOS)) {
            assertEquals(remaining, pc.energy());
            assertEquals(350, pc.capacity());
            assertEquals(0.012345, pc.supply());
            assertFalse(pc.unlimited());
            pc.power("stop");
            pc.configureEnergy(20, 0, false);
            pc.configureEnergy(125, 0, false);
        }
        try (var pc = Computer.open(folder, openOS)) {
            assertEquals(20, pc.energy());
            assertEquals(125, pc.capacity());
            assertEquals(0, pc.supply());
            assertFalse(pc.unlimited());
        }
    }

    @Test
    void invalidSettingsOrFailedSaveLeavePowerIntact() throws Exception {
        Path profile = folder.resolve("profile");
        try (var pc = Computer.open(profile)) {
            for (double n : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY, 1_000_001, 0.0000001}) {
                assertThrows(IllegalArgumentException.class, () -> pc.configureEnergy(n, 0, false));
                assertThrows(IllegalArgumentException.class, () -> pc.configureEnergy(1, n, false));
            }
            assertThrows(IllegalArgumentException.class, () -> pc.configureEnergy(0, 1, true));
            Path moved = Files.move(profile, folder.resolve("moved"));
            try {
                assertThrows(IOException.class, () -> pc.configureEnergy(1, 0, false));
            } finally {
                Files.move(moved, profile);
            }
            assertTrue(pc.unlimited());
            assertEquals(500, pc.capacity());
            assertEquals(500, pc.energy());
            assertEquals(1, pc.supply());
        }
    }
}
