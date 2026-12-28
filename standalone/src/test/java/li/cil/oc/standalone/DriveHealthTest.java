package li.cil.oc.standalone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static li.cil.oc.standalone.OpenOSTest.*;
import static org.junit.jupiter.api.Assertions.*;

class DriveHealthTest {
    @TempDir Path folder;

    @Test void openOsCanDiagnoseFailuresAfterResume() throws Exception {
        var config = Files.writeString(folder.resolve("hard-drives.properties"), """
                durabilityEnabled=true
                durability=1
                readWearChance=0
                writeWearChance=1
                """);
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "echo 'local d=require(\"component\").drive' > /tmp/s", "/home #");
            expect(pc, "echo 'd.writeByte(1,7);print(d.getSmart().failed)' >> /tmp/s", "/home #");
            expect(pc, "lua /tmp/s", "true");
        }
        Files.delete(config);
        try (var pc = Computer.open(folder, true)) {
            expect(pc, "echo 'local d=require(\"component\").drive' > /tmp/s", "/home #");
            expect(pc, "echo 'print(d.getHealth());d.readByte(1)' >> /tmp/s", "/home #");
            expect(pc, "lua /tmp/s", "drive failed");
        }
    }

    @Test void invalidSettingsDoNotSilentlyEnableOrDisableWear() throws Exception {
        for (var setting : new String[]{"durabilityEnabled=yes", "writeWearChance=NaN", "durability=0"}) {
            Files.writeString(folder.resolve("hard-drives.properties"), setting);
            assertThrows(IllegalArgumentException.class, () -> {
                try (var ignored = Computer.open(folder, true)) {}
            });
            assertFalse(Files.exists(folder.resolve("computer.bin")));
        }
    }
}
