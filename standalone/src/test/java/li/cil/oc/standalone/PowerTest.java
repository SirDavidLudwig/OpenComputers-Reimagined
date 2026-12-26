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
            // Reach an idle console, then run out of power on the next ten-tick sample.
            for (int i = 0; i < 100; i++) pc.tick();
            pc.configureEnergy(0.25, 0, false);
            for (int i = 0; i < 9; i++) pc.tick();
            assertTrue(pc.running());
            pc.tick();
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
            assertFalse(pc.running(), "A cold boot requires five units");
            for (int i = 0; i < 4; i++) pc.tick();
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

    @Test
    void corruptColdPowerSettingsCannotReplaceTheSavedComputer() throws Exception {
        try (var pc = Computer.open(folder)) {
            pc.power("stop");
            pc.configureEnergy(20, 1, false);
        }
        var file = folder.resolve("computer.bin");
        byte[] image = Files.readAllBytes(file);
        int supply = 4 + 16 + 3; // Version, address, display tiers and extra screen count.
        for (int offset : new int[]{0, 8, 16, 24}) {
            byte[] corrupt = image.clone();
            var data = java.nio.ByteBuffer.wrap(corrupt);
            if (offset == 24) data.put(supply + offset, (byte) 2);
            else data.putLong(supply + offset, -1);
            var crc = new java.util.zip.CRC32();
            crc.update(corrupt, 0, corrupt.length - 4);
            data.putInt(corrupt.length - 4, (int) crc.getValue());
            Files.write(file, corrupt);
            assertThrows(IOException.class, () -> Computer.open(folder));
            assertArrayEquals(corrupt, Files.readAllBytes(file));
        }
    }
}
