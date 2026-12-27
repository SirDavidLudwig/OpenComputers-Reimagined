package li.cil.oc.standalone;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.lua.OpenOS;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.standalone.OpenOSTest.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class FloppyTest {
    @TempDir Path folder;

    @Test void unreadableExternalDiskDoesNotDisplaceTheBootMedium() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            pc.power("stop");
            pc.floppy("empty");
            pc.external("installer");
            var installer = pc.externalAddress();
            Files.write(folder.resolve("external.ocdisk"), new byte[]{1, 2, 3});
            assertThrows(IOException.class, () -> pc.external("data"));
            assertEquals(installer, pc.externalAddress());
            assertEquals("filesystem", pc.devices().get(installer));
            pc.power("start");
            awaitBoot(pc);
        }
    }

    @Test void externalDriveBootsSmallCaseAndResumesIndependentMedia() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            pc.power("stop");
            pc.floppy("empty");
            pc.configure("2 TWO K512 K512 2 0 1 1 0");
            pc.external("installer");
            assertTrue(pc.devices().containsValue("disk_drive"));
            pc.power("start");
            awaitBoot(pc);
            expect(pc, "install", "Installation complete!");
            pc.power("stop");
            pc.external("data");
            pc.power("start");
            assertFalse(awaitBoot(pc).contains("/home is temporary"));
            expect(pc, "mount Floppy /data", "/home #");
            expect(pc, "echo independent > /data/note", "/home #");
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals("data", pc.external());
            expect(pc, "cat /data/note", "independent");
            expect(pc, "echo 'print(require(\"component\").disk_drive.eject())' > /tmp/e", "/home #");
            expect(pc, "lua /tmp/e", "true");
            assertEquals("empty", pc.external());
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals("empty", pc.external());
            pc.external("data");
            for (int i = 0; i < 30; i++) pc.tick();
            expect(pc, "mount Floppy /back", "/home #");
            expect(pc, "cat /back/note", "independent");
            pc.external("disconnected");
            assertFalse(pc.devices().containsValue("disk_drive"));
        }
    }

    private int bootTicks(Computer pc, boolean floppy) {
        pc.power("restart");
        boolean cleared = false;
        for (int tick = 1; tick <= 500 && pc.running(); tick++) {
            pc.tick();
            String text = screen(pc);
            if (!text.endsWith("/home #")) cleared = true;
            else if (cleared) {
                assertEquals(floppy, text.contains("/home is temporary"), text);
                return tick;
            }
        }
        return fail(pc.error() + screen(pc));
    }

    @Test
    void tierThreeDriveBootsFasterThanTheInstallerOnTheSameComputer() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            pc.power("stop");
            pc.configure("3 THREE K1024 K1024 3 1 1 3 0");
            pc.power("start");
            awaitBoot(pc);
            int floppy = bootTicks(pc, true);
            expect(pc, "install", "Installation complete!");
            int hdd = bootTicks(pc, false);
            System.out.printf("OpenOS boot ticks, floppy %d, HDD 3 %d%n", floppy, hdd);
            assertTrue(hdd * 2 <= floppy, "floppy " + floppy + ", HDD 3 " + hdd);
        }
    }

    @Test
    void startsWithReadOnlyInstallationMediaAndAWritableTemporaryHome() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            String initial = awaitBoot(pc);
            assertTrue(initial.contains("/home is temporary") && initial.contains("Run `install`"), initial);
            assertNull(pc.diskAddress);
            expect(pc, "echo scratch > note", "/home #");
            expect(pc, "cat note", "scratch\n");
            expect(pc, "mkdir project", "/home #");
            expect(pc, "mv note project/moved", "/home #");
            expect(pc, "cat /tmp/home/project/moved", "scratch\n");
            expect(pc, "df /home", "Mounted on");
            expect(pc, "echo damage > /init.lua", "read-only");
            pc.power("restart");
            awaitBoot(pc);
            expect(pc, "cat project/moved", "file not found");
        }
    }

    @Test
    void bootedRootLivesOnTheHddAndSurvivesColdBoot() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install", "Installation complete!");
            submit(pc, "reboot");
            String boot = awaitBoot(pc);
            assertFalse(boot.contains("Run `install`"), boot);
            expect(pc, "echo persisted > /home/proof", "/home #");
            pc.power("stop");
            pc.floppy("empty");
            assertNull(pc.floppyAddress());
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals("empty", pc.floppy());
            awaitBoot(pc);
            expect(pc, "cat /home/proof", "persisted\n");
            expect(pc, "fdisk unmount 1", "root filesystem");
            expect(pc, "cat /home/proof", "persisted\n");
        }
    }

    @Test
    void removingDriveForOneInstallerBootDoesNotForgetIt() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install", "Installation complete!");
            pc.power("restart");
            assertFalse(awaitBoot(pc).contains("/home is temporary"));
            expect(pc, "echo intact > /home/proof", "/home #");
            pc.power("stop");
            pc.configure("3 TWO K512 K512 2 1 1 0 0");
            pc.power("start");
            assertTrue(awaitBoot(pc).contains("/home is temporary"));
            pc.power("stop");
            pc.configure("3 TWO K512 K512 2 1 1 1 0");
        }
        try (var pc = Computer.open(folder, true)) {
            assertFalse(awaitBoot(pc).contains("/home is temporary"));
            expect(pc, "cat /home/proof", "intact");
            pc.power("stop");
            pc.floppy("empty");
            pc.floppy("installer");
            pc.power("start");
            assertTrue(awaitBoot(pc).contains("/home is temporary"));
        }
    }

    @Test
    void blankHddNeedsBootMediaAndBadMediaCannotReplaceTheInstaller() throws Exception {
        var image = new byte[512 * 1024];
        image[image.length - 1] = 27;
        var path = Files.write(folder.resolve("floppy.ocdisk"), image);
        try (var pc = Computer.open(folder, true)) {
            var installer = pc.floppyAddress();
            assertThrows(IOException.class, () -> pc.floppy("data"));
            assertEquals(installer,pc.floppyAddress());
            assertTrue(pc.running());
            pc.power("stop");
            assertThrows(IOException.class, () -> pc.floppy("data"));
            assertEquals(installer, pc.floppyAddress());
            assertArrayEquals(image, Files.readAllBytes(path));
            pc.floppy("empty");
            pc.power("start");
            for (int i = 0; pc.running() && i < 200; i++) pc.tick();
            assertTrue(pc.error().contains("No bootable filesystem"), pc.error());
            pc.floppy("installer");
            assertEquals(installer, pc.floppyAddress());
            pc.power("start");
            awaitPrompt(pc, 400, "Run `install`");
        }
    }

    @Test
    void dataFloppySurvivesEjectionAndCannotBeReplacedDuringResume() throws Exception {
        UUID address;
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install", "Installation complete!");
            pc.power("stop");
            pc.floppy("data");
            address = pc.floppyAddress();
            pc.power("start");
            awaitBoot(pc);
            expect(pc, "mount Floppy /data", "/home #");
            expect(pc, "echo retained > /data/note", "/home #");
            pc.power("stop");
            pc.floppy("empty");
        }
        var path = folder.resolve("floppy.ocdisk");
        assertTrue(Files.size(path) < 4096);
        try (var pc = Computer.open(folder, true)) {
            assertNull(pc.floppyAddress());
            pc.power("stop");
            pc.floppy("data");
            assertEquals(address, pc.floppyAddress());
            pc.power("start");
            awaitBoot(pc);
            expect(pc, "mount Floppy /data", "/home #");
            expect(pc, "cat /data/note", "retained\n");
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals(address, pc.floppyAddress());
            expect(pc, "head /data/note", "retained\n");
        }
        var wrong = new byte[512 * 1024];
        Files.write(path, wrong);
        assertThrows(IOException.class, () -> Computer.open(folder, true));
        assertArrayEquals(wrong, Files.readAllBytes(path));
    }

    @Test
    void failedSwapRetainsEepromAndSelectedDisk() throws Exception {
        Path profile = folder.resolve("profile");
        Path backup = folder.resolve("moved");
        byte[] original;
        try (var pc = Computer.open(profile, true)) {
            pc.power("stop");
            pc.floppy("empty");
            original = Files.readAllBytes(profile.resolve("computer.bin"));
            Files.move(profile, backup);
            try {
                assertThrows(IOException.class, () -> pc.floppy("installer"));
                assertEquals("empty", pc.floppy());
            } finally {
                Files.move(backup, profile);
            }
        }
        assertArrayEquals(original, Files.readAllBytes(profile.resolve("computer.bin")));
    }

    @Test
    void resumesAnInstallationWithBothDisksAttached() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            submit(pc, "install");
            for (int i = 0; i < 2500 && !screen(pc).contains("Installing OpenOS..."); i++) pc.tick();
            for (int i = 0; i < 40; i++) pc.tick();
            assertTrue(screen(pc).contains("Installing OpenOS..."));
            assertFalse(screen(pc).contains("Installation complete!"));
        }
        try (var pc = Computer.open(folder, true)) {
            awaitPrompt(pc, 4000, "Installation complete!");
            pc.power("stop");
            pc.floppy("empty");
            pc.power("start");
            awaitPrompt(pc, 400, "OpenOS 1.8.10");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"stock", "windows", "locked", "custom", "previous", "previous-locked", "v3", "v3-locked"})
    void legacyMediaUpgradesOnlyAnUnlockedStockEeprom(String variant) throws Exception {
        CallContext host = (name, args) -> false;
        var rom = new Component<>(Eeprom.TYPE, new Eeprom());
        int version = variant.startsWith("v3") ? 3 : variant.startsWith("previous") ? 2 : 1;
        try (var stream = getClass().getResourceAsStream("/bios-v" + version + ".lua")) {
            var code = new String(stream.readAllBytes(), UTF_8).replace("\r\n", "\n");
            if (variant.equals("windows")) code = code.replace("\n", "\r\n");
            if (variant.equals("custom")) code = "error('custom firmware')";
            rom.invoke("set", host, code);
            if (variant.endsWith("locked")) rom.invoke("makeReadonly", host, rom.invoke("getChecksum", host)[0]);
        }
        var crc = new CRC32();
        var image = folder.resolve("computer.bin");
        try (var out = new DataOutputStream(new CheckedOutputStream(Files.newOutputStream(image), crc))) {
            out.writeInt(0x4f435304); // Original, powered-off OpenOS profile.
            out.writeLong(1);
            out.writeLong(2);
            out.write(new byte[]{2, 2, 0});
            byte[] firmware = rom.device().snapshot();
            out.writeInt(firmware.length);
            out.write(firmware);
            out.write(OpenOS.disk(1024 * 1024).snapshot());
            out.writeInt((int) crc.getValue());
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals("empty", pc.floppy());
            var system = pc.diskAddress;
            if (version >= 2) assertFalse(awaitBoot(pc).contains("/home is temporary"));
            if (version == 3) {
                if (!variant.endsWith("locked")) rom.invoke("set", host, LuaArchitecture.diskFirmware());
                expect(pc, "cat /dev/components/by-type/eeprom/0/checksum", (String) rom.invoke("getChecksum", host)[0]);
            }
            pc.power("stop");
            if (variant.equals("locked")) {
                assertThrows(IOException.class, () -> pc.floppy("installer"));
                assertEquals("empty", pc.floppy());
                pc.power("start");
                assertFalse(awaitBoot(pc).contains("/home is temporary"));
            } else {
                pc.floppy("installer");
                pc.power("start");
                if (variant.equals("custom")) {
                    for (int i = 0; i < 100; i++) pc.tick();
                    assertTrue(pc.error().contains("custom firmware"), pc.error());
                } else {
                    awaitPrompt(pc, 400, "/home is temporary");
                    if (version >= 2) {
                        if (!variant.endsWith("locked")) rom.invoke("set", host, LuaArchitecture.diskFirmware());
                        expect(pc, "cat /dev/components/by-type/eeprom/0/checksum", (String) rom.invoke("getChecksum", host)[0]);
                    }
                    expect(pc, "install", "Installation complete!");
                    submit(pc, "reboot");
                    var boot = awaitBoot(pc);
                    assertFalse(boot.contains("/home is temporary"), boot);
                }
            }
            assertEquals("filesystem", pc.devices().get(system));
        }
    }
}
