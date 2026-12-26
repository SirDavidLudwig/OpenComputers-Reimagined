package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.runtime.EnergyBuffer;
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

    @Test
    void programmingCostsFiftyAndFailedWritesLeaveTheChipAndBalanceIntact() throws Exception {
        var power = new EnergyBuffer();
        power.configure(100, 100, false);
        var caller = new CallContext() {
            int paused;
            public void pause(int ticks) { paused += ticks; }
            public boolean signal(String name, Object... args) { return false; }
            public boolean consumeEnergy(double amount) { return power.consume(amount); }
        };
        assertThrows(IllegalArgumentException.class, () -> chip.invoke("setData", caller, new byte[257]));
        chip.invoke("set", caller, "bios");
        assertEquals(50, power.stored());
        assertEquals(40, caller.paused);
        var before = chip.device().snapshot();
        assertTrue(power.consume(1));
        for (var method : new String[]{"set", "setData"}) {
            assertArrayEquals(new Object[]{null, "not enough energy"}, chip.invoke(method, caller, "failed"));
            assertArrayEquals(before, chip.device().snapshot());
            assertEquals(49, power.stored());
        }
        power.charge(1);
        chip.invoke("makeReadonly", caller, call("getChecksum")[0]);
        assertEquals("storage is readonly", chip.invoke("set", caller, "another")[1]);
        assertEquals(50, power.stored());
        assertEquals(40, caller.paused);
        chip.invoke("setData", caller, "disk");
        assertEquals(60, caller.paused);
        assertArrayEquals(new byte[]{'d','i','s','k'}, (byte[]) call("getData")[0]);
        assertEquals(0, power.stored());
    }
}
