package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.device.DrivePerformance;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InstallerDiskTest {
    @Test
    void installerFitsOnOneFloppyAndRejectsEveryMutation() throws Exception {
        var fs = OpenOS.installer();
        CallContext host = (n, a) -> false;
        for (var name : new String[]{"read", "seek"})
            assertEquals(DrivePerformance.FLOPPY.fileReads(), fs.type().methods().get(name).directLimit());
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
