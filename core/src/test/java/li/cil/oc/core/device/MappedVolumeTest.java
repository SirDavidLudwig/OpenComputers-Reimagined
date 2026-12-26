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
}
