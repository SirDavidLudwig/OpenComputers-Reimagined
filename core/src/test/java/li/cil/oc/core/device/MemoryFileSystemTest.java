package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryFileSystemTest {
    private final Component<MemoryFileSystem> fs = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048));
    private final CallContext caller = (name, args) -> true;

    private Object call(String method, Object... args) throws Exception {
        return fs.invoke(method, caller, args)[0];
    }

    @Test
    void diskMetadataSurvivesSnapshotsAndOldUnlabelledImagesStillOpen() throws Exception {
        var old = fs.device().snapshot();
        assertNull(call("getLabel"));
        assertEquals("OpenOS", call("setLabel", "OpenOS"));
        assertThrows(IllegalArgumentException.class, () -> call("setLabel", "x".repeat(33)));
        var copy = new Component<>(MemoryFileSystem.TYPE, MemoryFileSystem.restore(2048, fs.device().snapshot()));
        assertEquals("OpenOS", copy.invoke("getLabel", caller)[0]);
        assertEquals(0, copy.invoke("lastModified", caller, "/")[0]);
        assertNull(copy.invoke("setLabel", caller)[0]);
        assertArrayEquals(old, copy.device().snapshot());
        assertArrayEquals(old, MemoryFileSystem.restore(2048, old).snapshot());
    }

    @Test
    void handlesArePrivateAndBinarySafeAndDoNotSurviveClose() throws Exception {
        var writer = call("open", "/file", "wb");
        assertNotNull(writer);
        assertNull(fs.invoke("write", (name, values) -> false, writer, "mistake")[0]);
        assertEquals(true, call("write", writer, new byte[]{-1, 0, 2}));
        assertEquals(4, call("seek", writer, "end", 1));
        assertEquals(true, call("write", writer, "é"));
        assertEquals(true, call("close", writer));
        assertNull(call("write", writer, "x"));
        var append = call("open", "file", "a");
        assertEquals(true, call("write", append, "!"));
        var reader = call("open", "./file");
        assertNull(call("write", reader, "bad"));
        assertArrayEquals(new byte[]{-1, 0, 2, 0}, (byte[]) call("read", reader, 4));
        assertNull(call("seek", reader, "cur", -5));
        assertArrayEquals("é!".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                (byte[]) call("read", reader, Double.POSITIVE_INFINITY));
        assertNull(call("read", reader, 1));
    }

    @Test
    void failedAllocationsLeaveFilesAndDirectoryTreesUnchanged() throws Exception {
        assertEquals(2048, call("spaceTotal"));
        assertEquals(true, call("makeDirectory", "/a/b"));
        var handle = call("open", "a/b/file", "w");
        assertEquals(true, call("write", handle, new byte[512]));
        assertEquals(2048, call("spaceUsed"));
        assertNull(call("write", handle, "x"));
        assertEquals(512, call("size", "/a/b/file"));
        assertNull(call("open", "new", "w"));
        assertEquals(false, call("exists", "new"));
        assertEquals(false, call("makeDirectory", "c/d"));
        assertEquals(false, call("exists", "c"));
        assertEquals(false, call("rename", "a", "a/b/c"));
        assertEquals(false, call("remove", "/"));
        assertEquals(true, call("rename", "/a", "/c"));
        assertEquals(List.of("b/"), call("list", "/c"));
        assertEquals(true, call("exists", "/c/./b/../b/file"));
        assertEquals(false, call("remove", "c"));
        call("close", handle);
        assertEquals(true, call("remove", "c"));
        assertEquals(0, call("spaceUsed"));
    }

    @Test
    void rejectsEscapeAndInvalidModesBeforeTruncationAndBoundsOpenFiles() throws Exception {
        for (var path : List.of("../out", "/a/../../out", "bad\0name")) {
            assertThrows(IllegalArgumentException.class, () -> call("open", path, "w"));
        }
        assertNull(call("open", "missing"));
        var handle = call("open", "file", "w");
        assertEquals(true, call("write", handle, "old"));
        assertThrows(IllegalArgumentException.class, () -> call("open", "file", "rw"));
        for (int i = 1; i < 16; i++) assertNotNull(call("open", "file"));
        assertNull(call("open", "file", "w"));
        assertEquals(3, call("size", "file"));
        call("close", handle);
        assertNotNull(call("open", "file", "w"));
        assertEquals(0, call("size", "file"));
    }

    @Test
    void everyCreatedPathCanBeReopenedByItsAbsoluteName() throws Exception {
        String longest = "x".repeat(1023);
        assertNotNull(call("open", longest, "w"));
        assertEquals(true, call("exists", "/" + longest));
        assertThrows(IllegalArgumentException.class, () -> call("open", longest + "x", "w"));
        assertEquals(512, call("spaceUsed"));
    }

    @Test
    void readsAreBoundedAndSeekCannotOverflowOrAllocateUnpaidSpace() throws Exception {
        var large = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(8192));
        var writer = large.invoke("open", caller, "file", "w")[0];
        large.invoke("write", caller, writer, new byte[3000]);
        large.invoke("seek", caller, writer, "set", Integer.MAX_VALUE);
        assertNull(large.invoke("seek", caller, writer, "cur", 1)[0]);
        assertNull(large.invoke("write", caller, writer, "!")[0]);
        var reader = large.invoke("open", caller, "file")[0];
        assertEquals(2048, ((byte[]) large.invoke("read", caller, reader, Double.POSITIVE_INFINITY)[0]).length);
        assertEquals(952, ((byte[]) large.invoke("read", caller, reader, 3000)[0]).length);
    }

    @Test
    void malformedBinaryPathsCannotTruncateAnExistingUnicodeFile() throws Exception {
        var writer = call("open", "\uFFFD", "w");
        call("write", writer, "keep");
        call("close", writer);
        assertThrows(IllegalArgumentException.class, () -> call("open", new byte[]{-1}, "w"));
        assertEquals(4, call("size", "\uFFFD"));
    }
}
