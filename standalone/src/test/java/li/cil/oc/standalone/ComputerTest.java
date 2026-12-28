package li.cil.oc.standalone;

import li.cil.oc.core.runtime.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ComputerTest {
    @TempDir Path folder;

    private static String text(Computer pc) {
        var screen = pc.screen();
        var lines = new StringBuilder();
        for (int row = 1; row <= screen.height(); row++) lines.append(screen.line(row)).append('\n');
        return lines.toString();
    }

    private static void settle(Computer pc) {
        for (int i = 0; i < 150; i++) pc.tick();
        assertEquals(Machine.State.SLEEPING, pc.state(), pc.error());
    }

    private static void enter(Computer pc, String line) {
        pc.paste(line);
        pc.key(true, 13, 28);
        pc.key(false, 13, 28);
        settle(pc);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 12, 17})
    void pairedConsolesUseTheSelectedTransportAndWakeOnlyInRange(int distance) throws Exception {
        try (var first = Computer.open(folder);
             var second = Computer.open(folder.resolve("peer"), false, first, distance)) {
            settle(first);
            settle(second);
            if (distance != 0) {
                first.configure("3 TWO K512 K512 2 radio2 1 1 0");
                second.configure("3 TWO K512 K512 2 radio1 1 1 0");
            }
            String modem = "m=component.proxy(next(component.list('modem'))); ";
            enter(second, modem + "m.open(42); m.setWakeMessage('boot')");
            second.paste("repeat e,a,b,p,d,v=computer.pullSignal(1) until not e or e=='modem_message';print('got',d,v)");
            second.key(true, 13, 28);
            for (int i = 0; i < 10; i++) second.tick();
            enter(first, modem + "m.broadcast(42,'ping')");
            settle(second);
            assertEquals(distance <= 16, text(second).contains("got " + distance + ".0 ping"), text(second));
            second.power("stop");
            enter(first, "m.broadcast(1,'boot')");
            assertEquals(distance <= 16, second.running());
        }
    }

    @Test void corruptRelayImageSurvivesFailedStartup() throws Exception {
        var file = Files.createDirectories(folder.resolve("peer")).resolve("relay.bin");
        var broken = new byte[]{1,2,3};
        Files.write(file,broken);
        assertThrows(IOException.class, () -> {
            try (var server=ConsoleServer.start(folder,false,0,true)) { fail("Accepted truncated queue"); }
        });
        assertArrayEquals(broken,Files.readAllBytes(file));
        try (var pc=Computer.open(folder)) { assertTrue(pc.running()); }
    }

    @Test void twoWebMachinesUseAnIsolatedRelayAndCanSwitchToLinkedCards() throws Exception {
        try (var a=Computer.open(folder);
             var b=Computer.open(folder.resolve("peer"),false,a,0)) {
            b.insertRelay(a);
            settle(a);
            settle(b);
            assertTrue(a.devices().containsValue("relay"));
            assertTrue(b.devices().containsValue("relay"));
            String modem = "m=component.proxy(next(component.list('modem'))); ";
            enter(b, modem + "m.setWakeMessage('boot')");
            b.power("stop");
            enter(a, modem + "m.broadcast(1,'boot')");
            assertFalse(b.running());
            for (int i=0;i<5;i++) b.tick();
            assertTrue(b.running());
            settle(b);
            for (var pc : java.util.List.of(a,b)) pc.configure("3 TWO K512 K512 2 linked 1 1 0");
            String tunnel = "t=component.proxy(next(component.list('tunnel'))); ";
            enter(b,tunnel + "t.setWakeMessage('link')");
            b.power("stop");
            enter(a,tunnel + "t.send('link')");
            assertTrue(b.running());
        }
    }

    @Test void radioSettingsAndOpenPortsFollowTheCardThroughResumeAndHotSwap() throws Exception {
        String radio = "3 TWO K512 K512 2 radio2 1 1 0";
        try (var pc = Computer.open(folder)) {
            settle(pc);
            pc.configure(radio);
            enter(pc, "m=component.proxy(next(component.list('modem'))); m.setStrength(5.5); m.setWakeMessage('hi',true); m.open(123)");
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "print(m.isWireless(),m.getStrength(),m.isOpen(123),m.getWakeMessage())");
            assertTrue(text(pc).contains("true 5.5 true hi true"), text(pc));
            pc.configure("3 TWO K512 K512 2 1 1 1 0");
            pc.configure(radio);
            enter(pc, "print(m.getStrength(),m.isOpen(123),m.getWakeMessage())");
            assertTrue(text(pc).contains("5.5 false hi true"), text(pc));
            pc.power("stop");
            assertThrows(IllegalArgumentException.class, () -> pc.configure("2 TWO K512 K512 2 radio2 1 1 0"));
            assertEquals(radio, pc.hardware());
        }
    }

    @Test
    void bootsAndRunsRealLuaWithKeyboardEditingHistoryAndRecovery() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            assertTrue(text(pc).contains("OpenComputers"), text(pc));
            pc.key(true, '6', 7);
            pc.key(true, 'x', 45);
            pc.key(true, 8, 14);
            enter(pc, "*7");
            assertTrue(text(pc).contains("42"), text(pc));
            enter(pc, "error('recoverable')");
            assertTrue(text(pc).contains("recoverable"));
            enter(pc, "n = (n or 0) + 1; print('count', n)");
            pc.key(true, 0, 200);
            enter(pc, "");
            assertTrue(text(pc).contains("count 2"), text(pc));
            enter(pc, "clear");
            assertFalse(text(pc).contains("count 2"));
            enter(pc, "devices");
            assertTrue(text(pc).contains("filesystem"));
            pc.power("stop");
            assertEquals(Machine.State.STOPPED, pc.state());
            assertThrows(IllegalStateException.class, () -> pc.paste("ignored"));
            pc.power("start");
            settle(pc);
            enter(pc, "print('fresh', n == nil)");
            assertTrue(text(pc).contains("fresh true"), text(pc));
        }
    }

    @Test
    void resumesOpenHandlesModemAndExtraDisplay() throws Exception {
        try (var pc = Computer.open(folder)) {
            pc.addScreen(2);
            settle(pc);
            enter(pc, "f=assert(disk.open('session','w')); assert(disk.write(f,'first'))");
            enter(pc, "m=component.proxy(next(component.list('modem'))); assert(m.open(123))");
            enter(pc, "gpu.bind(screenAddress(2)); gpu.setPaletteColor(1,0xabcdef); gpu.setForeground(1,true); gpu.set(1,1,'kept')");
        }
        try (var pc = Computer.open(folder)) {
            assertEquals("kept", pc.screen(2).line(1).strip());
            assertEquals(0xabcdef, pc.screen(2).cell(1,1).foreground());
            enter(pc, "assert(disk.write(f,'second')); disk.close(f)");
            enter(pc, "print(m.isOpen(123),disk.read(assert(disk.open('session')),100))");
            assertTrue(text(pc).contains("true firstsecond"), text(pc));
        }
    }

    @Test
    void savesTheSameBootDriveAndRecoversFromAStuckProgram() throws Exception {
        String id;
        try (var pc = Computer.open(folder)) {
            settle(pc);
            id = pc.address();
            enter(pc, "local f = assert(disk.open('note','w')); disk.write(f,'hello'); disk.close(f)");
            pc.paste("while true do end");
            pc.key(true, 13, 28);
            for (int i = 0; i < 20; i++) pc.tick();
            assertEquals(Machine.State.RUNNING, pc.state());
            pc.power("restart");
            settle(pc);
            assertThrows(IOException.class, () -> Computer.open(folder));
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            assertEquals(id, pc.address());
            enter(pc, "disk.read(assert(disk.open('note')), 99)");
            assertTrue(text(pc).contains("hello"), text(pc));
        }
    }

    @Test
    void neverReplacesUnreadableStateWithAnEmptyComputer() throws Exception {
        var file = folder.resolve("computer.bin");
        byte[] broken = {2, 3, 4};
        Files.write(file, broken);
        assertThrows(IOException.class, () -> Computer.open(folder));
        assertArrayEquals(broken, Files.readAllBytes(file));
        assertThrows(IOException.class, () -> Computer.open(folder));
    }

    @Test
    void guestRebootResetsTheDisplayedUptime() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            long first = pc.uptime();
            enter(pc, "reboot");
            assertTrue(pc.uptime() <= first, "Expected uptime since guest reboot");
            assertTrue(text(pc).contains("Booted from /init.lua"));
        }
    }

    @Test
    void rejectsDamageToTheMachineIdentityAsWellAsItsDevices() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
        }
        Path file = folder.resolve("computer.bin");
        var image = Files.readAllBytes(file);
        image[8] ^= 1;
        Files.write(file, image);
        assertThrows(IOException.class, () -> {
            try (var ignored = Computer.open(folder)) {}
        });
        assertArrayEquals(image, Files.readAllBytes(file));
    }

    @Test
    void failedSaveIsReportedUntilRetryAndPreservesPreviousImage() throws Exception {
        Path file = folder.resolve("computer.bin");
        Path previous = folder.resolve("previous");
        try (var pc = Computer.open(folder)) {
            settle(pc);
            byte[] saved = Files.readAllBytes(file);
            Files.move(file, previous);
            Files.createDirectory(file);
            try {
                enter(pc, "disk.makeDirectory('saved')");
                assertTrue(pc.error().contains("save failed"));
                assertArrayEquals(saved, Files.readAllBytes(previous));
            } finally {
                Files.delete(file);
                Files.move(previous, file);
            }
            settle(pc);
            assertEquals("", pc.error());
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "ls");
            assertTrue(text(pc).contains("saved/"));
        }
    }

    @Test
    void restoresVideoPagesAndViewportAcrossAConsoleRestart() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "gpu.setViewport(60,20); gpu.allocateBuffer(1,1); gpu.allocateBuffer(12,10); gpu.freeBuffer(1)");
            enter(pc, "gpu.setActiveBuffer(2); gpu.setPaletteColor(4,0x112233); gpu.setForeground(4,true); gpu.set(1,1,'saved')");
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "local n=gpu.setActiveBuffer(0); print('active',n,gpu.freeMemory(),gpu.buffers()[1])");
            assertTrue(text(pc).contains("active 2 3880 2"),text(pc));
            enter(pc, "print('view',gpu.getViewport()); assert(gpu.bitblt(0,1,1,5,1,2))");
            assertTrue(text(pc).contains("view 60 20"),text(pc));
            assertTrue(pc.screen().line(1).startsWith("saved"));
            assertEquals(0xffff33, pc.screen().cell(1,1).foreground());
            enter(pc, "gpu.setActiveBuffer(2); local p=gpu.getPaletteColor(4); gpu.setActiveBuffer(0); print('palette',p)");
            assertTrue(text(pc).contains("palette 1122867"),text(pc));
            pc.power("restart");
            settle(pc);
            enter(pc,"print('empty',#gpu.buffers(),gpu.freeMemory())");
            assertTrue(text(pc).contains("empty 0 4000"),text(pc));
        }
    }

    @Test
    void promptNeverDrawsIntoTheSelectedVideoPage() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "gpu.allocateBuffer();gpu.setActiveBuffer(1);gpu.fill(1,1,80,25,'X')");
            enter(pc, "gpu.get(1,9)");
            assertTrue(text(pc).contains("\nX "),text(pc));
        }
    }
}
