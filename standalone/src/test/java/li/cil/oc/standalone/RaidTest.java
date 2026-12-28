package li.cil.oc.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static li.cil.oc.standalone.OpenOSTest.*;
import static org.junit.jupiter.api.Assertions.*;

class RaidTest {
    @Test void bootDegradedMirrorWithoutInstaller(@TempDir Path folder) throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            pc.raid("connect");
            pc.raid("new 1 1");
            pc.raid("new 2 1");
            pc.raid("create 1");
            expect(pc, "install --drive=" + pc.raidView().drive().substring(0, 8), "Installation complete!");
            pc.power("stop");
            pc.floppy("empty");
            pc.raid("eject 1");
            pc.power("start");
            assertFalse(awaitBoot(pc).contains("/home is temporary"));
            expect(pc, "raid status", "degraded");
            pc.raid("insert 3 " + pc.raidView().spares().keySet().iterator().next());
            assertEquals(2, pc.raidView().disks().size());
        }
    }

    @Test void manageArrayFromOpenOS(@TempDir Path folder) throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "raid status", "no RAID controller");
            pc.raid("connect");
            for (int i = 1; i <= 4; i++) pc.raid("new " + i + " 1");
            expect(pc, "raid create 6 1 2 3 4", "online");
            String prefix = pc.raidView().drive().substring(0, 8);
            expect(pc, "mkfs 0 array --drive=" + prefix, "Formatted and mounted");
            expect(pc, "mount array /data", "/home #");
            expect(pc, "echo persistent > /data/note", "/home #");
            pc.raid("eject 1");
            expect(pc, "raid status", "degraded");
            pc.raid("new 1 1");
            expect(pc, "raid rebuild 1", "rebuilding");
        }
        try (var pc = Computer.open(folder, true)) {
            for (int i = 0; i < 500; i++) pc.tick();
            expect(pc, "raid status", "online");
            expect(pc, "cat /data/note", "persistent");
            expect(pc, "raid scrub", "scrubbing");
            assertEquals(1, pc.raidView().spares().size());
        }
    }
}
