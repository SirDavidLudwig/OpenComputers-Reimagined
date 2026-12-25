package li.cil.oc.core.device;

import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EepromTest {
    private final Component<Eeprom> chip = new Component<>(Eeprom.TYPE, new Eeprom());

    private Object[] call(String method, Object... args) throws Exception {
        return chip.invoke(method, (name, values) -> false, args);
    }

    @Test
    void writeProtectionChecksCodeAndLeavesDataWritable() throws Exception {
        byte[] code = {1, 2, 3};
        call("set", code);
        code[0] = 0;
        ((byte[]) call("get")[0])[1] = 0;
        assertEquals("1d80bc55", call("getChecksum")[0]);
        assertNull(call("makeReadonly", "wrong")[0]);
        assertEquals("BIOS", call("setLabel", " BIOS ")[0]);
        assertEquals(true, call("makeReadonly", "1d80bc55")[0]);
        assertNull(call("setLabel", "changed")[0]);
        assertNull(call("set", "changed")[0]);
        assertEquals("BIOS", call("getLabel")[0]);
        assertArrayEquals(new byte[]{1, 2, 3}, (byte[]) call("get")[0]);
        call("setData", new byte[]{0, -1});
        assertArrayEquals(new byte[]{0, -1}, (byte[]) call("getData")[0]);
    }

    @Test
    void checksCapacityBeforeReplacingContents() throws Exception {
        assertEquals(4096, call("getSize")[0]);
        assertEquals(256, call("getDataSize")[0]);
        call("set", new byte[4096]);
        call("setData", new byte[256]);
        assertThrows(IllegalArgumentException.class, () -> call("set", new byte[4097]));
        assertThrows(IllegalArgumentException.class, () -> call("setData", new byte[257]));
        assertEquals(4096, ((byte[]) call("get")[0]).length);
        assertEquals(256, ((byte[]) call("getData")[0]).length);
        call("set");
        assertEquals(0, ((byte[]) call("get")[0]).length);
    }
}
