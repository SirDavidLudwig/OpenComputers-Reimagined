package li.cil.oc.standalone;

import li.cil.oc.core.device.DiskStore;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.standalone.OpenOSTest.awaitBoot;
import static li.cil.oc.standalone.OpenOSTest.expect;
import static li.cil.oc.standalone.OpenOSTest.screen;
import static li.cil.oc.standalone.OpenOSTest.submit;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class HDDInstallTest {
    @TempDir Path folder;

    @Test
    void installsAllBundledFilesOnANewPartitionAndRefusesReinstallation() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install", "Installation complete!");
            expect(pc, "fdisk", "1  2  2047");
            expect(pc, "install 1", "not empty");
        }
        try (var store = new DiskStore(folder, 1024 * 1024)) {
            var image = store.load(null);
            assertEquals(0x4f435054, image.getInt(0));
            assertEquals(0x4f434631, image.getInt(512));
            var files = new HashMap<String, ByteBuffer>();
            int end = 1024 + image.getInt(524);
            image.position(1024);
            while (image.position() < end) {
                byte[] name = new byte[image.getShort()];
                image.get(name);
                int length = image.getInt();
                image.position(Math.ceilDiv(image.position(), 512) * 512);
                if (length >= 0) {
                    files.put(new String(name, UTF_8), image.slice(image.position(), length));
                    image.position(image.position() + Math.ceilDiv(length, 512) * 512);
                }
            }
            try (var bundled = new ZipInputStream(getClass().getResourceAsStream("/li/cil/oc/core/lua/openos.zip"))) {
                for (var entry = bundled.getNextEntry(); entry != null; entry = bundled.getNextEntry()) {
                    if (!entry.isDirectory()) assertEquals(ByteBuffer.wrap(bundled.readAllBytes()),
                            files.remove("/" + entry.getName()), entry.getName());
                }
            }
            assertTrue(files.isEmpty(), files.keySet().toString());
        }
    }

    @Test
    void explicitPartitionCanBePreparedWithoutTouchingItsNeighbor() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "fdisk init", "Initialized");
            expect(pc, "fdisk add 48", "Added partition 1");
            expect(pc, "fdisk add 1999", "Added partition 2");
            expect(pc, "install", "specify");
            expect(pc, "install 1", "too small");
            expect(pc, "mkfs 1 keep", "Formatted");
            expect(pc, "mount keep /data", "/home #");
            expect(pc, "echo protected > /data/marker", "/home #");
            expect(pc, "install 2", "Installation complete!");
            expect(pc, "cat /data/marker", "protected\n");
        }
    }

    @Test
    void usageExplainsSafeTargets() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install --help", "partition");
            expect(pc, "install -u --from=missing --noreboot", "Nothing to install from");
            expect(pc, "install 0 -f", "Usage");
            expect(pc, "fdisk", "No partition table");
        }
    }

    @Test
    void populatedVolumeCanNeverBeOverwrittenByInstall() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "mkfs 0 keep", "Formatted");
            expect(pc, "mount keep /data", "/home #");
            expect(pc, "echo private > /data/test", "/home #");
            expect(pc, "install -1", "Usage");
            expect(pc, "install -f", "Usage");
            expect(pc, "install --force", "Usage");
            expect(pc, "install --from", "Usage");
            expect(pc, "install 0", "not empty");
            expect(pc, "cat /data/test", "private\n");
        }
    }

    @Test
    void emptyFirstSectorDoesNotAuthorizePartitioningAnOccupiedDisk() throws Exception {
        var contents = new byte[1024 * 1024];
        contents[contents.length - 1] = 37;
        Files.write(folder.resolve("drive.ocdisk"), contents);
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "install", "not blank");
            assertTrue(screen(pc).contains("sectors\ninstall: "), screen(pc));
            expect(pc, "fdisk", "No partition table");
        }
        try (var store = new DiskStore(folder, contents.length)) {
            assertEquals(ByteBuffer.wrap(contents), store.load(null));
        }
    }

    @Test
    void installAcceptsAnEmptyUnpartitionedFilesystem() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "mkfs 0", "Formatted");
            expect(pc, "install 0", "Installation complete!");
            expect(pc, "fdisk", "No partition table");
        }
    }

    @Test
    void copyingACustomizedInstallationPreservesFilesNamedLikeTheBootStagingFile() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            expect(pc, "fdisk init", "Initialized");
            expect(pc, "fdisk add 1090", "Added partition 1");
            expect(pc, "fdisk add 957", "Added partition 2");
            expect(pc, "install 1", "Installation complete!");
            pc.power("restart");
            awaitBoot(pc);
            // Make the customized distribution small enough for the second partition.
            expect(pc, "rm -r /usr/man", "/home #");
            expect(pc, "echo marker > /.init.tmp", "/home #");
            expect(pc, "install 2", "Installation complete!");
            expect(pc, "echo changed > /.init.tmp", "/home #");
            pc.power("restart");
            awaitBoot(pc);
            expect(pc, "cat /.init.tmp", "marker\n");
        }
    }

    @Test
    void reportsScanAndFileProgressBeforeCompletionOnTierOne() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            pc.display(1, 1);
            awaitBoot(pc);
            submit(pc, "install");
            var status = Pattern.compile("(?m)^ *(\\d+)% +(\\d+)/(\\d+) +(sectors|/\\S+)$");
            boolean scanning = false;
            int copied = 0, changes = 0;
            String output = "";
            for (int i = 0; i < 4000 && pc.running(); i++) {
                pc.tick();
                if (i % 5 != 0) continue;
                output = screen(pc);
                if (output.contains("Installation complete!")) break;
                var match = status.matcher(output);
                while (match.find()) {
                    int count = Integer.parseInt(match.group(2));
                    int total = Integer.parseInt(match.group(3));
                    assertEquals(count * 100 / total, Integer.parseInt(match.group(1)), output);
                    if (count == total) continue;
                    if (match.group(4).equals("sectors")) scanning = true;
                    else if (count > copied) {
                        copied = count;
                        changes++;
                    }
                }
            }
            assertTrue(scanning, output);
            assertTrue(changes > 1, output);
            assertTrue(output.contains("# install\n") && output.contains("Installation complete!"), output);
            assertTrue(output.matches("(?s).*100% +(\\d+)/\\1 +/init\\.lua\\n.*"), output);
        }
    }
}
