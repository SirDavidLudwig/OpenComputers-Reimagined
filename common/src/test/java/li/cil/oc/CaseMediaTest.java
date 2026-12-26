package li.cil.oc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CaseMediaTest {
    @TempDir Path folder;

    @Test void exclusiveSparseMediaSurviveCaseTransferAndRejectMissingOrDamagedFiles() throws Exception {
        var id = UUID.randomUUID();
        int size = 1024 * 1024;
        var path = folder.resolve(id + ".ocdisk");
        assertThrows(IOException.class, () -> new CaseMedia(folder, id, size, false));
        try (var disk = new CaseMedia(folder, id, size, true)) {
            disk.bytes.put(size - 1, (byte) 42);
            disk.save();
            assertThrows(IOException.class, () -> new CaseMedia(folder, id, size, false));
        }
        assertTrue(Files.size(path) < 2048);
        try (var disk = new CaseMedia(folder, id, size, false)) {
            assertEquals(42, disk.bytes.get(size - 1));
        }
        var damaged = new byte[]{1, 2, 3};
        Files.write(path, damaged);
        assertThrows(IOException.class, () -> new CaseMedia(folder, id, size, false));
        assertArrayEquals(damaged, Files.readAllBytes(path));
    }
}
