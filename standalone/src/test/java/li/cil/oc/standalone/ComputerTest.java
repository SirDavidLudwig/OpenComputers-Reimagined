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

    @Test
    void bootsAndRunsRealLuaWithKeyboardEditingHistoryAndRecovery() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            assertTrue(pc.text().contains("OpenComputers"), pc.text());
            pc.key(true, '6', 7);
            pc.key(true, 'x', 45);
            pc.key(true, 8, 14);
            enter(pc, "*7");
            assertTrue(pc.text().contains("42"), pc.text());
            enter(pc, "error('recoverable')");
            assertTrue(pc.text().contains("recoverable"));
            enter(pc, "n = (n or 0) + 1; print('count', n)");
            pc.key(true, 0, 200);
            enter(pc, "");
            assertTrue(pc.text().contains("count 2"), pc.text());
            enter(pc, "clear");
            assertFalse(pc.text().contains("count 2"));
            enter(pc, "devices");
            assertTrue(pc.text().contains("filesystem"));
            pc.power("stop");
            assertEquals(Machine.State.STOPPED, pc.state());
            assertThrows(IllegalStateException.class, () -> pc.paste("ignored"));
            pc.power("start");
            settle(pc);
            enter(pc, "print('fresh', n == nil)");
            assertTrue(pc.text().contains("fresh true"), pc.text());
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
            assertTrue(pc.text().contains("hello"), pc.text());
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
}
