package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class MappedVolumeTest {
    private static final CallContext HOST = (name, args) -> false;

    @Test
    void filePayloadsStayOnTheMediumAcrossRepackingAndRemount() throws Exception {
        var buffer = ByteBuffer.allocateDirect(12 * Drive.SECTOR);
        var media = BlockDevice.wrap(buffer);
        var volume = MemoryFileSystem.format(media, "data", false);
        volume.flush();
        var fs = new Component<>(MemoryFileSystem.TYPE, volume);
        byte[] payload = new byte[700];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte)(i * 31);
        for (String name : new String[]{"a", "b", "c"}) {
            var h = fs.invoke("open", HOST, name, "w")[0];
            payload[0] = (byte)name.charAt(0);
            assertEquals(true, fs.invoke("write", HOST, h, payload.clone())[0]);
            fs.invoke("close", HOST, h);
        }
        volume.flush();
        var mounted = MemoryFileSystem.mount(media);
        fs = new Component<>(MemoryFileSystem.TYPE, mounted);
        var reader = fs.invoke("open", HOST, "a", "r")[0];
        // A backing-page change must be visible without reopening or loading a heap copy.
        buffer.put(Drive.SECTOR * 2, (byte)'x');
        assertArrayEquals(new byte[]{'x'}, (byte[])fs.invoke("read", HOST, reader, 1)[0]);
        assertEquals(true, fs.invoke("rename", HOST, "a", "z")[0]);
        assertEquals(true, fs.invoke("remove", HOST, "b")[0]);
        var writer = fs.invoke("open", HOST, "d", "w")[0];
        fs.invoke("seek", HOST, writer, "set", 1025);
        assertEquals(true, fs.invoke("write", HOST, writer, "!")[0]);
        mounted.flush();
        assertArrayEquals(Arrays.copyOfRange(payload, 1, 700), (byte[])fs.invoke("read", HOST, reader, 700)[0]);
        fs.invoke("close", HOST, reader);
        fs.invoke("close", HOST, writer);
        var restored = new Component<>(MemoryFileSystem.TYPE, MemoryFileSystem.mount(media));
        for (String name : new String[]{"c","z","d"}) {
            byte[] expected = payload.clone();
            if (name.equals("z")) expected[0] = 'x';
            if (name.equals("d")) {
                expected = new byte[1026];
                expected[1025] = '!';
            }
            var h = restored.invoke("open", HOST, name, "r")[0];
            assertArrayEquals(expected, (byte[])restored.invoke("read", HOST, h, 2048)[0]);
            restored.invoke("close", HOST, h);
        }
    }

    private static final class Medium implements BlockDevice {
        private final BlockDevice data = BlockDevice.wrap(ByteBuffer.allocate(6 * Drive.SECTOR));
        int failAt;

        public int capacity() { return data.capacity(); }
        public void read(int offset, ByteBuffer target) { data.read(offset, target); }
        public void write(int offset, ByteBuffer source) {
            if (--failAt == 0) throw new java.io.UncheckedIOException(new java.io.IOException("offline"));
            data.write(offset, source);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {2, 5})
    void failedGrowthReleasesQuotaAndBlocks(int write) throws Exception {
        var media = new Medium();
        var volume = MemoryFileSystem.format(media, "data", false);
        var fs = new Component<>(MemoryFileSystem.TYPE, volume);
        var h = fs.invoke("open", HOST, "a", "w")[0];
        media.failAt = write;
        assertThrows(java.io.UncheckedIOException.class, () -> fs.invoke("write", HOST, h, new byte[1025]));
        assertEquals(0, fs.invoke("size", HOST, "a")[0]);
        assertEquals(Drive.SECTOR, fs.invoke("spaceUsed", HOST)[0]);
        volume.flush();
        var all = new byte[3 * Drive.SECTOR];
        Arrays.fill(all, (byte) 7);
        var other = fs.invoke("open", HOST, "b", "w")[0];
        assertEquals(true, fs.invoke("write", HOST, other, all)[0]);
        volume.flush();
        var restored = new Component<>(MemoryFileSystem.TYPE, MemoryFileSystem.mount(media));
        var reader = restored.invoke("open", HOST, "b", "r")[0];
        assertArrayEquals(all, (byte[]) restored.invoke("read", HOST, reader, 2048)[0]);
    }

    @Test
    void failedRelocationCanBeRetriedWithoutLosingEitherFile() throws Exception {
        var media = new Medium();
        var volume = MemoryFileSystem.format(media, "data", false);
        var fs = new Component<>(MemoryFileSystem.TYPE, volume);
        for (String name : new String[]{"a", "b"}) {
            var h = fs.invoke("open", HOST, name, "w")[0];
            assertEquals(true, fs.invoke("write", HOST, h, name)[0]);
            fs.invoke("close", HOST, h);
        }
        volume.flush();
        assertEquals(true, fs.invoke("rename", HOST, "a", "z")[0]);
        media.failAt = 2;
        assertThrows(java.io.UncheckedIOException.class, volume::flush);
        volume.flush();
        var restored = new Component<>(MemoryFileSystem.TYPE, MemoryFileSystem.mount(media));
        for (String name : new String[]{"z", "b"}) {
            var h = restored.invoke("open", HOST, name, "r")[0];
            byte expected = (byte) (name.equals("z") ? 'a' : 'b');
            assertArrayEquals(new byte[]{expected}, (byte[]) restored.invoke("read", HOST, h, 1)[0]);
        }
    }

    @Test
    void failedAppendCannotLeakBytesIntoALaterSeekGap() throws Exception {
        var media = new Medium();
        var volume = MemoryFileSystem.format(media, "data", false);
        var fs = new Component<>(MemoryFileSystem.TYPE, volume);
        var h = fs.invoke("open", HOST, "a", "w")[0];
        assertEquals(true, fs.invoke("write", HOST, h, "a")[0]);
        media.failAt = 3;
        assertThrows(java.io.UncheckedIOException.class, () -> fs.invoke("write", HOST, h, "x".repeat(Drive.SECTOR)));
        assertEquals(1, fs.invoke("size", HOST, "a")[0]);
        assertEquals(6, fs.invoke("seek", HOST, h, "set", 6)[0]);
        assertEquals(true, fs.invoke("write", HOST, h, "z")[0]);
        var reader = fs.invoke("open", HOST, "a", "r")[0];
        assertArrayEquals(new byte[]{'a', 0, 0, 0, 0, 0, 'z'}, (byte[]) fs.invoke("read", HOST, reader, 7)[0]);
    }
}
