package li.cil.oc.standalone;

import li.cil.oc.core.runtime.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.*;

class MultiScreenTest {
    @TempDir Path folder;

    private static void settle(Computer pc) {
        for (int i = 0; i < 160; i++) pc.tick();
        assertEquals(Machine.State.SLEEPING, pc.state(), pc.error());
    }

    private static void enter(Computer pc, String line) {
        pc.paste(line);
        pc.key(true, 13, 28);
        settle(pc);
    }

    @Test
    void additionalScreensHaveIndependentBuffersAndThePromptStaysOnOne() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "x = 42");
            var first = pc.screen();
            pc.addScreen(2);
            pc.addScreen(3);
            assertEquals(8, pc.devices().size());
            assertEquals(3, pc.devices().values().stream().filter("screen"::equals).count());
            assertSame(first, pc.screen());
            enter(pc, "gpu.bind(screenAddress(2)); gpu.set(1,1,'Answer '..x)");
            enter(pc, "gpu.bind(screenAddress(3)); gpu.set(1,1,'Third')");
            assertEquals("Answer 42", pc.screen(2).line(1).strip());
            assertEquals("Third", pc.screen(3).line(1).strip());
            enter(pc, "gpu.bind(screenAddress(2)); error('back home')");
            assertTrue(first.line(12).contains("back home"), first.line(12));
            assertTrue(first.line(13).startsWith("> "), first.line(13));
            assertEquals("Answer 42", pc.screen(2).line(1).strip());
            enter(pc, "component.proxy(screenAddress(2)).turnOff()");
            assertFalse(pc.screen(2).isOn());
            assertTrue(first.isOn());
            assertTrue(pc.screen(3).isOn());
            pc.removeScreen(2);
            assertSame(first, pc.screen());
            assertEquals("Third", pc.screen(3).line(1).strip());
            assertEquals(7, pc.devices().size());
            enter(pc, "gpu.bind(screenAddress(3),false); gpu.set(1,2,'Still '..x)");
            assertEquals("Still 42", pc.screen(3).line(2).strip());
        }
    }

    @Test
    void addressesAndPerScreenTiersSurviveReopenAndGaps() throws Exception {
        UUID one, three;
        try (var pc = Computer.open(folder)) {
            settle(pc);
            one = pc.screenAddress(1);
            pc.addScreen(2);
            pc.addScreen(3);
            three = pc.screenAddress(3);
            assertNotEquals(one, three);
            pc.display(3, 1, 3);
            settle(pc);
            assertEquals(2, pc.screenTier());
            assertEquals(1, pc.screenTier(3));
            assertEquals(3, pc.gpuTier());
            pc.power("stop");
            pc.removeScreen(2);
            assertEquals(Machine.State.STOPPED, pc.state());
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            assertEquals(one, pc.screenAddress(1));
            assertEquals(three, pc.screenAddress(3));
            assertEquals(1, pc.screenTier(3));
            assertEquals(50, pc.screen(3).width());
            assertEquals(7, pc.devices().size());
            assertTrue(pc.screen(1).line(1).contains("OpenComputers"));
            assertTrue(pc.screen(3).line(1).isBlank());
        }
    }

    @Test
    void fullSetIsUsableAndInvalidSavedSlotsAreRejectedWithoutDataLoss() throws Exception {
        try (var pc = Computer.open(folder)) {
            for (int i = 2; i <= Computer.MAX_SCREENS; i++) pc.addScreen(i);
        }
        try (var pc = Computer.open(folder)) {
            settle(pc);
            enter(pc, "gpu.bind(screenAddress(" + Computer.MAX_SCREENS + ")); gpu.set(1,1,'Last')");
            assertEquals("Last", pc.screen(Computer.MAX_SCREENS).line(1).strip());
        }
        var file = folder.resolve("computer.bin");
        var bytes = Files.readAllBytes(file);
        // v3 header, UUID, primary tier, GPU tier and count precede slot/tier pairs.
        int firstSlot = Integer.BYTES + 2 * Long.BYTES + 3;
        bytes[firstSlot] = bytes[firstSlot + 2];
        var crc = new CRC32();
        crc.update(bytes, 0, bytes.length - Integer.BYTES);
        ByteBuffer.wrap(bytes).putInt(bytes.length - Integer.BYTES, (int) crc.getValue());
        Files.write(file, bytes);
        assertThrows(IOException.class, () -> Computer.open(folder));
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    @Test
    void rejectsInvalidEditsWithoutDisturbingTheComputer() throws Exception {
        try (var pc = Computer.open(folder)) {
            settle(pc);
            var first = pc.screen();
            for (int n : new int[]{-1, 0, 1, Computer.MAX_SCREENS + 1}) {
                assertThrows(IllegalArgumentException.class, () -> pc.addScreen(n));
                assertThrows(IllegalArgumentException.class, () -> pc.removeScreen(n));
            }
            assertThrows(IllegalArgumentException.class, () -> pc.display(2, 3, 1));
            assertThrows(IllegalArgumentException.class, () -> pc.removeScreen(2));
            pc.addScreen(2);
            assertThrows(IllegalArgumentException.class, () -> pc.addScreen(2));
            assertSame(first, pc.screen());
            assertEquals(2, pc.gpuTier());
            assertEquals(Machine.State.SLEEPING, pc.state());
        }
    }
}
