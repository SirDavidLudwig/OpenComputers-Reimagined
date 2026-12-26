package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.network.Visibility;
import org.junit.jupiter.api.Test;
import java.util.UUID;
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
}
