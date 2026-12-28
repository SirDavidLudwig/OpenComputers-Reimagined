package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DriveHealthTest {
    static final CallContext HOST = (name, args) -> false;
    @TempDir Path folder;

    @Test void disabledByDefaultAndQueriesDoNotWearTheDrive() throws Exception {
        var raw = new Component<>(Drive.TYPE, new Drive(4));
        raw.invoke("writeByte", HOST, 1, 4);
        raw.invoke("readSector", HOST, 1);
        var smart = (Map<?,?>) raw.invoke("getSmart", HOST)[0];
        assertEquals(false, smart.get("enabled"));
        assertEquals(100.0, raw.invoke("getHealth", HOST)[0]);
        assertEquals(smart, raw.invoke("getSmart", HOST)[0]);
    }

    private static Component<Drive> drive(DriveHealth health, ByteBuffer bytes) {
        return new Component<>(Drive.TYPE, new Drive(BlockDevice.wrap(bytes), DrivePerformance.HDD_ONE, health));
    }

    @Test void separateProbabilitiesOnlyCountSuccessfulDataTransfers() throws Exception {
        var health = new DriveHealth(() -> 0.25);
        health.configure(new DriveHealth.Settings(true, 2, 0.25, 0.5));
        var bytes = ByteBuffer.allocate(1024);
        var raw = drive(health, bytes);
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeByte", HOST, 0, 9));
        raw.invoke("writeSector", HOST, 1, "");
        raw.invoke("readByte", HOST, 1);
        raw.invoke("readSector", HOST, 2);
        assertEquals(100.0, raw.invoke("getHealth", HOST)[0]);
        raw.invoke("writeSector", HOST, 1, "data");
        assertEquals(50.0, raw.invoke("getHealth", HOST)[0]);
        assertEquals(2L, health.smart().get("reads"));
        assertEquals(1L, health.smart().get("writes"));
        raw.invoke("writeByte", HOST, 1, 4);
        assertEquals(0.0, raw.invoke("getHealth", HOST)[0]);
        assertEquals(true, ((Map<?,?>)raw.invoke("getSmart", HOST)[0]).get("failed"));
        for (String method : new String[]{"readByte","readSector","writeByte","writeSector"}) {
            var error = assertThrows(IllegalArgumentException.class, () ->
                    raw.invoke(method, HOST, 1, method.equals("writeSector") ? "lost" : 42));
            assertEquals("drive failed", error.getMessage());
        }
        assertEquals(4, bytes.get(0));
        assertEquals(2L, health.smart().get("writes"));
    }

    @Test void wearSurvivesReadOnlyActivityGroupRecoveryAndDisabling() throws Exception {
        var id = UUID.randomUUID();
        try (var disk = new DiskFile(folder,id,65536,true)) {
            disk.health().configure(new DriveHealth.Settings(true,1,1,0));
            var raw = drive(disk.health(), disk.bytes);
            raw.invoke("writeByte",HOST,1,55);
            disk.save();
            raw.invoke("readByte",HOST,1);
            DiskFile.prepare(java.util.List.of(disk));
        }
        try (var disk = new DiskFile(folder,id,65536,false)) {
            assertEquals(55, disk.bytes.get(0));
            assertTrue(disk.health().failed());
            assertEquals(1L, disk.health().smart().get("reads"));
            assertEquals(1L, disk.health().smart().get("writes"));
            assertThrows(IllegalArgumentException.class, () -> drive(disk.health(),disk.bytes).invoke("readByte",HOST,1));
        }
    }

    @Test void mountedVolumesCannotBypassFailureAndSavesNeverWear() throws Exception {
        var graph = new li.cil.oc.core.network.ComponentNetwork();
        var pc = graph.addComputer(UUID.randomUUID(), HOST);
        var raw = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        var health = new DriveHealth();
        var component = drive(health, ByteBuffer.allocate(65536));
        raw.attach(component, li.cil.oc.core.network.Visibility.NETWORK);
        pc.connect(raw);
        try (var volumes = new VolumeManager(graph, pc, raw.address())) {
            var storage = new Component<>(VolumeManager.TYPE, volumes);
            var fs = UUID.fromString((String)storage.invoke("format",HOST,1,64,"data")[0]);
            health.configure(new DriveHealth.Settings(true,2,1,1));
            var handle = pc.invoke(fs,"open","test","w")[0];
            pc.invoke(fs,"write",handle,"hello");
            pc.invoke(fs,"close",handle);
            component.device().flush();
            assertEquals(50.0,health.percent());
            var reader = pc.invoke(fs,"open","test","r")[0];
            assertArrayEquals("hello".getBytes(), (byte[])pc.invoke(fs,"read",reader,5)[0]);
            assertTrue(health.failed());
            for (var method : java.util.List.of("read","write","open","list","remove","setLabel"))
                assertEquals("drive failed",pc.invoke(fs,method,reader,3)[1]);
            assertEquals(true,pc.invoke(fs,"close",reader)[0]);
            assertEquals("drive failed", storage.invoke("format",HOST,65,64)[1]);
            assertEquals("drive failed", storage.invoke("mount",HOST,65,64)[1]);
        }
    }

    @Test void fullAndSparseImagesRetainHealthAndRejectDamage() throws Exception {
        for (boolean full : new boolean[]{false,true}) {
            String name = full + ".ocdisk";
            int checksum;
            try (var store = new DiskStore(folder,65536,name)) {
                var bytes = store.load(null);
                if (full) while (bytes.hasRemaining()) bytes.put((byte)1);
                store.health().configure(new DriveHealth.Settings(true,3,1,1));
                drive(store.health(),bytes.rewind()).invoke("readByte",HOST,1);
                checksum = store.checkpointChecksum(bytes);
                store.stage(bytes);
            }
            try (var store = new DiskStore(folder,65536,name)) {
                var image = store.load(checksum);
                assertEquals(full ? 1 : 0, image.get(0));
                assertEquals(2, store.health().smart().get("durability"));
            }
            var path = folder.resolve(name);
            var data = java.nio.file.Files.readAllBytes(path);
            data[19] ^= 1;
            java.nio.file.Files.write(path, data);
            try (var store = new DiskStore(folder,65536,name)) {
                assertThrows(java.io.IOException.class, () -> store.load(null));
            }
        }
    }
}
