package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;

import static org.junit.jupiter.api.Assertions.*;

class DriveTest {
    private static final CallContext HOST = (name, args) -> false;

    @Test
    void bufferMediaShareOnlyTheOriginalWindowAndConsumeExactlyTheRequestedBytes() {
        var bytes = ByteBuffer.allocateDirect(8).position(2).limit(6);
        var media = BlockDevice.wrap(bytes);
        assertEquals(4, media.capacity());
        var source = ByteBuffer.wrap(new byte[]{9, 42, 7, 9}, 1, 2);
        media.write(2, source);
        assertEquals(3, source.position());
        assertEquals(42, bytes.get(4));
        assertEquals(2, bytes.position());
        assertEquals(6, bytes.limit());
        bytes.clear().put(5, (byte) 77);
        var target = ByteBuffer.allocate(4).position(1).limit(3);
        media.read(2, target);
        assertEquals(3, target.position());
        assertArrayEquals(new byte[]{0, 42, 77, 0}, target.array());
        assertEquals(0, bytes.position());
        assertThrows(IndexOutOfBoundsException.class, () -> media.write(3, source.rewind()));
        assertEquals(0, source.position());
        assertThrows(IndexOutOfBoundsException.class, () -> media.read(-1, target.rewind()));
        assertEquals(0, target.position());
        assertThrows(ReadOnlyBufferException.class, () -> BlockDevice.wrap(bytes.asReadOnlyBuffer()));
    }

    @Test
    void driveSlicesTranslateAndBoundEveryTransferInAHostOwnedBuffer() throws Exception {
        var bytes = ByteBuffer.allocateDirect(1540).position(2).limit(1538);
        var drive = new Drive(bytes);
        var card = new Component<>(Drive.TYPE, drive);
        assertEquals(1536, card.invoke("getCapacity", HOST)[0]);
        var range = drive.slice(2, 1);
        assertEquals(512, range.capacity());
        range.write(511, ByteBuffer.wrap(new byte[]{42}));
        assertEquals(42, bytes.get(1025));
        assertEquals(42, card.invoke("readByte", HOST, 1024)[0]);
        card.invoke("writeSector", HOST, 2, "data");
        var target = ByteBuffer.allocate(4);
        range.read(0, target);
        assertArrayEquals(new byte[]{100, 97, 116, 97}, target.array());
        assertThrows(IndexOutOfBoundsException.class, () -> range.read(-1, target.rewind()));
        assertThrows(IndexOutOfBoundsException.class, () -> range.write(511, target.rewind()));
        assertThrows(IndexOutOfBoundsException.class, () -> range.write(Integer.MAX_VALUE, target.rewind()));
        assertEquals(0, bytes.get(1026));
        assertEquals(2, bytes.position());
        assertThrows(IllegalArgumentException.class, () -> new Drive(ByteBuffer.allocate(511)));
        assertThrows(IllegalArgumentException.class, () -> new Drive(ByteBuffer.allocate(0)));
    }

    @Test
    void customMediaReceiveOnlyTheRequestedBytesAndFlushWithoutExport() throws Exception {
        class Media implements BlockDevice {
            final ByteBuffer data = ByteBuffer.allocate(1024);
            int reads;
            @Override public int capacity() { return data.capacity(); }
            @Override public void read(int offset, ByteBuffer target) {
                reads += target.remaining();
                target.put(data.slice(offset, target.remaining()));
            }
            @Override public void write(int offset, ByteBuffer source) {
                assertEquals(1, source.remaining());
                data.put(offset, source.get());
            }
        }
        var media = new Media();
        var drive = new Drive(media);
        var card = new Component<>(Drive.TYPE, drive);
        card.invoke("writeByte", HOST, 1024, 255);
        assertEquals(255, card.invoke("readByte", HOST, 1024)[0]);
        assertEquals(1, media.reads);
        var volume = drive.slice(1, 1);
        drive.claim(1, 1, () -> volume.write(0, ByteBuffer.wrap(new byte[]{32})));
        drive.flush();
        assertEquals(32, media.data.get(0));
        assertEquals(1, media.reads);
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeByte", HOST, 1, 17));
        assertArrayEquals(media.data.array(), drive.image());
    }

    @Test
    void sectorRatesBindToTheIndividualDrive() {
        var media = BlockDevice.wrap(ByteBuffer.allocate(512));
        var fast = new Component<>(Drive.TYPE, new Drive(media, 25, 15));
        var normal = new Component<>(Drive.TYPE, new Drive(1));
        assertEquals(25, fast.type().methods().get("readSector").directLimit());
        assertEquals(15, fast.type().methods().get("writeSector").directLimit());
        assertEquals(10, normal.type().methods().get("readSector").directLimit());
        assertEquals(5, normal.type().methods().get("writeSector").directLimit());
        assertEquals(1, fast.type().slotQuarters());
        assertThrows(IllegalArgumentException.class, () -> new Drive(media, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Drive(media, 1, -1));
    }

    @Test
    void newDriveIsAllZeroAndRawOperationsUseOneBasedAddresses() throws Exception {
        var card = new Component<>(Drive.TYPE, new Drive(4));
        assertEquals("drive", card.type().name());
        assertEquals(512, card.invoke("getSectorSize", HOST)[0]);
        assertEquals(2048, card.invoke("getCapacity", HOST)[0]);
        for (int i = 1; i <= 4; i++) assertArrayEquals(new byte[512], (byte[]) card.invoke("readSector", HOST, i)[0]);
        card.invoke("writeByte", HOST, 2048, 255);
        card.invoke("writeSector", HOST, 4, new byte[]{65, 66});
        var last = (byte[]) card.invoke("readSector", HOST, 4)[0];
        assertEquals(-1, last[511]);
        last[0] = 9;
        assertEquals(65, card.invoke("readByte", HOST, 1537)[0]);
        assertEquals(255, card.invoke("readByte", HOST, 2048)[0]);
        for (int bad : new int[]{Integer.MIN_VALUE, 0, 5, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> card.invoke("writeSector", HOST, bad, "X"));
        }
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeByte", HOST, 2049, 0));
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeByte", HOST, 1, 256));
        assertEquals(0, card.invoke("readByte", HOST, 1)[0]);
    }

    @Test
    void rawImagesAreFixedLengthAndOwnedByTheDrive() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Drive(0));
        assertThrows(IllegalArgumentException.class, () -> new Drive(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new Drive(new byte[513]));
        byte[] original = new byte[512];
        original[0] = 42;
        var drive = new Drive(original);
        original[0] = 0;
        drive.image()[0] = 0;
        var card = new Component<>(Drive.TYPE, drive);
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeSector", HOST, 1, new byte[513]));
        assertEquals(42, card.invoke("readByte", HOST, 1)[0]);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1,2,30,15,80,40", "2,4,40,20,96,48", "3,8,50,25,112,56"})
    void hardDiskTiersSetPlatterAndRawCallRates(int tier, int platters, int reads, int writes,
                                              int byteReads, int byteWrites) throws Exception {
        var media = BlockDevice.wrap(ByteBuffer.allocate(2048 * Drive.SECTOR));
        var profiles = new DrivePerformance[]{DrivePerformance.HDD_ONE, DrivePerformance.HDD_TWO, DrivePerformance.HDD_THREE};
        var card = new Component<>(Drive.TYPE, new Drive(media, profiles[tier - 1]));
        var methods = card.type().methods();
        assertAll(
                () -> assertEquals(platters, card.invoke("getPlatterCount", HOST)[0]),
                () -> assertEquals(reads, methods.get("readSector").directLimit()),
                () -> assertEquals(writes, methods.get("writeSector").directLimit()),
                () -> assertEquals(byteReads, methods.get("readByte").directLimit()),
                () -> assertEquals(byteWrites, methods.get("writeByte").directLimit()));
    }

    private static final class Clock implements CallContext {
        int ticks;
        public void pause(int ticks) { this.ticks += ticks; }
        public boolean signal(String name, Object... args) { return false; }
    }

    @Test
    void byteAndSectorAccessShareOneHeadAndOnlyLongSeeksPause() throws Exception {
        var clock = new Clock();
        var drive = new Drive(BlockDevice.wrap(ByteBuffer.allocate(2048 * Drive.SECTOR)), DrivePerformance.HDD_ONE);
        var card = new Component<>(Drive.TYPE, drive);
        card.invoke("readSector", clock, 129); // Exactly 128 tracks.
        card.invoke("writeByte", clock, (1024 + 128) * Drive.SECTOR + 1, 7); // Same track, next platter.
        assertEquals(0, clock.ticks);
        card.invoke("readByte", clock, 257 * Drive.SECTOR + 1);
        assertEquals(2, clock.ticks);
        drive.claim(1, 2, () -> {});
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeSector", clock, 1, "x"));
        assertThrows(IllegalArgumentException.class, () -> card.invoke("readSector", clock, 2049));
        assertEquals(2, clock.ticks);
        card.invoke("writeSector", clock, 3, "abc");
        assertEquals(4, clock.ticks);
        card.invoke("readSector", clock, 900);
        assertEquals(6, clock.ticks);
        assertEquals(899, drive.headPosition());
        assertThrows(IllegalArgumentException.class, () -> drive.restoreHeadPosition(-1));
        assertThrows(IllegalArgumentException.class, () -> drive.restoreHeadPosition(1024));
        assertEquals(899, drive.headPosition());
        drive.restoreHeadPosition(0);
        card.invoke("readSector", clock, 1);
        assertEquals(6, clock.ticks);
    }

    @Test
    void customLatencyCanBeIndependentOfSeekDistance() throws Exception {
        var clock = new Clock();
        var media = BlockDevice.wrap(ByteBuffer.allocate(1024 * Drive.SECTOR));
        var profile = new DrivePerformance(60, 30, 128, 64, 15, 6, 1, 1, 0);
        var card = new Component<>(Drive.TYPE, new Drive(media, profile));
        card.invoke("getCapacity", clock);
        assertEquals(0, clock.ticks);
        card.invoke("readSector", clock, 1);
        assertEquals(1, clock.ticks);
        card.invoke("writeByte", clock, 1024 * Drive.SECTOR, 12);
        assertEquals(2, clock.ticks);
        assertThrows(IllegalArgumentException.class, () -> new DrivePerformance(1,1,1,1,1,0,1,0,0));
        assertThrows(IllegalArgumentException.class, () -> new DrivePerformance(1,1,1,1,1,1,0,0,0));
        assertThrows(IllegalArgumentException.class, () -> new DrivePerformance(1,1,1,1,1,1,1,0,-1));
    }
}
