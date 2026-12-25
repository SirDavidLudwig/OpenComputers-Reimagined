package li.cil.oc.standalone;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.runtime.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class DisplayHardwareTest {
    @TempDir Path folder;

    private static void boot(Computer pc, int w, int h, int depth) {
        for (int i = 0; i < 120; i++) pc.tick();
        var screen = pc.screen();
        assertEquals(Machine.State.SLEEPING, pc.state(), pc.error());
        assertEquals(w, screen.width());
        assertEquals(h, screen.height());
        assertEquals(depth, screen.depth());
        assertEquals('>', screen.cell(1, 8).codePoint());
        assertNotEquals(screen.cell(1, 8).background(), screen.cell(1, 8).foreground());
        if (depth > 1) {
            int prompt = screen.cell(1, 8).foreground();
            assertTrue(((prompt >> 8) & 255) > (prompt >> 16), "Keep the green prompt distinct on color screens");
        }
    }

    @Test
    void swapsCardsAndScreensKeepsDriveAndRemembersBothChoices() throws Exception {
        try (var pc = Computer.open(folder)) {
            boot(pc, 80, 25, 4);
            var devices = pc.devices();
            pc.paste("disk.makeDirectory('my-folder')");
            pc.key(true, 13, 28);
            for (int i = 0; i < 80; i++) pc.tick();
            pc.display(1, 3);
            boot(pc, 50, 16, 1);
            pc.display(3, 3);
            boot(pc, 160, 50, 8);
            assertThrows(IllegalArgumentException.class, () -> pc.display(2, 4));
            assertEquals(160, pc.screen().width());
            pc.power("stop");
            pc.display(3, 1);
            assertEquals(Machine.State.STOPPED, pc.state());
            assertEquals(devices, pc.devices());
        }
        try (var pc = Computer.open(folder)) {
            assertEquals(3, pc.screenTier());
            assertEquals(1, pc.gpuTier());
            boot(pc, 50, 16, 1);
            pc.paste("ls");
            pc.key(true, 13, 28);
            for (int i = 0; i < 40; i++) pc.tick();
            assertEquals("init.lua", pc.screen().line(9).strip());
            assertEquals("my-folder/", pc.screen().line(10).strip());
        }
    }

    @Test
    void legacyStockPromptIsReadableInMonochrome() throws Exception {
        try (var in = getClass().getResourceAsStream("/init-v2.lua")) {
            legacy(1, new String(in.readAllBytes(), UTF_8)
                    .replace("gpu.setBackground(0x000000)", "gpu.setBackground(0x0a1012)")
                    .replace("0x44ee88", "0x73efba"));
        }
        try (var pc = Computer.open(folder)) {
            boot(pc, 80, 25, 4);
            pc.display(1, 1);
            boot(pc, 50, 16, 1);
        }
    }

    @Test
    void v2StockConsoleGainsNumberedScreensWithoutChangingTiers() throws Exception {
        for (String newline : new String[]{"\n", "\r\n"}) {
            try (var in = getClass().getResourceAsStream("/init-v2.lua")) {
                legacy(2, new String(in.readAllBytes(), UTF_8).replace("\r\n", "\n").replace("\n", newline));
            }
            try (var pc = Computer.open(folder)) {
                boot(pc, 50, 16, 1);
                assertEquals(3, pc.gpuTier());
                pc.paste("screenAddress(1)");
                pc.key(true, 13, 28);
                for (int i = 0; i < 100; i++) pc.tick();
                assertEquals(pc.screenAddress(1).toString(), pc.screen().line(9).strip());
            }
        }
    }

    @Test
    void sameSizeEditedConsoleIsPreserved() throws Exception {
        try (var in = getClass().getResourceAsStream("/init-v2.lua")) {
            legacy(2, new String(in.readAllBytes(), UTF_8).replace("OpenComputers", "MyCustomShell"));
        }
        try (var pc = Computer.open(folder)) {
            boot(pc, 50, 16, 1);
            assertTrue(pc.screen().line(1).contains("MyCustomShell"));
        }
    }

    @Test
    void legacyCustomProgramsAreNotReplaced() throws Exception {
        legacy(1, """
                local gpu = component.proxy(next(component.list("gpu")))
                gpu.bind(next(component.list("screen")))
                gpu.setBackground(0x0a1012)
                gpu.set(1, 1, "custom")
                computer.pullSignal()
                """);
        try (var pc = Computer.open(folder)) {
            for (int i = 0; i < 100; i++) pc.tick();
            assertTrue(pc.screen().line(1).startsWith("custom"));
        }
    }

    private void legacy(int version, String script) throws Exception {
        CallContext caller = (name, args) -> false;
        var rom = new Component<>(Eeprom.TYPE, new Eeprom());
        rom.invoke("set", caller, LuaArchitecture.diskFirmware());
        var fs = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(1 << 20));
        var handle = fs.invoke("open", caller, "/init.lua", "w")[0];
        fs.invoke("write", caller, handle, script);
        fs.invoke("close", caller, handle);
        var crc = new CRC32();
        try (var out = new DataOutputStream(new CheckedOutputStream(Files.newOutputStream(folder.resolve("computer.bin")), crc))) {
            out.writeInt(0x4f435300 + version);
            out.writeLong(1);
            out.writeLong(2);
            if (version == 2) {
                out.writeByte(1);
                out.writeByte(3);
            }
            byte[] chip = rom.device().snapshot();
            out.writeInt(chip.length);
            out.write(chip);
            out.write(fs.device().snapshot());
            out.writeInt((int) crc.getValue());
        }
    }
}
