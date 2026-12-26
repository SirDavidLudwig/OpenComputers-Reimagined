package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class FloppyDiskTest {
    private static final CallContext HOST = (name, args) -> false;

    private MemoryFileSystem open(BlockDevice media) throws IOException {
        return new FloppyDisk(media).filesystem();
    }

    @Test
    void blankFloppyKeepsIdentityLabelAndBytesAcrossInsertion() throws Exception {
        var medium = BlockDevice.wrap(ByteBuffer.allocateDirect(FloppyDisk.CAPACITY));
        var data = open(medium);
        var card = new Component<>(MemoryFileSystem.TYPE, data);
        assertEquals("Floppy", card.invoke("getLabel", HOST)[0]);
        assertEquals(false, card.invoke("isReadOnly", HOST)[0]);
        assertEquals(FloppyDisk.CAPACITY - 512, card.invoke("spaceTotal", HOST)[0]);
        var h = card.invoke("open", HOST, "note", "w")[0];
        assertEquals(true, card.invoke("write", HOST, h, "hello")[0]);
        card.invoke("close", HOST, h);
        card.invoke("setLabel", HOST, "Saved");
        data.flush();
        var other = new Component<>(MemoryFileSystem.TYPE, open(medium));
        assertEquals(data.volumeId(), other.device().volumeId());
        assertEquals("Saved", other.invoke("getLabel", HOST)[0]);
        assertEquals(1, other.type().methods().get("write").directLimit());
        var r = other.invoke("open", HOST, "note")[0];
        assertArrayEquals("hello".getBytes(), (byte[])other.invoke("read", HOST, r, 512)[0]);
    }

    @Test
    void reinsertionDoesNotReplayTheSameDescriptorSequence() throws Exception {
        var medium = BlockDevice.wrap(ByteBuffer.allocateDirect(FloppyDisk.CAPACITY));
        var descriptors = new java.util.HashSet<>();
        for (int i = 0; i < 3; i++) {
            var fs = new Component<>(MemoryFileSystem.TYPE, open(medium));
            descriptors.add(fs.invoke("open", HOST, "file" + i, "w")[0]);
            fs.device().detach(HOST);
            fs.device().flush();
        }
        assertTrue(descriptors.size() > 1, "An old stream can overwrite a new file after remount");
    }

    @Test
    void damagedUnknownAndWrongSizedFloppiesAreNeverReformatted() {
        assertThrows(IOException.class, () -> open(BlockDevice.wrap(ByteBuffer.allocate(1024))));
        var buf = ByteBuffer.allocate(FloppyDisk.CAPACITY);
        for (int index : new int[]{FloppyDisk.CAPACITY - 1, 0}) {
            buf.put(index, (byte) 42);
            byte[] expected = buf.array().clone();
            assertThrows(IOException.class, () -> open(BlockDevice.wrap(buf)));
            assertArrayEquals(expected, buf.array());
        }
    }
}
