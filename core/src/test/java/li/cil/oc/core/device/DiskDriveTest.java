package li.cil.oc.core.device;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static org.junit.jupiter.api.Assertions.*;

class DiskDriveTest {
    private final ComponentNetwork net = new ComponentNetwork();
    private final ComponentNetwork.Node first = net.addComputer(UUID.randomUUID(), (n, a) -> true);
    private final ComponentNetwork.Node second = net.addComputer(UUID.randomUUID(), (n, a) -> true);
    private final ComponentNetwork.Node port = net.addNode(NETWORK);
    private final UUID id = UUID.randomUUID();

    @Test void exposesSeparateMediaAndDelegatesEjectionOnTheHostThread() throws Exception {
        var velocities = new java.util.ArrayList<Double>();
        var drive = new DiskDrive(port, velocities::add);
        port.connect(first);
        port.connect(second);
        var address = port.address();
        assertEquals("disk_drive", first.components().get(address));
        var info = assertInstanceOf(Component.DeviceInfo.class, first.device(address)).deviceInfo();
        assertEquals("disk", info.get("class"));
        assertEquals("Spinner 520p1", info.get("product"));
        assertTrue((boolean) first.invoke(address, "isEmpty")[0]);
        assertArrayEquals(new Object[]{null, "drive is empty"}, first.invoke(address, "media"));
        assertFalse((boolean) first.invoke(address, "eject")[0]);
        assertTrue(velocities.isEmpty());

        var disk = new FloppyDisk(BlockDevice.wrap(java.nio.ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        var files = disk.filesystem();
        drive.insert(net.addNode(id, NETWORK), new Component<>(MemoryFileSystem.TYPE, files));
        assertFalse((boolean) second.invoke(address, "isEmpty")[0]);
        assertEquals(id.toString(), second.invoke(address, "media")[0]);
        assertEquals(1, first.type(id).slotQuarters());
        assertFalse(first.type(address).methods().get("eject").direct());
        var handle = first.invoke(id, "open", "shared", "a")[0];
        assertTrue((boolean) first.invoke(id, "write", handle, "hello")[0]);
        assertEquals(1, drive.accesses());
        assertEquals(5, second.invoke(id, "size", "shared")[0]);
        assertThrows(IllegalArgumentException.class, () -> first.invoke(address, "eject", Double.NaN));
        assertTrue((boolean) first.invoke(address, "eject", 2)[0]);
        assertEquals(java.util.List.of(1.0), velocities);
        assertFalse(files.busy());
        assertFalse(second.components().containsKey(id));
        assertTrue((boolean) first.invoke(address, "isEmpty")[0]);
        drive.insert(net.addNode(id, NETWORK), FloppyDisk.readOnly(new MemoryFileSystem(4096)));
        assertTrue((boolean) second.invoke(id, "isReadOnly")[0]);
        assertNull(first.invoke(id, "open", "test", "w")[0]);
        assertTrue((boolean) second.invoke(address, "eject")[0]);
        assertEquals(java.util.List.of(1.0, 0.0), velocities);
    }

    @Test void simultaneousAppendsKeepBothWritersAndRespectFailedEjection() throws Exception {
        var drive = new DiskDrive(port, speed -> false);
        var files = new MemoryFileSystem(8192);
        drive.insert(net.addNode(id, NETWORK), new Component<>(MemoryFileSystem.TYPE, files));
        port.connect(first);
        port.connect(second);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> append(first, "a"));
            var b = workers.submit(() -> append(second, "b"));
            a.get();
            b.get();
        }
        assertFalse((boolean) first.invoke(port.address(), "eject")[0]);
        var reader = second.invoke(id, "open", "log")[0];
        var data = new String((byte[]) second.invoke(id, "read", reader, 2048)[0]);
        assertEquals(1000, data.chars().filter(ch -> ch == 'a').count());
        assertEquals(1000, data.chars().filter(ch -> ch == 'b').count());
        drive.remove();
        assertFalse(files.busy());
    }

    private boolean append(ComponentNetwork.Node pc, String value) throws Exception {
        var handle = pc.invoke(id, "open", "log", "a")[0];
        for (int i = 0; i < 1000; i++) assertEquals(true, pc.invoke(id, "write", handle, value)[0]);
        return true;
    }

    @Test void removalListenerCanInsertTheNextDisk() throws Exception {
        var drive = new DiskDrive(port, speed -> true);
        var next = UUID.randomUUID();
        var replacement = new FloppyDisk(BlockDevice.wrap(java.nio.ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        var computer = net.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("component_removed") && args[0].equals(id.toString()))
                drive.insert(net.addNode(next, NETWORK), new Component<>(MemoryFileSystem.TYPE, replacement.filesystem()));
            return true;
        });
        port.connect(computer);
        drive.insert(net.addNode(id, NETWORK), FloppyDisk.readOnly(new MemoryFileSystem(4096)));
        drive.remove();
        var handle = computer.invoke(next, "open", "test", "w")[0];
        computer.invoke(next, "write", handle, "hello");
        assertEquals(1, drive.accesses());
        drive.remove();
        assertFalse(replacement.filesystem().busy());
    }

    @Test void cuttingOneCableClosesOnlyThatComputersFiles() throws Exception {
        var files = new MemoryFileSystem(8192);
        var medium = net.addNode(id, NETWORK);
        medium.attach(new Component<>(MemoryFileSystem.TYPE, files), NETWORK);
        medium.connect(port);
        port.connect(first);
        port.connect(second);
        var writer = first.invoke(id, "open", "test", "w")[0];
        first.invoke(id, "write", writer, "abc");
        var reader = second.invoke(id, "open", "test")[0];
        assertNull(second.invoke(id, "write", writer, "oops")[0]);
        port.disconnect(first);
        port.connect(first);
        assertArrayEquals(new Object[]{null, "bad file descriptor"}, first.invoke(id, "write", writer, "!"));
        assertArrayEquals("abc".getBytes(), (byte[]) second.invoke(id, "read", reader, 5)[0]);
        second.remove();
        assertFalse(files.busy());
    }
}
