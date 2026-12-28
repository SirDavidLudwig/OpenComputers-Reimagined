package li.cil.oc.core.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RaidSaveTest {
    @TempDir Path folder;
    static final int SIZE = 64 * 1024;

    @Test void interruptionBetweenCommitsRecoversEvenInANormalDrive() throws Exception {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        try (var a = new DiskFile(folder, first, SIZE, true); var b = new DiskFile(folder, second, SIZE, true)) {
            a.bytes.put(512, (byte) 42);
            b.bytes.put(512, (byte) 19);
            DiskFile.prepare(List.of(a,b));
            a.commit();
        }
        try (var b = new DiskFile(folder, second, SIZE, false)) {
            assertEquals(19, b.bytes.get(512));
            b.bytes.put(513, (byte) 77);
            b.save();
        }
        try (var a = new DiskFile(folder, first, SIZE, false); var b = new DiskFile(folder, second, SIZE, false)) {
            assertEquals(42, a.bytes.get(512));
            assertEquals(77, b.bytes.get(513));
            assertThrows(IOException.class, () -> new DiskFile(folder, first, SIZE, false));
        }
        try (var files = Files.list(folder.resolve("disks"))) {
            assertEquals(Set.of(first+".ocdisk",second+".ocdisk", first+".lock", second+".lock"),
                    Set.copyOf(files.map(p -> p.getFileName().toString()).toList()));
        }
    }

    @Test void damagedJournalIsIsolatedToParticipatingDrives() throws Exception {
        var first = UUID.randomUUID();
        try (var a = new DiskFile(folder, first, SIZE, true)) {
            a.bytes.put(512, (byte) 7);
            DiskFile.prepare(List.of(a));
        }
        try (var journals = Files.newDirectoryStream(folder.resolve("disks"), "*.raid-commit")) {
            Files.write(journals.iterator().next(), new byte[]{0});
        }
        assertThrows(IOException.class, () -> new DiskFile(folder, first, SIZE, false));
        try (var other = new DiskFile(folder, UUID.randomUUID(), SIZE, true)) {
            assertEquals(0, other.bytes.get(512));
        }
    }

    @Test void failedStagingCannotPublishAnyDisk() throws Exception {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        try (var a = new DiskFile(folder, first, SIZE, true); var b = new DiskFile(folder, second, SIZE, true)) {
            a.bytes.put(512,(byte)5);
            Files.write(folder.resolve("disks/"+second+".ocdisk"),new byte[]{1});
            assertThrows(IOException.class, () -> DiskFile.prepare(List.of(a,b)));
        }
        try (var a = new DiskFile(folder, first, SIZE, false)) {
            assertEquals(0, a.bytes.get(512));
        }
    }
}
