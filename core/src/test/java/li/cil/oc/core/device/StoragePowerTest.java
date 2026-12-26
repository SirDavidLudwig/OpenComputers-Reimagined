package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StoragePowerTest implements CallContext {
    private static final Object[] DENIED = {null, "not enough energy"};
    private final List<Double> charges = new ArrayList<>();
    private boolean powered = true;
    private int delay;

    @Override public boolean signal(String name, Object... args) { return false; }
    @Override public void pause(int ticks) { delay += ticks; }
    @Override public boolean consumeEnergy(double amount) {
        if (powered) charges.add(amount);
        return powered;
    }

    @Test
    void rawTransfersValidateAndProtectMountedRangesWithoutFilesystemCharges() throws Exception {
        var drive = new Drive(4);
        var raw = new Component<>(Drive.TYPE, drive);
        drive.claim(1, 1, () -> {});
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeSector", this, 1, "x"));
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("readByte", this, 0));
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeByte", this, 513, 256));
        raw.invoke("writeSector", this, 2, "");
        raw.invoke("writeSector", this, 2, "ab");
        raw.invoke("writeByte", this, 514, 42);
        assertEquals(42, raw.invoke("readByte", this, 514)[0]);
        raw.invoke("readSector", this, 2);
        drive.image();
        assertTrue(charges.isEmpty());
    }

    @Test
    void rawTransfersStillSeekAndFlushMountedReadsWithoutDevicePower() throws Exception {
        var drive = new Drive(BlockDevice.wrap(ByteBuffer.allocate(512 * Drive.SECTOR)), DrivePerformance.HDD_ONE);
        var raw = new Component<>(Drive.TYPE, drive);
        int firstByte = 200 * Drive.SECTOR + 1;
        powered = false;
        assertEquals(true, raw.invoke("writeSector", this, 201, "ab")[0]);
        assertEquals(true, raw.invoke("writeByte", this, firstByte, 42)[0]);
        int[] flushes = {0};
        drive.claim(201, 1, () -> flushes[0]++);
        assertEquals('b', ((byte[]) raw.invoke("readSector", this, 201)[0])[1]);
        assertEquals(42, raw.invoke("readByte", this, firstByte)[0]);
        assertEquals(2, flushes[0]);
        assertEquals(200, drive.headPosition());
        assertEquals(2, delay);
    }

    @Test
    void mountedFilesChargeOnlySuppliedBytesOnWriteAndReturnedBytesOnRead() throws Exception {
        var drive = new Drive(16);
        var files = MemoryFileSystem.format(drive.slice(1, 16), "disk", false);
        files.attach(drive, 1);
        drive.claim(1, 16, files::flush);
        var fs = new Component<>(MemoryFileSystem.TYPE, files);
        var writer = fs.invoke("open", this, "file", "w")[0];
        fs.invoke("seek", this, writer, "set", 1023);
        files.directCost(this, "write", new Arguments(writer, "a"), 0);
        assertNull(fs.invoke("write", this, writer, new byte[8192])[0]);
        fs.invoke("write", this, writer, "");
        assertTrue(charges.isEmpty());
        powered = false;
        assertArrayEquals(DENIED, fs.invoke("write", this, writer, "x"));
        assertEquals(0, fs.invoke("size", this, "file")[0]);
        assertEquals(0, drive.headPosition());
        powered = true;
        fs.invoke("write", this, writer, "a");
        fs.invoke("close", this, writer);
        drive.flush();
        assertEquals(List.of(0.25 / 1024), charges);
        var reader = fs.invoke("open", this, "file")[0];
        drive.restoreHeadPosition(0);
        powered = false;
        assertArrayEquals(DENIED, fs.invoke("read", this, reader, 2048));
        assertEquals(0, drive.headPosition());
        powered = true;
        var expected = new byte[1024];
        expected[1023] = 'a';
        assertArrayEquals(expected, (byte[]) fs.invoke("read", this, reader, 2048)[0]);
        assertNull(fs.invoke("read", this, reader, 1)[0]);
        assertEquals(List.of(0.25 / 1024, 0.1), charges);
    }

    @Test
    void temporaryRamAndBothKindsOfFloppyUseTheSameFilesystemRates() throws Exception {
        var disk = new FloppyDisk(BlockDevice.wrap(ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        var memory = new MemoryFileSystem(8192);
        for (var files : List.of(memory, disk.filesystem())) {
            var fs = new Component<>(MemoryFileSystem.TYPE, files);
            var writer = fs.invoke("open", this, "file", "w")[0];
            powered = false;
            assertArrayEquals(DENIED, fs.invoke("write", this, writer, "x"));
            assertEquals(0, fs.invoke("size", this, "file")[0]);
            powered = true;
            assertEquals(true, fs.invoke("write", this, writer, new byte[2048])[0]);
            fs.invoke("close", this, writer);
            var reader = fs.invoke("open", this, "file")[0];
            powered = false;
            assertArrayEquals(DENIED, fs.invoke("read", this, reader, 1));
            powered = true;
            assertEquals(2048, ((byte[]) fs.invoke("read", this, reader, 4096)[0]).length);
            fs.invoke("close", this, reader);
        }
        assertEquals(List.of(0.5, 0.2, 0.5, 0.2), charges);
        var installer = new Component<>(FloppyDisk.READ_ONLY, memory);
        var reader = installer.invoke("open", this, "file")[0];
        assertNull(installer.invoke("write", this, reader, "x")[0]);
        powered = false;
        assertArrayEquals(DENIED, installer.invoke("read", this, reader, 512));
        powered = true;
        installer.invoke("read", this, reader, 512);
        assertEquals(List.of(0.5, 0.2, 0.5, 0.2, 0.05), charges);
    }
}
