package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class DeviceImageTest {
    private final CallContext host = (name, args) -> false;

    @Test
    void restoresLockedFirmwareAndIndependentDataAndRejectsDamagedImages() throws Exception {
        var chip = new Eeprom();
        var device = new Component<>(Eeprom.TYPE, chip);
        device.invoke("set", host, "hello");
        device.invoke("setData", host, new byte[]{-1});
        device.invoke("setLabel", host, "BIOS");
        device.invoke("makeReadonly", host, device.invoke("getChecksum", host));
        var image = chip.snapshot();
        device.invoke("setData", host, "changed");
        var copy = new Component<>(Eeprom.TYPE, Eeprom.restore(image));
        assertNull(copy.invoke("set", host, "bad")[0]);
        assertEquals("BIOS", copy.invoke("getLabel", host)[0]);
        assertArrayEquals("hello".getBytes(), (byte[]) copy.invoke("get", host)[0]);
        assertArrayEquals(new byte[]{-1}, (byte[]) copy.invoke("getData", host)[0]);
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, image));
        image[8] ^= 1;
        assertThrows(IOException.class, () -> Eeprom.restore(image));
    }

    @Test
    void restoresOnlyDiskContentsAndChecksIntegrityAndHostQuota() throws Exception {
        var disk = new MemoryFileSystem(4096);
        var device = new Component<>(MemoryFileSystem.TYPE, disk);
        device.invoke("makeDirectory", host, "dir/empty");
        var writer = device.invoke("open", host, "dir/é", "w")[0];
        device.invoke("write", host, writer, new byte[]{0, 1, -1});
        var image = disk.snapshot();
        device.invoke("write", host, writer, "changed");
        var restored = MemoryFileSystem.restore(1539, image);
        assertArrayEquals(image, restored.snapshot());
        var copy = new Component<>(MemoryFileSystem.TYPE, restored);
        assertNull(copy.invoke("write", host, writer, "stale")[0]);
        assertEquals(true, copy.invoke("isDirectory", host, "dir/empty")[0]);
        var reader = copy.invoke("open", host, "dir/é")[0];
        assertArrayEquals(new byte[]{0, 1, -1}, (byte[]) copy.invoke("read", host, reader, 20)[0]);
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(1538, image));
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, Arrays.copyOf(image, image.length - 1)));
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, new byte[0]));
        assertThrows(IOException.class, () -> Eeprom.restore(image));
        image[image.length / 2] ^= 1;
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, image));
        assertEquals(1546, device.invoke("spaceUsed", host)[0]);
    }

    @Test
    void evenACorrectChecksumCannotIntroduceInvalidPathsLengthsOrDuplicateEntries() throws Exception {
        for (String path : new String[]{"", "relative", "/parent/missing", "/../bad", "/a/../b"}) {
            var image = DeviceImage.encode(0x4f434401, out -> {
                out.writeUTF(path);
                out.writeInt(-1);
            });
            assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, image));
        }
        for (int size : new int[]{-2, 1, Integer.MAX_VALUE}) {
            var image = DeviceImage.encode(0x4f434401, out -> {
                out.writeUTF("/a");
                out.writeInt(size);
            });
            assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, image));
        }
        var repeated = DeviceImage.encode(0x4f434401, out -> {
            for (int i = 0; i < 2; i++) {
                out.writeUTF("/a");
                out.writeInt(-1);
            }
        });
        assertThrows(IOException.class, () -> MemoryFileSystem.restore(8192, repeated));
    }
}
