package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.WiredModem;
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
    private ExecutionContext live;
    private MachineHardware actual;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", ctx -> { live = ctx; actual = ctx.hardware(); return () -> new ExecutionResult.Sleep(1); }).build();

    private Machine computer() { return runtime.createMachine("test", UUID.randomUUID()); }
    private <T> Node device(ComponentType<T> type, T device) {
        var n = runtime.network().addNode(NETWORK);
        n.attach(new Component<>(type, device), NEIGHBORS);
        return n;
    }

    @Test void creativeBusFitsTierThreeBusSlotsAndAddsFullCapacity() {
        var buses = java.util.List.of(4);
        assertEquals(1036, ComputerCase.server(2, Cpu.TWO, java.util.List.of(), buses, Map.of()).maxComponents());
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(1,Cpu.TWO,java.util.List.of(),buses,Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(4,Cpu.TWO,java.util.List.of(),java.util.List.of(5),Map.of()));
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

    @Test void noPowerPrecedesHardwareDiagnosticsAndCannotDriveTheSpeaker() {
        try (var pc = computer()) {
            pc.install(new ComputerCase(1, Cpu.NONE, null, null, Map.of()));
            pc.power().configure(500, 0, false);
            assertFalse(pc.start());
            assertEquals("not enough energy", pc.lastError().getMessage());
            assertNull(Beep.fault(pc.lastError().getMessage()));
            pc.power().charge(5);
            assertFalse(pc.start());
            assertEquals("no CPU", pc.lastError().getMessage());
        }
    }

    @Test void liveEditsKeepTheGuestButUnpluggingTheProcessorStopsIt() throws Exception {
        var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
        var modem = runtime.network().addNode(NETWORK);
        modem.attach(new Component<>(WiredModem.TYPE, new WiredModem(modem)), NEIGHBORS);
        var stock = new ComputerCase(3, Cpu.TWO, Ram.K512, null, Map.of(EEPROM, chip));
        var expanded = new ComputerCase(3, Cpu.TWO, Ram.K512, Ram.K1024,
                Map.of(EEPROM, chip, CARD1, new Part(Kind.CARD, 1, modem)));
        try (var pc = computer()) {
            pc.install(stock);
            assertTrue(pc.start());
            var original = live;
            pc.install(expanded);
            assertSame(original, live);
            assertEquals(1536 * 1024, live.hardware().memoryBytes());
            assertEquals(3.5 / 3, pc.callBudget());
            assertEquals("component_added", live.pollSignal().name());
            pc.node().invoke(modem.address(), "open", 12);
            pc.install(stock);
            assertEquals("component_removed", live.pollSignal().name());
            assertNull(pc.device(modem.address()));
            pc.install(expanded);
            assertEquals(false, pc.node().invoke(modem.address(), "isOpen", 12)[0]);
            pc.install(new ComputerCase(3, Cpu.NONE, Ram.K512, null, stock.parts()));
            assertEquals(Machine.State.STOPPED, pc.state());
            assertNull(pc.lastError());
            pc.install(stock);
            assertTrue(pc.start());
            pc.install(new ComputerCase(3, Cpu.TWO, null, null, stock.parts()));
            assertEquals(Machine.State.CRASHED, pc.state());
            assertEquals("no RAM", pc.lastError().getMessage());
        }
    }

    @Test void aFailedNotificationCannotLeaveTheGuestRunningWithoutACpu() {
        var observer = runtime.network().addComputer(UUID.randomUUID(), (name,args) -> {
            if (name.equals("component_removed")) throw new IllegalStateException("listener");
            return false;
        });
        try (var pc = computer()) {
            var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
            chip.node().setVisibility(NETWORK);
            pc.node().connect(observer);
            pc.install(new ComputerCase(3, Cpu.TWO, Ram.K512, null, Map.of(EEPROM, chip)));
            assertTrue(pc.start());
            assertThrows(IllegalStateException.class, () -> pc.install(new ComputerCase(3, Cpu.NONE, null, null, Map.of())));
            assertEquals(Machine.State.STOPPED, pc.state());
            observer.remove();
        }
    }

    @Test void ejectionClosesOpenFilesEvenWhenTheDiskReturnsToTheSameMachine() throws Exception {
        var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
        var media = device(MemoryFileSystem.TYPE, new MemoryFileSystem(8192));
        var disk = new Part(Kind.FLOPPY, 1, media);
        var full = new ComputerCase(3, Cpu.TWO, Ram.K512, null, Map.of(EEPROM, chip, FLOPPY, disk));
        try (var pc = computer()) {
            pc.install(full);
            assertTrue(pc.start());
            var handle = pc.node().invoke(media.address(), "open", "old", "w")[0];
            pc.install(new ComputerCase(3, Cpu.TWO, Ram.K512, null, Map.of(EEPROM, chip)));
            pc.install(full);
            assertEquals("bad file descriptor", pc.node().invoke(media.address(), "write", handle, "no")[1]);
            assertEquals(true, pc.node().invoke(media.address(), "remove", "old")[0]);
        }
    }

    @Test void fatalRemovalPaintsOnlyBoundScreensImmediatelyAndCleanStopsClearThem() throws Exception {
        for (var tier : DisplayTier.values()) try (var pc = computer()) {
            var gpu = device(GraphicsCard.TYPE, new GraphicsCard(tier));
            var panel = new TextScreen(DisplayTier.THREE);
            var other = new TextScreen(DisplayTier.THREE);
            var screen = device(TextScreen.TYPE, panel);
            pc.node().connect(screen);
            pc.node().connect(device(TextScreen.TYPE, other));
            var chip = new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom()));
            var parts = Map.of(EEPROM, chip, CARD1, new Part(Kind.CARD, tier.ordinal() + 1, gpu));
            var full = new ComputerCase(3, Cpu.TWO, Ram.K512, null, parts);
            pc.install(full);
            assertTrue(pc.start());
            pc.node().invoke(gpu.address(), "bind", screen.address().toString());
            pc.node().invoke(gpu.address(), "setResolution", 20, 8);
            pc.node().invoke(gpu.address(), "set", 1, 1, "running");
            pc.install(new ComputerCase(3, Cpu.TWO, null, null, parts));
            assertEquals(Machine.State.CRASHED, pc.state());
            assertEquals(tier.width, panel.viewportWidth());
            assertEquals(tier.height, panel.viewportHeight());
            assertEquals(tier.depth, panel.depth());
            int middle = (tier.height - 1) / 2 + 1;
            assertEquals("Unrecoverable Error", panel.line(middle - 2).strip());
            assertEquals("No RAM is installed in the computer.", panel.line(middle).strip());
            assertEquals(0xffffff, panel.cell(1,1).foreground());
            assertEquals(tier == DisplayTier.ONE ? 0 : 0x0000ff, panel.cell(1,1).background());
            assertTrue(other.line(middle).isBlank());
            assertEquals(0, other.cell(1,1).background());
            pc.install(full);
            assertTrue(pc.start());
            pc.node().invoke(gpu.address(), "set", 1, 1, "running");
            pc.install(new ComputerCase(3, Cpu.NONE, Ram.K512, null, parts));
            assertTrue(panel.line(1).isBlank());
            assertTrue(panel.line(middle).isBlank());
            assertEquals(0, panel.cell(1,1).background());
        }
    }

    @Test void shuttingDownOneComputerDoesNotEraseAnotherComputersNetworkGpu() throws Exception {
        try (var owner = computer(); var other = computer()) {
            var gpu = device(GraphicsCard.TYPE, new GraphicsCard(DisplayTier.TWO));
            var panel = new TextScreen(DisplayTier.TWO);
            var screen = device(TextScreen.TYPE, panel);
            gpu.setVisibility(NETWORK);
            screen.setVisibility(NETWORK);
            owner.node().connect(gpu);
            owner.node().connect(screen);
            owner.node().connect(other.node());
            assertTrue(owner.start());
            assertTrue(other.start());
            owner.node().invoke(gpu.address(), "bind", screen.address().toString());
            owner.node().invoke(gpu.address(), "set", 1, 1, "owner");
            other.stop();
            assertEquals("owner", panel.line(1).strip());
            owner.stop();
            assertTrue(panel.line(1).isBlank());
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

    @Test void bladesUseServerLimitsAndExtraBusesOnlyExtendDiscovery() {
        var memory = java.util.Collections.nCopies(4, Ram.K1024);
        var buses = java.util.List.of(1, 2, 3);
        assertEquals(2, CARD2.serverLimit(1));
        assertEquals(3, CARD2.serverLimit(3));
        assertEquals(2, CARD4.serverLimit(3));
        assertEquals(0, FLOPPY.serverLimit(3));
        assertEquals(0, DRIVE4.limit(4));
        var parts = Map.of(EEPROM, new Part(Kind.EEPROM, 1, device(Eeprom.TYPE, new Eeprom())),
                DRIVE4, new Part(Kind.DRIVE, 3, device(new ComponentType<>("disk", Map.of()), new Object())));
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(2,Cpu.THREE,memory,buses,parts));
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(2,Cpu.THREE,java.util.List.of(),java.util.List.of(),parts));
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(1,Cpu.TWO,java.util.List.of(),java.util.List.of(3),Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ComputerCase.server(1,Cpu.THREE,java.util.List.of(),java.util.List.of(),Map.of()));
        var server = ComputerCase.server(3,Cpu.THREE,memory,buses,parts);
        assertEquals(52, server.maxComponents());
        try (var pc = computer()) {
            pc.install(server);
            for (int i = 0; i < 18; i++)
                pc.node().connect(device(new ComponentType<>("test", Map.of()), new Object()));
            assertTrue(pc.start());
            assertEquals(4 * 1024 * 1024, actual.memoryBytes());
            assertEquals(1.5, pc.callBudget());
            pc.install(ComputerCase.server(3,Cpu.THREE,memory,java.util.List.of(),parts));
            assertEquals("too many components", pc.lastError().getMessage());
        }
    }
}
