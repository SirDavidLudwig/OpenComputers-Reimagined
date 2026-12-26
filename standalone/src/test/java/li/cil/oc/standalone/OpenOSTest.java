package li.cil.oc.standalone;

import li.cil.oc.core.device.DiskStore;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

// Bound guest progress in ticks. Allow slow hosts extra wall time for full OS boots and checkpoints.
@Timeout(60)
class OpenOSTest {
    @TempDir Path folder;

    static String screen(Computer pc) {
        var display = pc.screen();
        var lines = new StringBuilder();
        for (int row = 1; row <= display.height(); row++) {
            lines.append(display.line(row).stripTrailing()).append('\n');
        }
        return lines.toString().stripTrailing();
    }

    private static String advance(Computer pc, int ticks) {
        for (int i = 0; i < ticks && pc.running(); i++) pc.tick();
        assertEquals("", pc.error(), () -> screen(pc));
        return screen(pc);
    }

    static String awaitBoot(Computer pc) {
        // Skip the previous frame after a reboot. Startup reads are limited by floppy speed.
        advance(pc, 50);
        return awaitPrompt(pc, 350, "OpenOS");
    }

    static String awaitPrompt(Computer pc, int ticks, String marker) {
        for (int i = 0; i < ticks; i += 10) {
            String output = advance(pc, 10);
            if (output.endsWith("/home #") && output.contains(marker)) return output;
        }
        return fail(screen(pc));
    }

    static void expect(Computer pc, String command, String expected) {
        expect(pc, command, expected, 4000);
    }

    static void expect(Computer pc, String command, String expected, int ticks) {
        submit(pc, command);
        String prefix = "# " + command + "\n";
        String screen = awaitPrompt(pc, ticks, prefix);
        String result = screen.substring(screen.lastIndexOf(prefix) + prefix.length());
        if (expected.equals("/home #")) assertEquals(expected, result, screen);
        else assertTrue(result.contains(expected), screen);
        assertFalse(result.contains("stack traceback"), screen);
    }

    private static String installAndBoot(Computer pc) throws Exception {
        awaitBoot(pc);
        expect(pc, "install", "Installation complete!");
        pc.power("stop");
        pc.floppy("empty");
        pc.power("start");
        return awaitBoot(pc);
    }

    static void submit(Computer pc, String line) {
        pc.paste(line);
        pc.key(true, 13, 28);
        pc.key(false, 13, 28);
    }

    private static String enter(Computer pc, String line) {
        submit(pc, line);
        return advance(pc, 120);
    }

    @Test
    void idleWebTerminalWakesBetweenClockTicksAndCanSaveImmediately() throws Exception {
        var tasks = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        try (var workers = java.util.concurrent.Executors.newSingleThreadExecutor();
             var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            advance(pc, 10);
            pc.runAsync(workers, tasks::add);
            pc.tick();
            pc.awaitExecution();
            tasks.clear();
            pc.key(true, 'z', 44);
            pc.key(false, 'z', 44);
            pc.awaitExecution();
            assertTrue(screen(pc).endsWith("/home # z"), () -> screen(pc));
            pc.paste("ebra");
        }
        try (var pc = Computer.open(folder, true)) {
            advance(pc, 10);
            assertTrue(screen(pc).endsWith("/home # zebra"), () -> screen(pc));
        }
    }

    @Test
    void keyboardBurstReachesTheShellWithoutOneTickPerEvent() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            int boot = 0;
            while (boot < 500 && !screen(pc).endsWith("/home #")) { pc.tick(); boot++; }
            assertTrue(screen(pc).endsWith("/home #"), pc::error);
            advance(pc, 10);
            String input = "echo abcdefghij";
            for (char key : input.toCharArray()) {
                pc.key(true, key, 0);
                pc.key(false, key, 0);
            }
            int typing = 0;
            while (typing < 80 && !screen(pc).contains(input)) { pc.tick(); typing++; }
            pc.key(true, 13, 28);
            pc.key(false, 13, 28);
            int echo = 0;
            while (echo < 100 && !screen(pc).endsWith("/home #")) { pc.tick(); echo++; }
            System.out.printf("Web OpenOS ticks: boot %d, typing %d, echo %d%n", boot, typing, echo);
            assertTrue(screen(pc).contains("\nabcdefghij\n/home #"), () -> screen(pc));
            assertTrue(typing <= 12, "Input took " + typing + " ticks");
        }
    }

    @Test
    void restoresSuspendedOpenOSProcessAndTemporaryFiles() throws Exception {
        String terminal;
        long uptime;
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "echo retained > /tmp/session");
            enter(pc, "lua");
            terminal = enter(pc, "answer = 6 * 7");
            assertTrue(terminal.endsWith("lua>"), terminal);
            uptime = pc.uptime();
        }
        try (var pc = Computer.open(folder, true)) {
            assertEquals(terminal, screen(pc));
            assertEquals(uptime, pc.uptime());
            var result = enter(pc, "=answer,io.open('/tmp/session'):read()");
            assertTrue(result.contains("42") && result.contains("retained"), result);
            pc.power("restart");
            assertTrue(awaitBoot(pc).endsWith("/home #"));
            assertTrue(enter(pc,"cat /tmp/session").contains("file not found"));
        }
    }

    @Test
    @Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
    void repeatedShellCommandsReleaseGuestMemory() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            assertTrue(installAndBoot(pc).endsWith("/home #"));
            for (int i = 0; i < 50; i++) {
                submit(pc, "ls /bin");
                // Require a fresh prompt within the same 120-tick budget, without checkpointing idle ticks.
                boolean started = false;
                String output = "";
                for (int tick = 0; tick < 120; tick++) {
                    output = advance(pc, 1);
                    if (!output.endsWith("/home #")) started = true;
                    else if (started) break;
                }
                assertTrue(started && output.endsWith("/home #") && !output.contains("not enough memory"), output);
                assertTrue(output.contains("edit.lua") && output.contains("sh.lua"), output);
            }
        }
    }

    @Test
    void reportsRealGuestUsageAndRecoversFromAnOversizedRequest() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "lua");
            var initial = enter(pc, "=computer.freeMemory() < computer.totalMemory()");
            assertTrue(initial.contains("\ntrue\n"), initial);
            var error = enter(pc, "string.rep('a', 2000000)");
            assertTrue(error.contains("not enough memory"), error);
            assertTrue(enter(pc, "=11*12").contains("\n132\n"));
        }
    }

    @Test
    void runawayProcessReturnsControlToOpenOS() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "echo 'while true do end' > loop.lua");
            enter(pc, "lua loop.lua");
            var output = advance(pc, 80);
            assertTrue(output.contains("too long without yielding") && output.endsWith("/home #"), output);
            assertTrue(enter(pc, "echo recovered").contains("\nrecovered\n"));
        }
    }

    @Test
    void treatsMultilineClipboardAsInputUntilEnter() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            pc.paste("echo first\r\nsecond");
            String input = advance(pc, 100);
            assertTrue(input.contains("/home # echo first second"), input);
            assertFalse(input.contains("\nfirst\n"), input);
            var output = enter(pc, "");
            assertTrue(output.contains("\nfirst second\n"), output);
        }
    }

    @Test
    void runsShellUtilitiesAndThreadedPrograms() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            for (var check : java.util.Map.of("components -l gpu", "Current dimensions", "df", "Mounted on",
                    "mount", "(rw)", "ps", "PID", "free", "Total", "lshw", "Description").entrySet()) {
                var output = enter(pc, check.getKey());
                assertTrue(output.contains(check.getValue()) && !output.contains("stack traceback"), output);
            }
            for (var command : new String[]{"mkdir work", "touch work/old", "cp work/old work/copy", "mv work/copy work/new",
                    "rm work/old", "ls -l work"}) {
                var output = enter(pc, command);
                assertTrue(output.contains("/home #") && !output.contains("stack traceback"), command + "\n" + output);
            }
            var listing = screen(pc).substring(screen(pc).lastIndexOf("/home # ls -l work"));
            assertTrue(listing.contains("new") && !listing.contains("old") && !listing.contains("copy"), listing);
            enter(pc, "lua");
            var result = enter(pc, "local t=thread.create(function() os.sleep(0.1); print(127*3) end); t:join(2)");
            assertTrue(result.contains("\n381\n"), result);
            var boot = enter(pc, "=computer.setBootAddress(computer.getBootAddress())");
            assertTrue(boot.contains("\ntrue\n"), boot);
        }
    }

    @Test
    void binaryTerminalOutputCannotBreakTheNextPrompt() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "lua");
            enter(pc, "print(string.char(255))");
            var result = enter(pc, "=123+4");
            assertTrue(result.contains("\n127\n"), result);
        }
    }

    @Test
    void bootsOriginalShellRunsCommandsAndResumesTheHomeDirectory() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            var boot = installAndBoot(pc);
            assertTrue(boot.contains("OpenOS 1.8.10") && boot.contains("/home #"), boot);
            var files = enter(pc, "ls /bin");
            assertTrue(files.contains("edit.lua") && files.contains("sh.lua"), files);
            enter(pc, "echo testing > note");
            var note = enter(pc, "cat note");
            assertTrue(note.contains("\ntesting\n"), note);
        }
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            var note = enter(pc, "cat /home/note");
            assertTrue(note.contains("\ntesting\n"), note);
        }
    }

    private static void control(Computer pc, int code) {
        pc.key(true, 0, 29);
        pc.key(true, 0, code);
        pc.key(false, 0, code);
        pc.key(false, 0, 29);
        advance(pc, 100);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"exit", " exit  ", "exit()", "os.exit()"})
    void luaExitReturnsCleanlyToTheShell(String command) throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            assertTrue(enter(pc, "lua").endsWith("lua>"));
            var output = enter(pc, command);
            assertTrue(output.endsWith("lua> " + command.stripTrailing() + "\n/home #"), output);
            expect(pc, "echo back", "back\n");
        }
    }

    @Test
    void luaClearKeepsVariablesAndShortcutsRespectReassignment() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "lua");
            enter(pc, "answer=42");
            for (String command : new String[]{"clear", "clear()"}) {
                assertEquals("lua>", enter(pc, command));
                assertTrue(enter(pc, "answer").endsWith("\n42\nlua>"));
            }
            assertTrue(enter(pc, "type(exit)..type(clear)").endsWith("\n\"functionfunction\"\nlua>"));
            enter(pc, "exit,clear=5,6");
            assertTrue(enter(pc, "exit").endsWith("\n5\nlua>"));
            assertTrue(enter(pc, "clear").endsWith("\n6\nlua>"));
            control(pc, 32);
            assertTrue(screen(pc).endsWith("/home #"), screen(pc));
        }
    }

    @Test
    void shellRunsPipesProgramsAndTheEditor() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            var pipe = enter(pc, "echo pipe-test | cat");
            assertTrue(pipe.contains("\npipe-test\n"), pipe);
            var editor = enter(pc, "edit test.lua");
            assertTrue(editor.contains("\"test.lua\" [New File]"), editor);
            pc.paste("print(6 * 7)");
            control(pc, 31); // Ctrl+S
            control(pc, 17); // Ctrl+W
            var result = enter(pc, "lua test.lua");
            assertTrue(result.contains("\n42\n"), result);
            enter(pc, "lua");
            var unicode = enter(pc, "=unicode.sub('aé🐈b', 2, -2)");
            assertTrue(unicode.contains("\n\"é🐈\"\n"), unicode);
            var safe = enter(pc, "=debug.sethook == nil and debug.getregistry == nil and bit32.band(7,3)");
            assertTrue(safe.contains("\n3\n"), safe);
            control(pc, 32); // Ctrl+D
            assertTrue(screen(pc).endsWith("/home #"), screen(pc));
        }
    }

    @Test
    void rebootsWithExtraScreensAndClearsOnlyTemporaryFiles() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            pc.addScreen(2);
            pc.addScreen(3);
            pc.display(1, 1);
            var boot = awaitBoot(pc);
            assertTrue(boot.contains("/home #"), boot);
            enter(pc, "echo ephemeral > /tmp/note");
            var tmp = enter(pc, "cat /tmp/note");
            assertTrue(tmp.contains("\nephemeral\n"), tmp);
            enter(pc, "reboot");
            var restarted = awaitBoot(pc);
            assertTrue(restarted.contains("OpenOS 1.8.10") && restarted.contains("/home #"), restarted);
            var gone = enter(pc, "cat /tmp/note");
            assertTrue(gone.contains("cat: /tmp/note: file not found"), gone);
            enter(pc, "shutdown");
            assertEquals(li.cil.oc.core.runtime.Machine.State.STOPPED, pc.state());
        }
    }

    @Test
    void checksDeviceFiles() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            installAndBoot(pc);
            var gpu = enter(pc, "cat /dev/components/by-type/gpu/0/maxResolution");
            assertTrue(gpu.matches("(?s).*\\n80\\s+25.*"), gpu);
            var screen = enter(pc, "cat /dev/components/by-type/screen/0/keyboards");
            var keyboard = pc.devices().entrySet().stream().filter(e -> e.getValue().equals("keyboard")).findFirst().orElseThrow();
            assertTrue(screen.contains(keyboard.getKey().toString()), screen);
        }
    }

    @Test
    void reportsTime() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            var date = enter(pc, "date");
            assertTrue(date.matches("(?s).*\\n[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9:]{8}\\n.*"), date);
        }
    }

    @Test
    void unsupportedHostOperationsReturnReasonsAndErrorsAreRecoverable() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            var result = enter(pc, "useradd TestUser");
            assertTrue(result.contains("user management unavailable"), result);
            enter(pc, "lua");
            var time = enter(pc, "=os.date('%F %T', 0)");
            assertTrue(time.contains("1970-01-01 00:00:00"), time);
            var failed = enter(pc, "error('recoverable')");
            assertTrue(failed.contains("stack traceback"), failed);
            var good = enter(pc, "=unicode.upper('café')");
            assertTrue(good.contains("CAFÉ"), good);
        }
    }

    @Test
    void refusesAConsoleImageWithoutModifyingIt() throws Exception {
        try (var pc = Computer.open(folder)) {
            advance(pc, 100);
        }
        var path = folder.resolve("computer.bin");
        var saved = Files.readAllBytes(path);
        assertThrows(java.io.IOException.class, () -> {
            try (var ignored = Computer.open(folder, true)) {}
        });
        assertArrayEquals(saved, Files.readAllBytes(path));
    }

    @Test
    void tierOneDiskRetainsHeadPositionAcrossLiveResume() throws Exception {
        try (var pc = Computer.open(folder, true)) {
            awaitBoot(pc);
            enter(pc, "lua");
            var result = enter(pc, "d=require('component').drive; d.readSector(513); print(d.getPlatterCount())");
            assertTrue(result.contains("\n2\n"), result);
        }
        try (var pc = Computer.open(folder, true)) {
            // Sector 1537 shares sector 513's head position on the second platter.
            var result = enter(pc, "os.sleep(0); local now=computer.uptime; local a=now(); d.readSector(1537); " +
                    "local b=now(); d.readSector(1); print(a==b and now()>b)");
            assertTrue(result.contains("\ntrue\n"), result);
        }
    }

    @Test
    void blankDiskAcceptsAnUnknownFormatAndSurvivesReboots() throws Exception {
        var file = folder.resolve("drive.ocdisk");
        try (var pc = Computer.open(folder, true)) {
            assertTrue(pc.devices().containsValue("drive"), "missing raw drive");
            assertTrue(Files.size(file) < 512);
            try (var store = new DiskStore(folder, 1024 * 1024)) {
                assertEquals(java.nio.ByteBuffer.allocate(1024 * 1024), store.load(null));
            }
            awaitBoot(pc);
            enter(pc, "lua");
            enter(pc, "d=require('component').drive; d.writeSector(1,'custom format'); d.writeByte(d.getCapacity(),255)");
            pc.power("restart");
            awaitBoot(pc);
            enter(pc, "lua");
            var result = enter(pc, "=require('component').drive.readSector(1):sub(1,13)");
            assertTrue(result.contains("\n\"custom format\"\n"), result);
            // A Lua-only driver can expose a raw extent as an ordinary OpenOS file.
            enter(pc, "f=require('filesystem'); d=require('component').drive");
            enter(pc, "t={address='custom',exists=function(p) return p=='note' end,open=function() return 1 end}");
            enter(pc, "t.read=function(h,n) return d.readSector(h):sub(1,n) end; t.close=function() end");
            enter(pc, "assert(f.mount(t, '/custom'))");
            var note = enter(pc, "h=assert(f.open('/custom/note')); print(h:read(13)); h:close()");
            assertTrue(note.contains("\ncustom format\n"), note);
        }
        var bytes = Files.readAllBytes(file);
        assertTrue(bytes.length < 1536, "two stored sectors plus metadata");
        try (var store = new DiskStore(folder, 1024 * 1024)) {
            var raw = store.load(null);
            assertEquals(255, Byte.toUnsignedInt(raw.get(raw.capacity() - 1)));
        }
        try (var pc = Computer.open(folder, true)) {
            var result = enter(pc, "=require('component').drive.readByte(1048576)");
            assertTrue(result.contains("\n255\n"), result);
        }
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    @Test
    void liveDriveRestoresOpenHandlesAndRejectsTheWrongImage() throws Exception {
        var file = folder.resolve("drive.ocdisk");
        try (var pc = Computer.open(folder, true)) {
            assertTrue(pc.devices().containsValue("storage"), "missing volume service");
            awaitBoot(pc);
            enter(pc, "lua");
            enter(pc, "c=require('component'); a=assert(c.storage.format(2,64,'test')); v=c.proxy(a); h=assert(v.open('note','w')); v.write(h,'hello')");
        }
        try (var pc = Computer.open(folder, true)) {
            var result = enter(pc, "assert(v.write(h,' world')); v.close(h); print(v.read(v.open('note','r'),20))");
            assertTrue(result.contains("\nhello world\n"),result);
        }
        byte[] wrong = new byte[1024 * 1024];
        Files.write(file, wrong);
        byte[] checkpoint = Files.readAllBytes(folder.resolve("computer.bin"));
        assertThrows(java.io.IOException.class, () -> Computer.open(folder, true));
        assertArrayEquals(wrong, Files.readAllBytes(file));
        assertArrayEquals(checkpoint, Files.readAllBytes(folder.resolve("computer.bin")));
    }
}
