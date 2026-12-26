package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.ComputerCase.*;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.*;
import static li.cil.oc.core.runtime.ComputerCase.Slot.*;
import static org.junit.jupiter.api.Assertions.*;

class ComputerCaseTest {
    private MachineHardware actual;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", ctx -> { actual = ctx.hardware(); return () -> new ExecutionResult.Sleep(1); }).build();

    private Machine computer() { return runtime.createMachine("test", UUID.randomUUID()); }
    private <T> Node device(ComponentType<T> type, T device) {
        var n = runtime.network().addNode(NETWORK);
        n.attach(new Component<>(type, device), NEIGHBORS);
        return n;
    }

    @Test void originalSlotLimitsAndMemoryPairs() {
        int[][] limits = {{1,1,0,1,0,0}, {2,1,0,2,1,0}, {3,2,2,3,2,1}, {3,3,3,3,3,1}};
        for (int tier = 1; tier <= 4; tier++) {
            int t = tier;
            int i = 0;
            for (var slot : new Slot[]{CARD1,CARD2,CARD3,DRIVE1,DRIVE2,FLOPPY})
                assertEquals(limits[t-1][i++], slot.limit(t));
            for (var ram : Ram.values()) {
                if (ram.ordinal() / 2 < t) new ComputerCase(t, Cpu.NONE, ram, ram, Map.of());
                else assertThrows(IllegalArgumentException.class,
                        () -> new ComputerCase(t, Cpu.NONE, null, ram, Map.of()));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(0,Cpu.NONE,null,null,Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(5,Cpu.NONE,null,null,Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(2,Cpu.THREE,null,null,Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(3,Cpu.CREATIVE,null,null,Map.of()));
        var card = new Part(Kind.CARD, 2, device(new ComponentType<>("custom", Map.of()), new Object()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(2,Cpu.TWO,null,null,Map.of(CARD2,card)));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(3,Cpu.TWO,null,null,Map.of(DRIVE1,card)));
        assertThrows(IllegalArgumentException.class, () -> new ComputerCase(3,Cpu.TWO,null,null,Map.of(CARD1,card,CARD3,card)));
    }

    @Test void missingPartsFailAtBootAndInstalledPartsSetRealExecutionLimits() {
        try (var pc = computer()) {
            pc.install(new ComputerCase(1,Cpu.NONE,null,null,Map.of()));
            assertFalse(pc.start());
            assertEquals("no CPU", pc.lastError().getMessage());
            pc.install(new ComputerCase(1,Cpu.ONE,null,null,Map.of()));
            assertFalse(pc.start());
            assertEquals("no RAM", pc.lastError().getMessage());
            pc.install(new ComputerCase(1,Cpu.ONE,null,Ram.K256,Map.of()));
            assertFalse(pc.start());
            assertEquals("no EEPROM", pc.lastError().getMessage());
            var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
            pc.install(new ComputerCase(1,Cpu.ONE,null,Ram.K256,Map.of(EEPROM,chip)));
            assertTrue(pc.start());
            assertEquals(256 * 1024, actual.memoryBytes());
            assertEquals(25000, actual.cpu().instructionsPerTick());
            assertEquals(0.5, pc.callBudget());
            assertThrows(IllegalStateException.class, () -> pc.install(new ComputerCase(2,Cpu.TWO,null,null,Map.of())));
            assertNotNull(pc.device(chip.node().address()));
        }
    }

    @Test void disconnectedChipCannotAuthorizeBoot() {
        try (var pc = computer()) {
            var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
            pc.install(new ComputerCase(1, Cpu.ONE, Ram.K256, null, Map.of(EEPROM, chip)));
            chip.node().remove();
            assertFalse(pc.start());
            assertEquals("no EEPROM", pc.lastError().getMessage());
        }
    }

    @Test void notificationFailureKeepsTheCommittedHardwareAndCannotBootMidEdit() {
        try (var pc = computer()) {
            var observer = runtime.network().addComputer(UUID.randomUUID(), (name, args) -> {
                if (name.equals("component_added")) {
                    assertFalse(pc.start());
                    throw new IllegalStateException("listener");
                }
                return false;
            });
            pc.node().connect(observer);
            var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
            var visible = device(new ComponentType<>("expansion", Map.of()), new Object());
            visible.setVisibility(NETWORK);
            var card = new Part(Kind.CARD, 2, visible);
            var next = new ComputerCase(2, Cpu.ONE, Ram.K384, null, Map.of(CARD1, card, EEPROM, chip));
            assertEquals("listener", assertThrows(IllegalStateException.class, () -> pc.install(next)).getMessage());
            assertTrue(pc.start());
            assertEquals(Cpu.ONE, actual.cpu());
            pc.stop();
            pc.install(new ComputerCase(1, Cpu.NONE, null, null, Map.of()));
            assertNull(pc.device(visible.address()));
        }
    }

    @Test void partsMoveBetweenComputersWithIdentityAndContentsAndCannotBeDoubleInstalled() throws Exception {
        var drive = device(Drive.TYPE, new Drive(8));
        var chip = device(Eeprom.TYPE, new Eeprom());
        var parts = Map.of(DRIVE1,new Part(Kind.DRIVE,1,drive), EEPROM,new Part(Kind.EEPROM,1,chip));
        var full = new ComputerCase(2,Cpu.TWO,Ram.K512,Ram.K384,parts);
        try (var a = computer(); var b = computer()) {
            a.install(full);
            a.node().invoke(chip.address(),"set","boot");
            a.node().invoke(chip.address(),"setData","disk");
            a.node().invoke(drive.address(),"writeByte",1,123);
            assertThrows(IllegalStateException.class, () -> b.install(full));
            assertNull(b.device(drive.address()));
            a.install(new ComputerCase(1,Cpu.NONE,null,null,Map.of()));
            assertNull(a.device(chip.address()));
            b.install(full);
            assertArrayEquals("boot".getBytes(), (byte[])b.node().invoke(chip.address(),"get")[0]);
            assertArrayEquals("disk".getBytes(), (byte[])b.node().invoke(chip.address(),"getData")[0]);
            assertEquals(123,b.node().invoke(drive.address(),"readByte",1)[0]);
        }
        try (var c = computer()) {
            c.install(full);
            assertTrue(c.start());
        }
    }
}
