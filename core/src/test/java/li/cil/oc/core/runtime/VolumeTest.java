package li.cil.oc.core.runtime;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.network.Visibility;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class VolumeTest {
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", c -> () -> new ExecutionResult.Sleep(0)).build();
    private final Machine pc = runtime.createMachine("test", UUID.randomUUID());
    private final Drive disk = new Drive(12);
    private final Component<Drive> raw = new Component<>(Drive.TYPE, disk);
    private final Component<VolumeManager> manager;
    private UUID id;

    VolumeTest() {
        var node = runtime.network().addNode(Visibility.NETWORK);
        node.attach(raw, Visibility.NEIGHBORS);
        pc.node().connect(node);
        manager = new Component<>(VolumeManager.TYPE, new VolumeManager(runtime.network(), pc.node(), node.address()));
        assertTrue(pc.start());
    }

    private Object call(String method, Object... args) throws Exception {
        return manager.invoke(method,pc,args)[0];
    }

    private Object fs(String method, Object... args) throws Exception {
        return pc.node().invoke(id,method,args)[0];
    }

    @Test
    void formattedSlicesUseWholeSectorsAndSurviveRelease() throws Exception {
        raw.invoke("writeByte",pc,512,7);
        raw.invoke("writeByte",pc,6*512+1,8);
        assertNull(call("mount",2,5));
        id = UUID.fromString((String)call("format",2,5,"work"));
        assertEquals(2048,fs("spaceTotal"));
        assertEquals("work",fs("getLabel"));
        assertEquals(true,fs("makeDirectory","dir"));
        Object h = fs("open","dir/file","w");
        assertEquals(true,fs("write",h,"A"));
        assertEquals(1536,fs("spaceUsed"));
        assertNull(fs("write",h,new byte[1024]));
        assertEquals(1,fs("size","dir/file"));
        assertEquals(true,fs("write",h,new byte[512]));
        assertNull(fs("open","more","w"));
        assertNull(call("unmount",2));
        assertThrows(IllegalArgumentException.class,()->raw.invoke("writeByte",pc,513,42));
        assertThrows(IllegalArgumentException.class,()->raw.invoke("writeSector",pc,6,new byte[512]));
        assertEquals(true,fs("close",h));
        assertEquals(true,call("unmount",2));
        assertNull(pc.device(id));
        assertEquals(id.toString(),call("mount",2,5));
        assertEquals(2048,fs("spaceUsed"));
        h = fs("open","dir/file","r");
        assertArrayEquals(new byte[]{65,0},(byte[])fs("read",h,2));
        fs("close",h);
        assertEquals(true,fs("remove","dir"));
        assertEquals(0,fs("spaceUsed"));
        assertEquals(7,raw.invoke("readByte",pc,512)[0]);
        assertEquals(8,raw.invoke("readByte",pc,6*512+1)[0]);
    }

    @Test
    void invalidOverlappingAndDamagedVolumesCannotMutateNeighbors() throws Exception {
        for (int[] r : new int[][]{{0,2},{1,0},{1,-1},{1,1},{11,3},{2,Integer.MAX_VALUE},{Integer.MAX_VALUE,2}})
            assertNull(call("format",r[0],r[1]));
        assertArrayEquals(new byte[6144],disk.image());
        id = UUID.fromString((String)call("format",3,5));
        byte[] formatted = disk.image();
        assertNull(call("format",2,3,"bad",true));
        assertNull(call("format",5,3,"bad",true));
        assertArrayEquals(formatted,disk.image());
        assertEquals(true,call("unmount",3));
        assertNull(call("format",3,5));
        assertNull(call("mount",3,6));
        raw.invoke("writeByte",pc,3*512+1,88);
        byte[] broken = disk.image();
        assertNull(call("mount",3,5));
        assertNull(call("format",3,5));
        assertArrayEquals(broken,disk.image());
        assertNotEquals(id.toString(),call("format",3,5,"new",true));
    }

    @Test
    void virtualVolumesUseThePhysicalDriveSlotOnly() throws Exception {
        var service = runtime.network().addNode(Visibility.NETWORK);
        service.attach(manager, Visibility.NEIGHBORS);
        pc.node().connect(service);
        for (int i = 0; i < 12; i++) {
            var card = runtime.network().addNode(Visibility.NETWORK);
            card.attach(new Component<>(Eeprom.TYPE, new Eeprom()), Visibility.NEIGHBORS);
            pc.node().connect(card);
        }
        for (int i = 1; i < 12; i+=2) assertNotNull(call("format",i,2));
        pc.tick();
        assertEquals(Machine.State.RUNNING, pc.state(), () -> String.valueOf(pc.lastError()));
    }

    @Test
    void longNamesAndSectorGrowthCannotOverfillAFormattedVolume() throws Exception {
        id = UUID.fromString((String)call("format", 1, 5));
        var file = fs("open","short","w");
        assertEquals(true, fs("write",file,new byte[510]));
        assertEquals(true, fs("write",file,new byte[2]));
        assertEquals(1024, fs("spaceUsed"));
        fs("close",file);
        String longName = "東".repeat(200);
        assertEquals(true,fs("rename","short",longName));
        assertEquals(1536,fs("spaceUsed"));
        assertEquals(true,fs("makeDirectory","a"));
        assertEquals(false,fs("rename","a","界".repeat(200)));
        assertEquals(true,call("unmount",1));
        assertEquals(id.toString(),call("mount",1,5));
        assertEquals(512,fs("size",longName));
        assertEquals(true,fs("isDirectory","a"));
    }

    @Test
    void fractionalAddressesNeverRoundIntoAnotherSector() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeByte", pc, 1.1, 1));
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeByte", pc, 1, -0.1));
        assertThrows(IllegalArgumentException.class, () -> raw.invoke("writeSector", pc, 1.9, "oops"));
        assertThrows(IllegalArgumentException.class, () -> call("format", 1.1, 5, "bad", true));
        assertThrows(IllegalArgumentException.class, () -> call("format", 1, 5.1, "bad", true));
        assertArrayEquals(new byte[6144], disk.image());
    }

    @Test
    void closingLastHandleDoesNotPinReleasedVolumesUntilReboot() throws Exception {
        class Caller implements CallContext {
            final Set<Consumer<CallContext>> hooks = new HashSet<>();
            public void onShutdown(Consumer<CallContext> hook) { hooks.add(hook); }
            public void cancelShutdown(Consumer<CallContext> hook) { hooks.remove(hook); }
            public boolean signal(String name, Object... args) { return false; }
        }
        var caller = new Caller();
        id = UUID.fromString((String)call("format", 1, 5));
        var volume = (MemoryFileSystem) pc.device(id);
        var component = new Component<>(MemoryFileSystem.TYPE, volume);
        Object h = component.invoke("open", caller, "new", "w")[0];
        assertEquals(1, caller.hooks.size());
        component.invoke("close", caller, h);
        assertEquals(true, call("unmount", 1));
        assertTrue(caller.hooks.isEmpty());
    }

    @Test
    void failedCheckpointRecoveryReleasesEveryClaimWithoutChangingData() throws Exception {
        id = UUID.fromString((String) call("format", 2, 6));
        var h = fs("open", "file", "w");
        assertEquals(true, fs("write", h, "contents"));
        var data = (byte[]) raw.invoke("readSector", pc, 4)[0];
        assertEquals("contents", new String(data, 0, 8, java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(true, fs("close", h));
        assertNotNull(call("format", 8, 3));
        var image = disk.image();
        var checkpoint = new java.io.ByteArrayOutputStream();
        manager.device().writeMounts(new java.io.DataOutputStream(checkpoint));
        manager.device().close();
        var bad = java.util.Arrays.copyOf(checkpoint.toByteArray(), checkpoint.size() - 1);
        assertThrows(IOException.class, () -> manager.device().readMounts(
                new java.io.DataInputStream(new java.io.ByteArrayInputStream(bad))));
        assertNull(pc.device(id));
        assertArrayEquals(image, disk.image());
        assertEquals(id.toString(), call("mount", 2, 6));
        assertNotNull(call("mount", 8, 3));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void failedMediaWriteDoesNotOrphanTheRange(boolean duringFormat) throws Exception {
        class Medium implements BlockDevice {
            final BlockDevice data = BlockDevice.wrap(ByteBuffer.allocate(2048));
            boolean fail;
            public int capacity() { return data.capacity(); }
            public void read(int offset, ByteBuffer dst) { data.read(offset, dst); }
            public void write(int offset, ByteBuffer src) {
                if (fail) throw new UncheckedIOException(new IOException("offline"));
                data.write(offset, src);
            }
        }
        var device = new Medium();
        var node = runtime.network().addNode(Visibility.NETWORK);
        node.attach(new Component<>(Drive.TYPE, new Drive(device)), Visibility.NEIGHBORS);
        pc.node().connect(node);
        var service = new Component<>(VolumeManager.TYPE, new VolumeManager(runtime.network(), pc.node(), node.address()));
        if (!duringFormat) {
            id = UUID.fromString((String)service.invoke("format", pc, 1, 4)[0]);
            fs("setLabel", "dirty");
        }
        device.fail = true;
        assertThrows(UncheckedIOException.class, () -> {
            if (duringFormat) service.invoke("format", pc, 1, 4);
            else service.invoke("unmount", pc, 1);
        });
        var views = (List<?>)service.invoke("volumes", pc)[0];
        assertEquals(duringFormat ? 0 : 1, views.size());
        device.fail = false;
        if (duringFormat) {
            assertNotNull(service.invoke("format", pc, 1, 4)[0]);
        } else {
            assertThrows(IllegalArgumentException.class, () -> pc.node().invoke(node.address(), "writeByte", 1, 1));
            assertEquals(true, service.invoke("unmount", pc, 1)[0]);
            assertNull(pc.device(id));
            assertEquals(id.toString(), service.invoke("mount", pc, 1, 4)[0]);
            assertEquals("dirty", fs("getLabel"));
        }
    }
}
