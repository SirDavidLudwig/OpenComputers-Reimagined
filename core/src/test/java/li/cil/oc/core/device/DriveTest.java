package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DriveTest {
    private static final CallContext HOST = (name, args) -> false;

    @Test
    void newDriveIsAllZeroAndRawOperationsUseOneBasedAddresses() throws Exception {
        var card = new Component<>(Drive.TYPE, new Drive(4));
        assertEquals("drive", card.type().name());
        assertEquals(512, card.invoke("getSectorSize", HOST)[0]);
        assertEquals(2048, card.invoke("getCapacity", HOST)[0]);
        for (int i = 1; i <= 4; i++) assertArrayEquals(new byte[512], (byte[]) card.invoke("readSector", HOST, i)[0]);
        card.invoke("writeByte", HOST, 2048, 255);
        card.invoke("writeSector", HOST, 4, new byte[]{65, 66});
        var last = (byte[]) card.invoke("readSector", HOST, 4)[0];
        assertEquals(-1, last[511]);
        last[0] = 9;
        assertEquals(65, card.invoke("readByte", HOST, 1537)[0]);
        assertEquals(255, card.invoke("readByte", HOST, 2048)[0]);
        for (int bad : new int[]{Integer.MIN_VALUE, 0, 5, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> card.invoke("writeSector", HOST, bad, "X"));
        }
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeByte", HOST, 2049, 0));
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeByte", HOST, 1, 256));
        assertEquals(0, card.invoke("readByte", HOST, 1)[0]);
    }

    @Test
    void rawImagesAreFixedLengthAndOwnedByTheDrive() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Drive(0));
        assertThrows(IllegalArgumentException.class, () -> new Drive(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new Drive(new byte[513]));
        byte[] original = new byte[512];
        original[0] = 42;
        var drive = new Drive(original);
        original[0] = 0;
        drive.image()[0] = 0;
        var card = new Component<>(Drive.TYPE, drive);
        assertThrows(IllegalArgumentException.class, () -> card.invoke("writeSector", HOST, 1, new byte[513]));
        assertEquals(42, card.invoke("readByte", HOST, 1)[0]);
    }
}
