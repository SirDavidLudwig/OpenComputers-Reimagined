package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.DrivePerformance;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.network.Visibility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StorageTimingTest {
    private ExecutionContext context;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", c -> {
                context = c;
                return () -> new ExecutionResult.Sleep(0);
            }).build();
    private Machine pc = runtime.createMachine("test", UUID.randomUUID());
    private final BlockDevice media = BlockDevice.wrap(ByteBuffer.allocate(2048 * Drive.SECTOR));
    private final UUID raw = UUID.randomUUID();
    private UUID fs;
    private Drive drive;
    private Object reader, writer;

    private void format(DrivePerformance profile, int start) throws Exception {
        drive = new Drive(media, profile);
        var node = runtime.network().addNode(raw, Visibility.NETWORK);
        node.attach(new Component<>(Drive.TYPE, drive), Visibility.NEIGHBORS);
        pc.node().connect(node);
        assertTrue(pc.start());
        var volumes = new Component<>(VolumeManager.TYPE, new VolumeManager(runtime.network(), pc.node(), raw));
        fs = UUID.fromString((String) volumes.invoke("format", pc, start, 512)[0]);
        writer = pc.node().invoke(fs, "open", "file", "w")[0];
        reader = pc.node().invoke(fs, "open", "file", "r")[0];
        pc.tick();
    }

    @AfterEach void close() { pc.close(); }

    @ParameterizedTest
    @CsvSource({"1,3,2,4", "2,4,3,7", "3,6,4,10"})
    void mountedReadWriteAndSeekSpendOriginalTierBudgets(int tier, int reads, int writes, int seeks) throws Exception {
        var profiles = new DrivePerformance[]{DrivePerformance.HDD_ONE, DrivePerformance.HDD_TWO, DrivePerformance.HDD_THREE};
        format(profiles[tier - 1], 1);
        for (int i = 0; i < writes; i++) assertNotNull(context.tryInvoke(fs, "write", writer, "abc"));
        assertNull(context.tryInvoke(fs, "write", writer, "!"));
        assertEquals(3 * writes, pc.node().invoke(fs, "size", "file")[0]);
        pc.tick();
        for (int i = 0; i < reads; i++) assertArrayEquals(new byte[]{(byte) ('a' + i % 3)},
                (byte[]) context.tryInvoke(fs, "read", reader, 1)[0]);
        assertNull(context.tryInvoke(fs, "read", reader, 1));
        pc.tick();
        for (int i = 0; i < seeks; i++) assertEquals(reads, context.tryInvoke(fs, "seek", reader, "cur", 0)[0]);
        assertNull(context.tryInvoke(fs, "seek", reader, "set", 0));
        assertEquals(reads, pc.node().invoke(fs, "seek", reader, "cur", 0)[0]);
    }

    @Test
    void rawAndMountedOperationsConsumeTheSameBudget() throws Exception {
        format(DrivePerformance.HDD_ONE, 1);
        for (int i = 0; i < 15; i++) assertNotNull(context.tryInvoke(raw, "readSector", 1));
        assertNotNull(context.tryInvoke(fs, "write", writer, "abc"));
        assertNull(context.tryInvoke(raw, "readByte", 1));
        assertEquals(16, pc.driveAccesses());
        assertEquals(0, pc.floppyAccesses());
        pc.tick();
        assertNotNull(context.tryInvoke(raw, "readByte", 1));
        assertNull(context.tryInvoke(fs, "write", writer, new byte[2049]));
        assertEquals(17, pc.driveAccesses());
        assertEquals(3, pc.node().invoke(fs, "size", "file")[0]);
    }

    @Test
    void mountedAccessMovesTheRawHeadButMaintenanceAndRejectedRequestsDoNot() throws Exception {
        format(DrivePerformance.HDD_ONE, 513);
        assertEquals(0, drive.headPosition());
        assertNull(pc.node().invoke(fs, "write", writer, new byte[512 * Drive.SECTOR])[0]);
        assertEquals(0, context.pauseTicks());
        assertEquals(true, pc.node().invoke(fs, "write", writer, "abc")[0]);
        assertEquals(2, context.pauseTicks());
        pc.tick();
        pc.tick();
        drive.flush();
        assertEquals(0, context.pauseTicks());
        assertNotNull(pc.node().invoke(raw, "readByte", 1));
        assertEquals(2, context.pauseTicks());
        pc.tick();
        pc.tick();
        assertArrayEquals(new byte[]{'a'}, (byte[]) pc.node().invoke(fs, "read", reader, 1)[0]);
        assertEquals(514, drive.headPosition()); // Header and one path record precede the data.
        assertEquals(2, context.pauseTicks());
        pc.tick();
        pc.tick();
        assertNotNull(pc.node().invoke(raw, "readSector", 515));
        assertEquals(0, context.pauseTicks());
        assertNotNull(pc.node().invoke(raw, "readSector", 1));
        pc.tick();
        pc.tick();
        assertEquals(0, pc.node().invoke(fs, "seek", reader, "set", 0)[0]);
        assertEquals(514, drive.headPosition());
        assertEquals(2, context.pauseTicks());
    }

    @Test
    void largeWritesPayForAllChunksEvenWhenDeferred() throws Exception {
        format(DrivePerformance.HDD_ONE, 1);
        byte[] payload = new byte[5 * 2048];
        assertNull(context.tryInvoke(fs, "write", writer, payload));
        assertEquals(0, pc.node().invoke(fs, "size", "file")[0]);
        assertEquals(0, context.pauseTicks());
        context.beginTick(true);
        assertEquals(true, context.tryInvoke(fs, "write", writer, payload)[0]);
        assertEquals(2, context.pauseTicks());
        assertEquals(payload.length, pc.node().invoke(fs, "size", "file")[0]);
    }

    @Test
    void extendingAcrossAHolePaysForTheZeroedSectors() throws Exception {
        format(DrivePerformance.HDD_ONE, 1);
        assertEquals(10239, pc.node().invoke(fs, "seek", writer, "set", 10239)[0]);
        assertNull(context.tryInvoke(fs, "write", writer, "x"));
        assertEquals(0, pc.node().invoke(fs, "size", "file")[0]);
        assertEquals(0, context.pauseTicks());
        context.beginTick(true);
        assertEquals(true, context.tryInvoke(fs, "write", writer, "x")[0]);
        assertEquals(2, context.pauseTicks());
        assertEquals(10240, pc.node().invoke(fs, "size", "file")[0]);
    }

    @Test
    void bulkTransfersScaleWithTheComputersBudget() throws Exception {
        pc.close();
        pc = runtime.createMachine("test", UUID.randomUUID(),
                new MachineHardware(MachineHardware.Cpu.ONE, MachineHardware.Ram.K192));
        format(DrivePerformance.HDD_ONE, 1);
        context.beginTick(true);
        assertEquals(true, context.tryInvoke(fs, "write", writer, new byte[5 * 2048])[0]);
        assertEquals(4, context.pauseTicks());
    }

    @Test
    void pausedTransferSpendsEnergyOnceWhenItsResultIsCollected() throws Exception {
        format(DrivePerformance.HDD_ONE, 513);
        pc.power().configure(1, 1, false);
        var data = new byte[512];
        assertNull(context.tryInvoke(fs, "write", writer, data));
        assertEquals(2, context.pauseTicks());
        assertEquals(0.875, pc.energy());
        context.beginTick(true);
        assertArrayEquals(new Object[]{true}, context.tryInvoke(fs, "write", writer, data));
        assertEquals(0.875, pc.energy());
        assertEquals(data.length, pc.node().invoke(fs, "size", "file")[0]);
    }
}
