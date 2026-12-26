package li.cil.oc.core.device;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class DiskStoreTest {
    private static final int SIZE = 1024 * 1024;
    @TempDir Path folder;
    private final ArrayList<DiskStore> stores = new ArrayList<>();

    @AfterEach
    void closeStores() {
        stores.forEach(DiskStore::close);
    }

    private static int checksum(byte[] image) { return DiskStore.checksum(ByteBuffer.wrap(image)); }

    private Path disk() { return folder.resolve("drive.ocdisk"); }
    private Path pending(byte[] previous) {
        String old = previous == null ? "new" : Integer.toHexString(checksum(previous));
        return folder.resolve("drive.ocdisk.pending-" + old);
    }
    private DiskStore open() {
        var store = new DiskStore(folder, SIZE);
        stores.add(store);
        return store;
    }

    @Test
    void sharedMappedWorkingCopyIsPrivateAndReleasedOnClose() throws IOException {
        var store = open();
        var buffer = store.load(null);
        assertTrue(buffer.isDirect());
        assertTrue(MemorySegment.ofBuffer(buffer).isMapped());
        assertFalse(buffer.isReadOnly());
        assertThrows(IllegalStateException.class, () -> store.load(null));
        CompletableFuture.runAsync(() -> buffer.put(SIZE - 1, (byte) 42)).join();
        int crc = DiskStore.checksum(buffer);
        buffer.position(1).limit(3);
        assertEquals(crc, DiskStore.checksum(buffer));
        store.stage(buffer);
        store.commit();
        assertEquals(1, buffer.position());
        assertEquals(3, buffer.limit());
        buffer.clear().put(SIZE - 1, (byte) 43);
        assertEquals(42, open().load(crc).get(SIZE - 1));
        store.close();
        assertThrows(IllegalStateException.class, () -> buffer.get(0));
        closeStores();
        try (var files = Files.list(folder)) {
            assertEquals(java.util.List.of(disk()), files.toList());
        }
    }

    @Test
    void closedSessionCannotPublishOrReplacePendingData() throws IOException {
        var store = open();
        var image = store.load(null);
        image.put(17, (byte) 7);
        int expected = DiskStore.checksum(image);
        store.stage(image);
        store.close();
        assertThrows(IllegalStateException.class, store::commit);
        assertThrows(IllegalStateException.class, () -> store.stage(ByteBuffer.allocate(SIZE)));
        assertFalse(Files.exists(disk()));
        assertEquals(7, open().load(expected).get(17));
    }

    @Test
    void recoveringSparseDataDoesNotLeaveSectorsFromPriorImage() throws IOException {
        var store = open();
        var image = store.load(null);
        image.put(0, (byte) 10);
        store.stage(image);
        store.commit();
        image.put(0, (byte) 0).put(SIZE - 1, (byte) 11);
        store.stage(image);
        int expected = DiskStore.checksum(image);
        image.put(0, (byte) 12);
        var recovered = open().load(expected);
        assertEquals(0, recovered.get(0));
        assertEquals(11, recovered.get(SIZE - 1));
        assertEquals(expected, DiskStore.checksum(recovered));
    }

    @Test
    void diskGrowsByWrittenSectorEvenWhenWritingTheLastByte() throws IOException {
        var store = open();
        var bytes = store.load(null);
        assertEquals(ByteBuffer.allocate(SIZE), bytes);
        var staged = pending(null);
        store.stage(bytes);
        store.commit();
        var blank = Files.readAllBytes(disk());
        assertTrue(blank.length < 512, "blank disk consumes " + blank.length + " bytes");
        assertFalse(Files.exists(staged));
        bytes.put(SIZE - 1, (byte) 42);
        store.stage(bytes);
        assertArrayEquals(blank, Files.readAllBytes(disk()));
        store.commit();
        assertEquals(blank.length + 512, Files.size(disk()));
        assertEquals(bytes, open().load(DiskStore.checksum(bytes)));
        bytes.put(0, (byte) 1);
        bytes.put(511, (byte) 2);
        store.stage(bytes);
        store.commit();
        assertEquals(blank.length + 1024, Files.size(disk()));
        assertThrows(IOException.class, () -> store.stage(ByteBuffer.wrap(new byte[SIZE - 1])));
        assertEquals(bytes, open().load(DiskStore.checksum(bytes)));
        MemorySegment.ofBuffer(bytes).fill((byte) 0);
        store.stage(bytes);
        store.commit();
        assertArrayEquals(blank, Files.readAllBytes(disk()));
    }

    @Test
    void matchingMachineCheckpointDecidesWhichVersionSurvivesAnInterruption() throws IOException {
        byte[] first = new byte[SIZE];
        first[0] = 1;
        Files.write(disk(), first);
        var store = open();
        assertEquals(ByteBuffer.wrap(first), store.load(null));
        byte[] next = first.clone();
        next[0] = 2;
        store.stage(ByteBuffer.wrap(next));
        var reopened = open();
        assertEquals(ByteBuffer.wrap(first), reopened.load(checksum(first)));
        var staged = pending(first);
        assertFalse(Files.exists(staged));
        reopened.stage(ByteBuffer.wrap(next));
        assertEquals(ByteBuffer.wrap(next), open().load(checksum(next)));
        assertFalse(Files.exists(staged));
        assertEquals(ByteBuffer.wrap(next), open().load(checksum(next)));
    }

    @Test
    void missingOrMismatchedDiskCannotSilentlyReplaceSavedData() throws IOException {
        int expected = checksum(new byte[SIZE]);
        assertThrows(IOException.class, () -> open().load(expected));
        Files.write(disk(), new byte[]{1});
        assertThrows(IOException.class, () -> open().load(null));
        Files.write(disk(), new byte[SIZE + 1]);
        assertThrows(IOException.class, () -> open().load(expected));
        byte[] changed = new byte[SIZE];
        changed[30] = 1;
        Files.write(disk(), changed);
        Files.write(pending(changed), new byte[]{2});
        assertThrows(IOException.class, () -> open().load(expected));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(pending(changed)));
        assertEquals(ByteBuffer.wrap(changed), open().load(null));
    }

    @Test
    void interruptedFirstCommitRecoversEvenBeforeTheDiskExists() throws IOException {
        var store = open();
        var image = store.load(null);
        image.put(123, (byte) 8);
        store.stage(image);
        assertFalse(Files.exists(disk()));
        assertEquals(image, open().load(DiskStore.checksum(image)));
        assertTrue(Files.size(disk()) < 1024);
        assertEquals(image, open().load(DiskStore.checksum(image)));
    }

    @Test
    void changingFilesDuringSessionDoesNotDestroyExternalOrPendingWrites() throws IOException {
        var store = open();
        var old = new byte[SIZE];
        assertEquals(ByteBuffer.wrap(old), store.load(null));
        store.stage(ByteBuffer.wrap(old));
        store.commit();
        byte[] changed = old.clone();
        changed[0] = 10;
        Files.write(disk(), changed);
        assertThrows(IOException.class, () -> store.stage(ByteBuffer.wrap(old)));
        Files.write(disk(), old);
        var next = old.clone();
        next[0] = 11;
        var staged = pending(old);
        store.stage(ByteBuffer.wrap(next));
        var candidate = Files.readAllBytes(staged);
        Files.write(disk(), changed);
        assertThrows(IOException.class, store::commit);
        assertThrows(IOException.class, () -> store.stage(ByteBuffer.wrap(old)));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertThrows(IOException.class, () -> open().load(checksum(next)));
        assertArrayEquals(changed, Files.readAllBytes(disk()));
        assertArrayEquals(candidate, Files.readAllBytes(staged));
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
        Files.createSymbolicLink(pending(null), target);
        assertThrows(IOException.class, () -> store.stage(image));
        assertThrows(IOException.class, () -> open().load(null));
        assertArrayEquals(other, Files.readAllBytes(target));
    }

    @Test
    void laterSaveSupersedesOnlyUncommittedStages() throws IOException {
        var store = open();
        var bytes = new byte[SIZE];
        assertEquals(ByteBuffer.wrap(bytes), store.load(null));
        store.stage(ByteBuffer.wrap(bytes));
        store.commit();
        var original = Files.readAllBytes(disk());
        var candidate = pending(bytes);
        byte[] changed = bytes.clone();
        changed[1] = 99;
        store.stage(ByteBuffer.wrap(changed));
        store.stage(ByteBuffer.wrap(bytes));
        store.commit();
        assertFalse(Files.exists(candidate));
        assertArrayEquals(original, Files.readAllBytes(disk()));
        store.stage(ByteBuffer.wrap(changed));
        var staged = Files.readAllBytes(candidate);
        Files.write(candidate, bytes);
        assertThrows(IOException.class, store::commit);
        assertArrayEquals(original, Files.readAllBytes(disk()));
        Files.write(candidate, staged);
        store.stage(ByteBuffer.wrap(bytes));
        assertArrayEquals(staged, Files.readAllBytes(disk()));
        store.commit();
        assertArrayEquals(original, Files.readAllBytes(disk()));
    }

    @Test
    void legacyDisksCompactLosslesslyAndDenseImagesStayBounded() throws IOException {
        byte[] logical = new byte[SIZE];
        logical[SIZE - 1] = 12;
        Files.write(disk(), logical);
        var store = open();
        assertEquals(ByteBuffer.wrap(logical), store.load(checksum(logical)));
        store.stage(ByteBuffer.wrap(logical));
        store.commit();
        assertTrue(Files.size(disk()) < 1024);
        var packed = Files.readAllBytes(disk());
        Arrays.fill(logical, (byte) 5);
        System.arraycopy(packed, 0, logical, 0, 12);
        store.stage(ByteBuffer.wrap(logical));
        store.commit();
        assertEquals(SIZE, Files.size(disk()));
        assertEquals(ByteBuffer.wrap(logical), open().load(null));
        Arrays.fill(logical, 512, 1024, (byte) 0);
        store.stage(ByteBuffer.wrap(logical));
        store.commit();
        assertTrue(Files.size(disk()) < SIZE);
        assertEquals(ByteBuffer.wrap(logical), open().load(checksum(logical)));
    }

    @Test
    void rejectsTruncatedDamagedOrExtendedPackedImagesAndPreservesTheOriginal() throws IOException {
        var store = open();
        var data = store.load(null);
        data.put(17, (byte) 13);
        store.stage(data);
        store.commit();
        byte[] image = Files.readAllBytes(disk());
        assertTrue(image.length < SIZE);
        var badHeader = image.clone();
        badHeader[0] ^= 1;
        var badContents = image.clone();
        badContents[badContents.length - 1] ^= 1;
        for (var damaged : new byte[][]{badHeader, badContents, Arrays.copyOf(image, image.length - 1),
                Arrays.copyOf(image, image.length + 1), new byte[0]}) {
            Files.write(disk(), damaged);
            assertThrows(IOException.class, () -> open().load(null));
            assertThrows(IOException.class, () -> open().load(DiskStore.checksum(data)));
            assertArrayEquals(damaged, Files.readAllBytes(disk()));
        }
    }

    @Test
    void stagesBothMediaIndependentlyBeforeTheMachineCheckpoint() throws Exception {
        try (var hdd = open(); var floppy = new DiskStore(folder, SIZE / 2, "floppy.ocdisk")) {
            var hard = hdd.load(null).put(0, (byte) 1);
            var soft = floppy.load(null).put(0, (byte) 2);
            hdd.stage(hard);
            floppy.stage(soft);
            hdd.commit();
            // Reopen after the machine file was published and only one disk made it.
            try (var resumed = new DiskStore(folder, SIZE / 2, "floppy.ocdisk")) {
                assertEquals(soft, resumed.load(DiskStore.checksum(soft)));
                assertEquals(hard, open().load(DiskStore.checksum(hard)));
            }
        }
    }
}
