package li.cil.oc.core.device;

import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RaidControllerTest {
    @TempDir Path folder;
    final ComponentNetwork graph = new ComponentNetwork();
    final ComponentNetwork.Node pc = graph.addComputer(UUID.randomUUID(), (n,a) -> false);
    final UUID controller = UUID.randomUUID();

    private RaidController connect() {
        var raid = new RaidController(graph, controller);
        pc.connect(raid.port());
        return raid;
    }

    private UUID find(String name) {
        return pc.components().entrySet().stream().filter(e -> name.equals(e.getValue())).findFirst().orElseThrow().getKey();
    }

    @Test void mixedTierMirrorKeepsTimingAndHeadGeometryAfterReorderedLoad() throws Exception {
        var small = UUID.randomUUID();
        var large = UUID.randomUUID();
        byte[] saved;
        try (var raid = connect()) {
            raid.insert(1, new DiskFile(folder, small, 1048576, true));
            raid.insert(2, new DiskFile(folder, large, 4194304, true));
            raid.create("1", List.of(1, 2));
            pc.invoke(find("drive"), "readSector", 801);
            saved = raid.snapshot();
        }
        try (var raid = connect()) {
            raid.insert(1, new DiskFile(folder, large, 4194304, false));
            raid.insert(2, new DiskFile(folder, small, 1048576, false));
            raid.restore(saved);
            var drive = (Drive)pc.device(find("drive"));
            assertEquals(800, drive.headPosition());
            assertEquals(DrivePerformance.HDD_ONE.sectorReads(), drive.performance().sectorReads());
        }
    }

    @Test void directBudgetLookupCanRacePhysicalRemoval() throws Exception {
        try (var raid = connect()) {
            for (int i = 1; i <= 2; i++) raid.insert(i, new DiskFile(folder, UUID.randomUUID(), 65536, true));
            raid.create("0", List.of(1, 2));
            var drive = (Drive)pc.device(find("drive"));
            raid.eject(1);
            raid.eject(2);
            assertTrue(drive.directCost("readByte", null, 0.1) > 0);
        }
    }

    @Test void insertingNewerMirrorInvalidatesObsoleteMounts() throws Exception {
        byte[] saved;
        var old = UUID.randomUUID();
        var current = UUID.randomUUID();
        try (var raid = connect()) {
            raid.insert(1, new DiskFile(folder, old, 65536, true));
            raid.insert(2, new DiskFile(folder, current, 65536, true));
            raid.create("1", List.of(1,2));
            pc.invoke(find("storage"), "format", 1, 127, "old");
            raid.eject(1);
            pc.invoke(find("storage"), "unmount", 1);
            pc.invoke(find("storage"), "format", 1, 127, "new", true);
        }
        try (var raid = connect()) {
            raid.insert(1, new DiskFile(folder, old, 65536, false));
            pc.invoke(find("storage"), "mount", 1, 127);
            var oldVolume = find("filesystem");
            raid.insert(2, new DiskFile(folder, current, 65536, false));
            assertFalse(pc.canReach(oldVolume));
            pc.invoke(find("storage"), "mount", 1, 127);
            assertEquals("new", pc.invoke(find("filesystem"), "getLabel")[0]);
            raid.eject(2);
            assertFalse(pc.components().containsValue("drive"), "stale mirror was promoted");
            saved = raid.snapshot();
        }
        try (var raid = connect()) {
            raid.insert(1, new DiskFile(folder, old, 65536, false));
            raid.restore(saved);
            assertEquals("offline",raid.status());
            raid.insert(2, new DiskFile(folder, current, 65536, false));
            assertEquals("degraded",raid.status());
        }
    }

    @Test void filesystemStaysLiveDuringHotSwapAndRestoresAcrossMove() throws Exception {
        UUID[] ids = new UUID[4];
        Arrays.setAll(ids, i -> UUID.randomUUID());
        UUID drive, fs;
        try (var raid = connect()) {
            for (int i=0; i<4; i++) raid.insert(i+1, new DiskFile(folder,ids[i],65536,true));
            assertEquals("unconfigured", pc.invoke(controller, "getStatus")[0]);
            pc.invoke(controller, "create", 6, Map.of(1L,1L,2L,2L,3L,3L,4L,4L));
            drive = find("drive");
            var disk = (Drive) pc.device(drive);
            double healthy = disk.directCost("readSector",null,1.0);
            var storage = find("storage");
            assertEquals(drive.toString(),pc.invoke(storage,"getDrive")[0]);
            pc.invoke(storage, "format", 1, 254, "array");
            fs = find("filesystem");
            var handle = pc.invoke(fs,"open","note","w")[0];
            raid.eject(2);
            raid.eject(3);
            assertTrue(disk.directCost("readSector",null,1.0) > healthy);
            assertEquals("degraded", pc.invoke(controller,"getStatus")[0]);
            assertTrue((boolean)pc.invoke(fs,"write",handle,"hello")[0]);
            pc.invoke(fs,"close",handle);
            assertThrows(IllegalArgumentException.class, () -> pc.invoke(drive,"writeByte",1,7));
            ids[1]=UUID.randomUUID();
            raid.insert(2,new DiskFile(folder,ids[1],65536,true));
            pc.invoke(controller,"rebuild",2);
            raid.power().configure(500,0,false);
            raid.tick();
            assertEquals(0.0,pc.invoke(controller,"getRebuildProgress")[0]);
            raid.power().charge(500);
            raid.tick();
            assertTrue((double)pc.invoke(controller,"getRebuildProgress")[0]>0);
            assertTrue(raid.power().stored()<500);
        }
        assertTrue(pc.components().isEmpty());
        try (var raid = connect()) {
            for (int i : new int[]{3,1,0}) raid.insert(5-i, new DiskFile(folder,ids[i],65536,false));
            assertEquals("rebuilding",pc.invoke(controller,"getStatus")[0]);
            for (int i=0; i<500; i++) raid.tick();
            assertEquals("degraded",raid.status());
            assertEquals(drive,find("drive"));
            pc.invoke(find("storage"),"mount",1,254);
            assertEquals(fs, find("filesystem"));
            var handle = pc.invoke(fs,"open","note","r")[0];
            assertArrayEquals("hello".getBytes(), (byte[])pc.invoke(fs,"read",handle,5)[0]);
            raid.eject(5);
            raid.eject(2);
            assertEquals("offline",raid.status());
            assertFalse(pc.components().containsValue("drive"));
        }
    }

    @Test void physicalWearDegradesAndRebuildsAndNeverResurrectsFailedMembers() throws Exception {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        try (var raid = connect()) {
            var disk = new DiskFile(folder,first,65536,true);
            disk.health().configure(new DriveHealth.Settings(true,1,0,1));
            raid.insert(1,disk);
            raid.insert(2,new DiskFile(folder,second,65536,true));
            raid.create("1",List.of(1,2));
            pc.invoke(find("drive"),"writeByte",1,17);
            assertEquals("degraded",raid.status());
            assertEquals("failed",raid.disks().getFirst().get("status"));
            assertEquals(1L,((Map<?,?>)pc.invoke(controller,"getSmart",1)[0]).get("writes"));
            assertEquals(17,pc.invoke(find("drive"),"readByte",1)[0]);
            assertThrows(IllegalArgumentException.class, () -> raid.rebuild(1,0));
        }
        try (var raid = connect()) {
            raid.insert(1,new DiskFile(folder,first,65536,false));
            raid.insert(2,new DiskFile(folder,second,65536,false));
            assertEquals("degraded",raid.status());
            raid.eject(1);
            var replacement = new DiskFile(folder,UUID.randomUUID(),65536,true);
            replacement.health().configure(new DriveHealth.Settings(true,200,0,1));
            raid.insert(1,replacement);
            raid.rebuild(1,0);
            for (int i=0; i<20; i++) raid.tick();
            assertEquals("online",raid.status());
            assertEquals(127L,replacement.health().smart().get("writes"));
            raid.scrub();
            for (int i=0; i<20; i++) raid.tick();
            assertEquals(127L,replacement.health().smart().get("reads"));
            assertEquals(17,pc.invoke(find("drive"),"readByte",1)[0]);
        }
    }

    @Test void failedStripeDisconnectsWithoutCorruptingSave() throws Exception {
        try (var raid = connect()) {
            var first = new DiskFile(folder,UUID.randomUUID(),65536,true);
            first.health().configure(new DriveHealth.Settings(true,1,1,0));
            raid.insert(1,first);
            raid.insert(2,new DiskFile(folder,UUID.randomUUID(),65536,true));
            raid.create("0",List.of(1,2));
            pc.invoke(find("drive"),"readSector",1);
            assertEquals("offline",raid.status());
            raid.tick();
            assertFalse(pc.components().containsValue("drive"));
            assertTrue(pc.components().containsValue("raid"));
            raid.save();
        }
    }

    @Test void preinstalledSpareCannotHideTheFailureOfTheReplacedDisk() throws Exception {
        var id = UUID.randomUUID();
        try (var raid = connect()) {
            var original = new DiskFile(folder,id,65536,true);
            original.health().configure(new DriveHealth.Settings(true,1,1,0));
            raid.insert(1,original);
            for (int i=2; i<=3; i++) raid.insert(i,new DiskFile(folder,UUID.randomUUID(),65536,true));
            raid.create("1",List.of(1,2));
            pc.invoke(find("drive"), "readByte", 1);
            raid.rebuild(3,0);
            raid.eject(1);
            try (var failed = new DiskFile(folder,id,65536,false)) {
                assertTrue(failed.health().failed(), "Removing replaced media reset its durability");
            }
        }
    }

    @Test void managedMirrorFinishesLastWriteAndKeepsServingTheSurvivor() throws Exception {
        try (var raid = connect()) {
            var first = new DiskFile(folder,UUID.randomUUID(),65536,true);
            first.health().configure(new DriveHealth.Settings(true,1,0,1));
            raid.insert(1,first);
            raid.insert(2,new DiskFile(folder,UUID.randomUUID(),65536,true));
            raid.create("1",List.of(1,2));
            pc.invoke(find("storage"),"format",1,127,"mirror");
            var fs = find("filesystem");
            var writer = pc.invoke(fs,"open","note","w")[0];
            assertEquals(true,pc.invoke(fs,"write",writer,"hello")[0]);
            pc.invoke(fs,"close",writer);
            assertEquals("degraded",raid.status());
            raid.save();
            assertEquals(true, pc.invoke(find("storage"),"unmount",1)[0]);
            assertEquals(fs.toString(),pc.invoke(find("storage"),"mount",1,127)[0]);
            var reader = pc.invoke(fs,"open","note","r")[0];
            assertArrayEquals("hello".getBytes(), (byte[])pc.invoke(fs,"read",reader,5)[0]);
        }
    }
}
