package li.cil.oc.world.level.storage;

import li.cil.oc.core.device.DiskFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CaseMediaTest {
    @TempDir Path folder;

    @Test void exclusiveSparseMediaSurviveCaseTransferAndRejectMissingOrDamagedFiles() throws Exception {
        var id = UUID.randomUUID();
        int size = 1024 * 1024;
        var path = folder.resolve("disks").resolve(id + ".ocdisk");
        assertThrows(IOException.class, () -> new DiskFile(folder, id, size, false));
        try (var disk = new DiskFile(folder, id, size, true)) {
            disk.bytes.put(size - 1, (byte) 42);
            disk.save();
            assertThrows(IOException.class, () -> new DiskFile(folder, id, size, false));
        }
        assertTrue(Files.isRegularFile(path.resolveSibling(id + ".lock")));
        assertFalse(Files.exists(folder.resolve(id + ".lock")));
        assertTrue(Files.size(path) < 2048);
        try (var disk = new DiskFile(folder, id, size, false)) {
            assertEquals(42, disk.bytes.get(size - 1));
        }
        var damaged = new byte[]{1, 2, 3};
        Files.write(path, damaged);
        assertThrows(IOException.class, () -> new DiskFile(folder, id, size, false));
        assertArrayEquals(damaged, Files.readAllBytes(path));
    }

    @Test void migrateLegacyDiskOnlyAfterItsLockIsReleased() throws Exception {
        var id = UUID.randomUUID();
        var path = folder.resolve(id + ".ocdisk");
        var lock = folder.resolve(id + ".lock");
        var state = Files.writeString(folder.resolve(id + ".ocstate"), "checkpoint");
        var original = new byte[512];
        original[511] = 45;
        Files.write(path, original);
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var held = channel.lock()) {
            assertThrows(IOException.class, () -> new DiskFile(folder, id, 512, false));
            assertArrayEquals(original, Files.readAllBytes(path));
        }
        assertThrows(IOException.class, () -> new DiskFile(folder, id, 512, true));
        try (var disk = new DiskFile(folder, id, 512, false)) {
            assertEquals(45, disk.bytes.get(511));
            assertFalse(Files.exists(path));
            assertFalse(Files.exists(lock));
            assertTrue(Files.isRegularFile(folder.resolve("disks").resolve(id + ".lock")));
        }
        assertArrayEquals(original, Files.readAllBytes(folder.resolve("disks").resolve(id + ".ocdisk")));
        assertEquals("checkpoint", Files.readString(state));
    }

    @Test void ambiguousDiskLocationsAreNeverOverwritten() throws Exception {
        var id = UUID.randomUUID();
        var old = Files.write(folder.resolve(id + ".ocdisk"), new byte[512]);
        var current = Files.writeString(Files.createDirectory(folder.resolve("disks")).resolve(id + ".ocdisk"), "other");
        assertThrows(IOException.class, () -> new DiskFile(folder, id, 512, false));
        assertArrayEquals(new byte[512], Files.readAllBytes(old));
        assertEquals("other", Files.readString(current));
    }

    @Test void refusesRedirectedDiskDirectory() throws Exception {
        var other = Files.createDirectory(folder.resolve("other"));
        Files.createSymbolicLink(folder.resolve("disks"), other);
        var id = UUID.randomUUID();
        assertThrows(IOException.class, () -> new DiskFile(folder, id, 512, true));
        assertFalse(Files.exists(other.resolve(id + ".ocdisk")));
    }
}
