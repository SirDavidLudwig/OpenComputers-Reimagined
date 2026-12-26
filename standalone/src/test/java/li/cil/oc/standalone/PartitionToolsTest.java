package li.cil.oc.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.zip.Adler32;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(60)
class PartitionToolsTest {
    @TempDir Path folder;

    private static void advance(Computer pc) {
        awaitPrompt(pc, null);
    }

    private static String awaitPrompt(Computer pc, String command) {
        // Stop at the prompt instead of forcing an idle VM through multiple checkpoints.
        for (int ticks = 0; ticks < 200 && pc.running(); ticks++) {
            pc.tick();
            if (ticks % 10 != 9) continue;
            String current = screen(pc);
            if (current.endsWith("/home #") &&
                    (command == null ? ticks >= 49 : current.contains("# " + command + "\n"))) break;
        }
        String output = screen(pc);
        assertEquals("", pc.error(), output);
        assertTrue(output.endsWith("/home #"), output);
        return output;
    }

    private static String screen(Computer pc) {
        var screen = pc.screen();
        var text = new StringBuilder();
        for (int row = 1; row <= screen.height(); row++) {
            text.append(screen.line(row).stripTrailing()).append('\n');
        }
        return text.toString().stripTrailing();
    }

    private static void enter(Computer pc, String command, String expected) {
        pc.paste(command);
        pc.key(true, 13, 28);
        pc.key(false, 13, 28);
        String screen = awaitPrompt(pc, command);
        int offset = screen.lastIndexOf("# " + command + "\n");
        assertTrue(offset >= 0, screen);
        String output = screen.substring(offset + command.length() + 3);
        if (expected.equals("/home #")) assertEquals(expected, output, screen);
        else assertTrue(output.contains(expected), screen);
    }

    @Test
    void validatesRangesAndKeepsSlotNumbersStable() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            enter(pc, "fdisk", "No partition table");
            enter(pc, "fdisk add 20", "fdisk init");
            enter(pc, "fdisk init", "Initialized");
            enter(pc, "fdisk add 1 1", "outside");
            enter(pc, "fdisk add 0", "positive");
            enter(pc, "fdisk add 2.5", "positive");
            enter(pc, "fdisk add 10 2039", "Added partition 1");
            enter(pc, "fdisk add 1 2049", "outside");
            enter(pc, "fdisk add 10 2035", "overlap");
            enter(pc, "fdisk add 2037", "Added partition 2");
            enter(pc, "fdisk add 1", "no free range");
            enter(pc, "fdisk init", "already");
            enter(pc, "fdisk delete 1", "--force");
            enter(pc, "fdisk list", "1  2039  10");
            enter(pc, "fdisk delete 1 --force", "Deleted");
            enter(pc, "fdisk", "2  2  2037");
            enter(pc, "fdisk add 10", "Added partition 1");
            enter(pc, "mkfs 0 -f", "partition table");
        }
    }

    @Test
    void formatsMountsAndRediscoversPartitionOnBoot() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            int filesystems = Collections.frequency(pc.devices().values(), "filesystem");
            enter(pc, "fdisk init", "Initialized");
            enter(pc, "fdisk add 128", "Added partition 1");
            enter(pc, "mkfs 1 data", "Formatted");
            assertEquals(filesystems + 1, Collections.frequency(pc.devices().values(), "filesystem"));
            enter(pc, "mount data /data", "/home #");
            enter(pc, "echo retained > /data/test", "/home #");
            enter(pc, "fdisk delete 1 --force", "mounted");
            enter(pc, "fdisk unmount 1", "Unmounted");
            assertEquals(filesystems, Collections.frequency(pc.devices().values(), "filesystem"));
            enter(pc, "mkfs 1", "-f");
            enter(pc, "fdisk mount 1", "Mounted");
            enter(pc, "fdisk unmount 1", "Unmounted");
            pc.power("restart");
            advance(pc);
            assertEquals(filesystems + 1, Collections.frequency(pc.devices().values(), "filesystem"));
            enter(pc, "mount data /data", "/home #");
            enter(pc, "cat /data/test", "retained\n");
        }
    }

    @Test
    void preservesUnknownMediaAndSupportsUnpartitionedVolumes() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            enter(pc, "echo 'require(\"component\").drive.writeSector(1,\"abc\")' > a.lua", "/home #");
            enter(pc, "lua a.lua", "/home #");
            enter(pc, "fdisk init", "unrecognized");
            enter(pc, "mkfs 0", "-f");
            enter(pc, "mkfs 1e-5000 -f", "no such partition");
            enter(pc, "echo 'print(require(\"component\").drive.readByte(1))' > a.lua", "/home #");
            enter(pc, "lua a.lua", "97\n");
            enter(pc, "mkfs 0 whole -f", "Formatted");
            enter(pc, "fdisk unmount 0", "Unmounted");
            pc.power("restart");
            advance(pc);
            enter(pc, "mount", "\"whole\"");
            enter(pc, "fdisk init", "filesystem");
        }
    }

    @Test
    void doesNotClaimAnIndependentlyMountedSlice() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            enter(pc, "fdisk init", "Initialized");
            enter(pc, "fdisk add 128", "Added partition 1");
            enter(pc, "echo 'assert(require(\"component\").storage.format(2,8))' > a.lua", "/home #");
            enter(pc, "lua a.lua", "/home #");
            enter(pc, "fdisk unmount 1", "not mounted");
            enter(pc, "fdisk delete 1 --force", "mounted");
            enter(pc, "echo 'assert(require(\"component\").storage.format(130,8))' > b.lua", "/home #");
            enter(pc, "lua b.lua", "/home #");
            enter(pc, "fdisk add 16 130", "mounted");
            enter(pc, "fdisk add 16", "Added partition 2");
            enter(pc, "fdisk", "2  138  16");
        }
    }

    @Test
    void rejectsDamagedTableWithoutReinitializingOrMounting() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            int filesystems = Collections.frequency(pc.devices().values(), "filesystem");
            enter(pc, "fdisk init", "Initialized");
            enter(pc, "fdisk add 128", "Added partition 1");
            enter(pc, "mkfs 1", "Formatted");
            enter(pc, "fdisk unmount 1", "Unmounted");
            enter(pc, "echo 'require(\"component\").drive.writeByte(101,42)' > x.lua", "/home #");
            enter(pc, "lua x.lua", "/home #");
            pc.power("restart");
            advance(pc);
            assertEquals(filesystems, Collections.frequency(pc.devices().values(), "filesystem"));
            enter(pc, "fdisk init", "corrupt");
            enter(pc, "mkfs 1 -f", "corrupt");
            enter(pc, "fdisk", "corrupt");
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "3, 5", "2048, 2", "100, 0"})
    void rejectsValidChecksumsWithUnsafeEntries(int start, int count) throws Exception {
        var image = ByteBuffer.allocate(1024 * 1024);
        image.putInt(0x4f435054).put((byte) 1).putInt(2).putInt(5).putInt(start).putInt(count);
        var checksum = new Adler32();
        checksum.update(image.array(), 0, 508);
        image.putInt(508, (int) checksum.getValue());
        var path = Files.write(folder.resolve("drive.ocdisk"), image.array());
        try (var pc = Computer.open(folder, true)) {
            advance(pc);
            enter(pc, "fdisk", "corrupt");
            enter(pc, "mkfs 1 -f", "corrupt");
        }
        assertArrayEquals(image.array(), Files.readAllBytes(path));
    }
}
