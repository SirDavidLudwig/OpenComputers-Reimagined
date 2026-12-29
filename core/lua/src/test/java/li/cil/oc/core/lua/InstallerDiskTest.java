package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InstallerDiskTest {
    @Test
    void softwareDiskContainsOnlyItsOwnFiles() throws Exception {
        var disk = OpenOS.software("demo",java.util.Map.of("bin/demo.lua",new byte[]{42}));
        CallContext caller = (n,a)->false;
        assertEquals(true,disk.invoke("exists",caller,"bin/demo.lua")[0]);
        assertEquals(false,disk.invoke("exists",caller,"init.lua")[0]);
        assertEquals("demo",disk.invoke("getLabel",caller)[0]);
        assertEquals(true,disk.invoke("isReadOnly",caller)[0]);
    }

    @Test
    void bothKindsOfFloppyIdentifyThemselvesAsRemovable() throws Exception {
        CallContext host = (name, args) -> false;
        var floppy = new FloppyDisk(BlockDevice.wrap(java.nio.ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        assertEquals(true, OpenOS.installer().invoke("isRemovable", host)[0]);
        assertEquals(true, new Component<>(MemoryFileSystem.TYPE, floppy.filesystem()).invoke("isRemovable", host)[0]);
        assertEquals(false, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)).invoke("isRemovable", host)[0]);
    }

    @Test
    void onlyGuestTransfersSignalTheCorrectDisk() throws Exception {
        var activity = new java.util.ArrayList<Boolean>();
        CallContext caller = new CallContext() {
            public boolean signal(String name, Object... args) { return false; }
            public void diskAccess(boolean floppy) { activity.add(floppy); }
        };
        var installer = OpenOS.installer();
        var handle = installer.invoke("open", caller, "init.lua", "r")[0];
        installer.invoke("read", caller, handle, 0);
        installer.invoke("write", caller, handle, "denied");
        assertTrue(activity.isEmpty());
        installer.invoke("read", caller, handle, 5);
        assertEquals(java.util.List.of(true), activity);

        var media = new FloppyDisk(BlockDevice.wrap(java.nio.ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        var data = new Component<>(MemoryFileSystem.TYPE, media.filesystem());
        data.invoke("write", caller, data.invoke("open", caller, "file", "w")[0], "a");
        data.invoke("read", caller, data.invoke("open", caller, "file", "r")[0], 1);
        media.flush();
        var drive = new Component<>(Drive.TYPE, new Drive(32));
        drive.invoke("writeByte", caller, 1, 10);
        drive.invoke("readSector", caller, 1);
        assertThrows(IllegalArgumentException.class, () -> drive.invoke("readSector", caller, 0));
        drive.device().image();
        assertEquals(java.util.List.of(true, true, true, false, false), activity);
    }

    @Test
    void oversizedHostFilesCannotProduceAPartialInstaller() {
        assertThrows(java.io.IOException.class, () ->
                OpenOS.installer(java.util.Map.of("bin/large", new byte[FloppyDisk.CAPACITY])));
    }

    @Test
    void installerFitsOnOneFloppyAndRejectsEveryMutation() throws Exception {
        var fs = OpenOS.installer();
        CallContext host = (n, a) -> false;
        var methods = fs.type().methods();
        assertEquals(15, methods.get("read").directLimit());
        assertFalse(methods.get("list").direct());
        assertEquals(Integer.MAX_VALUE, methods.get("getLabel").directLimit());
        for (String method : new String[]{"read", "seek"}) {
            var args = new li.cil.oc.core.component.Arguments(1, 2048);
            double standard = 1.0 / methods.get(method).directLimit();
            assertEquals(1.0 + standard, fs.device().directCost(method, args, standard));
        }
        assertEquals(512 * 1024, fs.invoke("spaceTotal", host)[0]);
        assertTrue((boolean) fs.invoke("exists", host, "/bin/install.lua")[0]);
        var file = fs.invoke("open", host, "/init.lua", "rb")[0];
        assertTrue(((byte[]) fs.invoke("read", host, file, 512)[0]).length > 0);
        assertEquals(true, fs.invoke("close", host, file)[0]);
        var before = fs.device().snapshot();
        assertEquals(true, fs.invoke("isReadOnly", host)[0]);
        for (Object[] request : new Object[][]{
                {"open", "/init.lua", "w"}, {"open", "new", "ab"}, {"write", 1, "x"},
                {"remove", "bin"}, {"makeDirectory", "empty"}, {"rename", "bin", "other"}, {"setLabel", "x"}}) {
            var args = java.util.Arrays.copyOfRange(request, 1, request.length);
            var result = fs.invoke((String) request[0], host, args);
            assertNull(result[0], request[0].toString());
            assertTrue(result[1].toString().contains("read-only"));
        }
        assertArrayEquals(before, fs.device().snapshot());
    }
}
