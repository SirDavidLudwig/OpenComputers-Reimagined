package li.cil.oc.standalone;

import li.cil.oc.core.runtime.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static li.cil.oc.standalone.OpenOSTest.*;

class AssemblyTest {
    @TempDir Path folder;
    private static final String STOCK = "3 TWO K512 K512 2 1 1 1 0";
    private static final String SMALL = "1 ONE K256 K256 1 0 2 1 0";

    private UUID device(Computer pc, String name) {
        return pc.devices().entrySet().stream().filter(e -> name.equals(e.getValue())).findFirst().orElseThrow().getKey();
    }

    @Test void liveRamChangesResizeNativeLuaAndTooLittleMemoryCrashesTheGuest() throws Exception {
        try (var pc = Computer.open(folder)) {
            for (int i=0;i<100;i++) pc.tick();
            pc.configure("3 TWO K1024 K1024 2 1 1 1 0");
            submit(pc, "computer.totalMemory()");
            for (int i=0;i<80;i++) pc.tick();
            assertTrue(screen(pc).contains("2097152"),screen(pc));
            submit(pc,"held=string.rep('x',500000)");
            for (int i=0;i<80;i++) pc.tick();
            pc.configure("3 TWO K192 - 2 1 1 1 0");
            assertEquals(Machine.State.CRASHED,pc.state());
            assertTrue(pc.error().contains("not enough memory"), pc.error());
        }
    }

    @Test void liveDiskRemovalAndReinsertionPreserveTheShellAndDiscoverPartitions() throws Exception {
        String reduced = "3 TWO K512 - 2 0 0 0 0";
        try (var pc = Computer.open(folder,true)) {
            awaitBoot(pc);
            expect(pc,"mkfs 0 live","Formatted");
            expect(pc,"echo saved > /tmp/test","/home #");
            pc.configure(reduced);
            assertFalse(pc.devices().containsValue("drive"));
            assertFalse(pc.devices().containsValue("storage"));
            assertTrue(pc.running(),pc.error());
        }
        try (var pc = Computer.open(folder,true)) {
            assertEquals(reduced,pc.hardware());
            expect(pc,"cat /tmp/test","saved");
            pc.configure(STOCK);
            expect(pc,"mount live /live","/home #");
            expect(pc,"echo attached > /live/test","/home #");
            pc.configure(reduced);
            pc.configure(STOCK);
            expect(pc,"cat /tmp/test","saved");
        }
    }

    @Test void openOSSurvivesAHeadlessCheckpointAndGraphicsReconnection() throws Exception {
        try (var pc = Computer.open(folder,true)) {
            awaitBoot(pc);
            expect(pc,"echo retained > /tmp/gpu","/home #");
            pc.configure("3 TWO K512 K512 0 1 1 1 0");
            assertFalse(pc.devices().containsValue("gpu"));
            for (int i=0; i<50; i++) pc.tick();
            assertTrue(pc.running(), pc.error());
        }
        try (var pc = Computer.open(folder,true)) {
            assertTrue(pc.running(), pc.error());
            pc.configure(STOCK);
            for (int i=0; i<80; i++) pc.tick();
            expect(pc,"cat /tmp/gpu","retained");
        }
    }

    @Test void caseChangesRequirePowerOffAndSurviveReopenWithIndependentChips() throws Exception {
        UUID chip;
        try (var pc = Computer.open(folder)) {
            assertThrows(IllegalStateException.class, () -> pc.configure(SMALL));
            chip = device(pc,"eeprom");
            pc.power("stop");
            pc.configure(SMALL);
            assertFalse(pc.devices().containsValue("modem"));
            assertNotEquals(chip,device(pc,"eeprom"));
            pc.power("start");
            for (int i=0;i<200;i++) pc.tick();
            assertTrue(screen(pc).contains("Booted from"), pc.error());
            submit(pc,"component.proxy(next(component.list('eeprom'))).setLabel('spare')");
            for (int i=0;i<90;i++) pc.tick();
        }
        try (var pc = Computer.open(folder)) {
            assertEquals(SMALL, pc.hardware());
            assertEquals(1,pc.gpuTier());
            pc.power("stop");
            pc.configure(STOCK);
            assertEquals(chip,device(pc,"eeprom"));
            assertTrue(pc.devices().containsValue("modem"));
            pc.configure(SMALL);
            pc.power("start");
            for (int i=0;i<200;i++) pc.tick();
            submit(pc,"component.proxy(next(component.list('eeprom'))).getLabel()");
            for (int i=0;i<80;i++) pc.tick();
            assertTrue(screen(pc).contains("spare"), screen(pc));
        }
    }

    @Test void bootErrorsAreRecoverableAndFailedEditsPreserveHardwareAndPower() throws Exception {
        try (var pc = Computer.open(folder)) {
            pc.power("stop");
            pc.configureEnergy(20,0,false);
            var old = pc.devices();
            assertThrows(IllegalArgumentException.class, () -> pc.configure("1 TWO K256 - 1 1 1 1 0"));
            assertThrows(IllegalArgumentException.class, () -> pc.configure("1 ONE K192 - 1 2 1 1 0"));
            assertThrows(IllegalArgumentException.class, () -> pc.configure("3 ONE K256 - 1 1 1 2 0"));
            Path file = folder.resolve("computer.bin");
            Path backup = Files.move(file, folder.resolve("backup"));
            Files.createDirectory(file);
            try {
                assertThrows(IOException.class, () -> pc.configure(SMALL));
            } finally {
                Files.delete(file);
                Files.move(backup,file);
            }
            assertEquals(STOCK, pc.hardware());
            assertEquals(old,pc.devices());
            assertEquals(20,pc.energy());
            for (String part : new String[]{"CPU","RAM","EEPROM","GPU"}) {
                pc.configure(switch (part) {
                    case "CPU" -> "3 NONE K512 - 2 1 1 1 0";
                    case "RAM" -> "3 TWO - - 2 1 1 1 0";
                    case "EEPROM" -> "3 TWO K512 - 2 1 0 1 0";
                    default -> "3 TWO K512 - 0 1 1 1 0";
                });
                pc.power("start");
                assertEquals(Machine.State.CRASHED,pc.state());
                assertTrue(pc.error().contains("no " + part),pc.error());
            }
            pc.configure(STOCK);
            assertEquals("",pc.error());
            pc.power("start");
            assertTrue(pc.running());
        }
    }

    @Test void destructiveCommandsNeedAnUnambiguousDriveAndBootUsesTheSelectedDisk() throws Exception {
        try (var pc = Computer.open(folder,true)) {
            var a = device(pc,"drive");
            pc.power("stop");
            pc.configure("3 TWO K512 K512 2 1 1 1 2");
            var b = pc.devices().entrySet().stream().filter(e -> e.getValue().equals("drive") && !e.getKey().equals(a))
                    .findFirst().orElseThrow().getKey();
            pc.power("start");
            awaitBoot(pc);
            expect(pc,"fdisk drives",b.toString());
            expect(pc,"fdisk init","multiple drives");
            expect(pc,"mkfs 0 unsafe -f","multiple drives");
            expect(pc,"install","multiple drives");
            expect(pc,"install --drive=missing","no such drive");
            expect(pc,"fdisk --drive=" + b,"4096 sectors");
            expect(pc,"mkfs 0 data --drive=" + b,"Formatted");
            expect(pc,"install --drive=" + a,"Installation complete!");
            pc.power("stop");
            pc.floppy("empty");
            pc.configure("3 TWO K512 K512 2 1 1 2 1");
            pc.power("start");
            assertFalse(awaitBoot(pc).contains("/home is temporary"));
            expect(pc,"mount data /data","/home #");
            expect(pc,"echo saved > /data/test","/home #");
        }
        try (var pc = Computer.open(folder,true)) {
            expect(pc,"cat /data/test","saved");
        }
    }

    @Test void multipleMediaAndModemsPersistAcrossLiveResumeAndBaySwaps() throws Exception {
        String dual = "3 THREE K768 K1024 3 2 1 2 1";
        UUID first;
        try (var pc = Computer.open(folder,true)) {
            first = device(pc,"drive");
            pc.power("stop");
            assertThrows(IllegalArgumentException.class, () -> pc.configure(SMALL));
            assertThrows(IllegalArgumentException.class, () -> pc.configure("3 TWO K512 - 2 1 1 1 1"));
            assertThrows(IllegalArgumentException.class, () -> pc.configure("3 TWO K512 - 2 1 1 1 3"));
            pc.configure(dual);
            assertEquals(2,Collections.frequency(pc.devices().values(),"storage"));
            assertEquals(2,Collections.frequency(pc.devices().values(),"modem"));
            pc.power("start");
            assertTrue(awaitBoot(pc).contains("1792k RAM"));
            expect(pc,"echo 'local c=require(\"component\")' > /tmp/sizes","/home #");
            expect(pc,"echo 'for a in c.list(\"drive\") do' >> /tmp/sizes","/home #");
            expect(pc,"echo 'print(c.invoke(a,\"getCapacity\")) end' >> /tmp/sizes","/home #");
            expect(pc,"lua /tmp/sizes","2097152");
        }
        try (var pc = Computer.open(folder,true)) {
            assertEquals(dual,pc.hardware());
            assertTrue(pc.devices().containsKey(first));
            assertTrue(screen(pc).contains("/home #"), screen(pc));
            pc.power("stop");
            pc.configure("3 TWO K512 K512 2 1 1 0 2");
            assertFalse(pc.devices().containsKey(first));
            assertEquals(1,Collections.frequency(pc.devices().values(),"storage"));
            pc.power("start");
            awaitBoot(pc);
            expect(pc,"mkfs 0 saved","Formatted");
        }
        try (var pc = Computer.open(folder,true)) {
            pc.power("stop");
            pc.configure(STOCK);
            assertTrue(pc.devices().containsKey(first));
            pc.configure("3 TWO K512 K512 2 1 1 2 0");
            pc.power("start");
            awaitBoot(pc);
            expect(pc,"mount saved /data","/home #");
            pc.power("stop");
            pc.floppy("empty");
            pc.configure(SMALL);
            assertThrows(IllegalArgumentException.class, () -> pc.floppy("data"));
            assertEquals("empty",pc.floppy());
        }
    }
}
