package li.cil.oc.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DiskStoreTest {
    private static final int SIZE = 1024 * 1024;
    @TempDir Path folder;

    private Path disk() { return folder.resolve("drive.ocdisk"); }
    private Path pending() throws IOException {
        String old = Files.exists(disk()) ? Integer.toHexString(DiskStore.checksum(Files.readAllBytes(disk()))) : "new";
        return folder.resolve("drive.ocdisk.pending-" + old);
    }
    private DiskStore open() { return new DiskStore(folder, SIZE); }

    @Test
    void newDiskStartsBlankAndStoresOnlyRawBytes() throws IOException {
        var store = open();
        var bytes = store.load(null);
        assertArrayEquals(new byte[SIZE], bytes);
        var staged = pending();
        store.stage(bytes);
        store.commit();
        assertArrayEquals(bytes, Files.readAllBytes(disk()));
        assertFalse(Files.exists(staged));
        bytes[SIZE - 1] = 42;
        store.stage(bytes);
        assertEquals(0, Files.readAllBytes(disk())[SIZE - 1]);
        store.commit();
        assertArrayEquals(bytes, open().load(DiskStore.checksum(bytes)));
        assertThrows(IOException.class, () -> store.stage(new byte[SIZE - 1]));
        assertArrayEquals(bytes, Files.readAllBytes(disk()));
    }

    @Test
    void matchingMachineCheckpointDecidesWhichVersionSurvivesAnInterruption() throws IOException {
        byte[] first = new byte[SIZE];
        first[0] = 1;
        Files.write(disk(), first);
        var store = open();
        assertArrayEquals(first, store.load(null));
        byte[] next = first.clone();
        next[0] = 2;
        store.stage(next);
        var reopened = open();
        assertArrayEquals(first, reopened.load(DiskStore.checksum(first)));
        assertFalse(Files.exists(pending()));
        var staged = pending();
        reopened.stage(next);
        assertArrayEquals(next, open().load(DiskStore.checksum(next)));
        assertArrayEquals(next, Files.readAllBytes(disk()));
        assertFalse(Files.exists(staged));
    }

    @Test
    void missingOrMismatchedDiskCannotSilentlyReplaceSavedData() throws IOException {
        int expected = DiskStore.checksum(new byte[SIZE]);
        assertThrows(IOException.class, () -> open().load(expected));
        Files.write(disk(), new byte[]{1});
        assertThrows(IOException.class, () -> open().load(null));
        Files.write(disk(), new byte[SIZE + 1]);
        assertThrows(IOException.class, () -> open().load(expected));
        byte[] changed = new byte[SIZE];
        changed[30] = 1;
        Files.write(disk(), changed);
        Files.write(pending(), new byte[]{2});
        assertThrows(IOException.class, () -> open().load(expected));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(pending()));
        assertArrayEquals(changed, open().load(null));
    }

    @Test
    void interruptedFirstCommitRecoversEvenBeforeTheDiskExists() throws IOException {
        var store = open();
        byte[] image = store.load(null);
        image[123] = 8;
        store.stage(image);
        assertFalse(Files.exists(disk()));
        assertArrayEquals(image, open().load(DiskStore.checksum(image)));
        assertArrayEquals(image, Files.readAllBytes(disk()));
    }

    @Test
    void changingFilesDuringSessionDoesNotDestroyExternalOrPendingWrites() throws IOException {
        var store = open();
        var old = store.load(null);
        store.stage(old);
        store.commit();
        byte[] changed = old.clone();
        changed[0] = 10;
        Files.write(disk(), changed);
        assertThrows(IOException.class, () -> store.stage(old));
        Files.write(disk(), old);
        var next = old.clone();
        next[0] = 11;
        var staged = pending();
        store.stage(next);
        Files.write(disk(), changed);
        assertThrows(IOException.class, store::commit);
        assertThrows(IOException.class, () -> store.stage(old));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertThrows(IOException.class, () -> open().load(DiskStore.checksum(next)));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertArrayEquals(next, Files.readAllBytes(staged));
    }

    @Test
    void refusesSymbolicLinksIncludingDanglingLinks() throws IOException {
        var target = folder.resolve("other");
        Files.createSymbolicLink(disk(), target);
        assertThrows(IOException.class, () -> open().load(null));
        Files.delete(disk());
        var store = open();
        var image = store.load(null);
        byte[] other = new byte[]{1};
        Files.write(target, other);
        Files.createSymbolicLink(pending(), target);
        assertThrows(IOException.class, () -> store.stage(image));
        assertThrows(IOException.class, () -> open().load(null));
        assertArrayEquals(other, Files.readAllBytes(target));
    }

    @Test
    void laterSaveSupersedesOnlyUncommittedStages() throws IOException {
        var store = open();
        byte[] bytes = store.load(null);
        store.stage(bytes);
        store.commit();
        byte[] changed = bytes.clone();
        changed[1] = 99;
        store.stage(changed);
        store.stage(bytes);
        store.commit();
        assertFalse(Files.exists(pending()));
        assertArrayEquals(bytes, Files.readAllBytes(disk()));
        store.stage(changed);
        Files.write(pending(), bytes);
        assertThrows(IOException.class, store::commit);
        assertArrayEquals(bytes, Files.readAllBytes(disk()));
        Files.write(pending(), changed);
        store.stage(bytes);
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        store.commit();
        assertArrayEquals(bytes, Files.readAllBytes(disk()));
    }
}
