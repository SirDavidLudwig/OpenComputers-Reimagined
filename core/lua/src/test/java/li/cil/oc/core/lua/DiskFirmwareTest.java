package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.FloppyDisk;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.RuntimeHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.Adler32;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static org.junit.jupiter.api.Assertions.*;

class DiskFirmwareTest {
    private UUID temporary;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new RuntimeHost() {
        public long worldTime() { return 0; }
        public Optional<byte[]> load(UUID id, String name) { return Optional.empty(); }
        public void save(UUID id, String name, byte[] data) { fail(); }
    }).architecture("lua", context -> new LuaArchitecture(context, temporary)).build();
    private final Machine machine = runtime.createMachine("lua", UUID.randomUUID());
    private final Component<Eeprom> chip = new Component<>(Eeprom.TYPE, new Eeprom());

    private final EnergyBuffer devicePower = new EnergyBuffer();
    private String denied;

    // Cut power to the tested media without starving the CPU, test scripts or temporary disk.
    private final CallContext peripheral = new CallContext() {
        public boolean signal(String name, Object... args) { return machine.signal(name, args); }
        public boolean consumeEnergy(double amount) { return devicePower.consume(amount); }
        public double callBudget() { return machine.callBudget(); }
        public void pause(int ticks) { machine.pause(ticks); }
    };

    private <T> Component<T> switched(Component<T> original) {
        var type = original.type();
        var methods = new HashMap<>(type.methods());
        methods.replaceAll((name, op) -> new Callback<>(op.doc(), op.directLimit(), op.access(), (d, c, a) -> {
            // Raw drives draw no transfer energy. Simulate an unavailable sector explicitly.
            if (d instanceof Drive && !devicePower.unlimited()
                    && (name.equals("readSector") || name.equals("writeSector"))) {
                denied = name;
                return new Object[]{null, "not enough energy"};
            }
            var result = op.handler().call(d, peripheral, a);
            if (result != null && result.length == 2 && "not enough energy".equals(result[1])) denied = name;
            return result;
        }));
        return new Component<>(new ComponentType<>(type.name(), methods, type.slotQuarters()), original.device());
    }

    private void attach(UUID address, Component<?> component) {
        var node = runtime.network().addNode(address, NEIGHBORS);
        node.attach(component, NEIGHBORS);
        machine.node().connect(node);
    }

    private void setup() throws Exception {
        chip.invoke("set", machine, LuaArchitecture.diskFirmware());
        attach(UUID.randomUUID(), switched(chip));
        assertTrue(machine.start());
    }

    @AfterEach void close() { machine.close(); }

    private void writeInit(UUID address, String script) throws Exception {
        var h = machine.node().invoke(address, "open", "/init.lua", "w")[0];
        assertEquals(true, machine.node().invoke(address, "write", h, script)[0]);
        machine.node().invoke(address, "close", h);
    }

    private FloppyDisk addFloppy() throws IOException {
        var floppy = new FloppyDisk(BlockDevice.wrap(ByteBuffer.allocate(FloppyDisk.CAPACITY)));
        attach(floppy.address(), switched(new Component<>(MemoryFileSystem.TYPE, floppy.filesystem())));
        return floppy;
    }

    private record Disk(Drive drive, Component<VolumeManager> storage) {}

    private Disk addDisk() {
        var drive = new Drive(64);
        var id = UUID.randomUUID();
        attach(id, switched(new Component<>(Drive.TYPE, drive)));
        var storage = new Component<>(VolumeManager.TYPE, new VolumeManager(runtime.network(), machine.node(), id));
        attach(UUID.randomUUID(), storage);
        return new Disk(drive, storage);
    }

    private String volume(Disk disk, int first, int count, String script) throws Exception {
        String id = (String) disk.storage.invoke("format", machine, first, count)[0];
        writeInit(UUID.fromString(id), script);
        disk.storage.device().close();
        return id;
    }

    private static ByteBuffer table(int first, int count) {
        return ByteBuffer.allocate(512).putInt(0x4f435054).put((byte) 1).putInt(first).putInt(count);
    }

    private void save(Disk disk, ByteBuffer table) throws Exception {
        var checksum = new Adler32();
        checksum.update(table.array(), 0, 508);
        table.putInt(508, (int) checksum.getValue());
        new Component<>(Drive.TYPE, disk.drive).invoke("writeSector", machine, 1, table.array());
    }

    private void expectBoot(String expected) throws Exception {
        for (int i = 0; running() && i < 200; i++) machine.tick();
        assertEquals(Machine.State.STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
        assertEquals(expected, new String((byte[]) chip.invoke("getData", machine)[0], UTF_8));
    }

    private boolean running() {
        return machine.state() == Machine.State.RUNNING || machine.state() == Machine.State.SLEEPING;
    }

    private void runUntilHalted() {
        for (int i = 0; running() && i < 500; i++) machine.tick();
    }

    @ParameterizedTest
    @ValueSource(strings = {"drive", "installer", "bootstrap"})
    void deniedBootReadsReportPowerFailure(String stage) throws Exception {
        if (stage.equals("drive")) addDisk();
        else {
            var installer = UUID.randomUUID();
            attach(installer, switched(OpenOS.installer()));
            chip.invoke("setData", machine, installer.toString());
        }
        setup();
        // The bootstrap case can afford init.lua alone. The boot library needs a full 2 KiB read.
        devicePower.configure(1, stage.equals("bootstrap") ? 0.1 : 0, false);
        runUntilHalted();
        assertEquals(stage.equals("drive") ? "readSector" : "read", denied);
        if (stage.equals("bootstrap")) assertTrue(devicePower.stored() < 0.1, "init.lua must be read first");
        assertEquals(Machine.State.CRASHED, machine.state());
        assertTrue(machine.lastError().getMessage().contains("not enough energy"), () -> machine.lastError().toString());
    }

    @Test
    void deniedBootAddressChangeStopsBeforeRunningTheInstaller() throws Exception {
        attach(UUID.randomUUID(), switched(OpenOS.installer()));
        setup();
        devicePower.configure(1, 1, false);
        runUntilHalted();
        assertEquals("setData", denied);
        assertEquals(Machine.State.CRASHED, machine.state());
        assertTrue(machine.lastError().getMessage().contains("not enough energy"), () -> machine.lastError().toString());
        assertArrayEquals(new byte[0], (byte[]) chip.invoke("getData", machine)[0]);
    }

    private void checkOpenOS(String script) throws Exception {
        temporary = UUID.randomUUID();
        attach(temporary, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(8192)));
        var supply = new ComponentType<EnergyBuffer>("supply", Map.of(
                "set", new Callback<>("Supply device power", (d,c,a) -> {
                    d.configure(1, 0, a.checkBoolean(0));
                    return null;
                })));
        attach(UUID.randomUUID(), new Component<>(supply, devicePower));
        var boot = UUID.randomUUID();
        var system = new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024));
        attach(boot, system);
        chip.invoke("setData", machine, boot.toString());
        setup();
        var file = system.invoke("open", machine, "boot/99_power.lua", "w")[0];
        assertEquals(true, system.invoke("write", machine, file, """
                local component = require("component")
                local power = component.supply.set
                local function denied(result, reason)
                  assert(not result and reason == "not enough energy", tostring(reason or result))
                end
                """ + script + "\nrequire('computer').shutdown()")[0]);
        system.invoke("close", machine, file);
        runUntilHalted();
        assertEquals(Machine.State.STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
        assertNotNull(denied, "OpenOS must reach the denied device operation");
    }

    @Test
    void partitionReadAndUpdatePropagateDeniedAccessWithoutChangingTheTable() throws Exception {
        var disk = addDisk();
        checkOpenOS("""
                local p = require("partition")
                local disk = assert(p.read())
                power(false)
                denied(p.read())
                denied(p.init(disk))
                disk.drive.readSector = function() return disk.raw end
                denied(p.init(disk))
                assert(disk.kind == "blank")
                """);
        assertArrayEquals(new byte[64 * Drive.SECTOR], disk.drive.image());
    }

    @Test
    void discoveryStopsWhenPowerIsLostAfterReadingThePartitionTable() throws Exception {
        var disk = addDisk();
        save(disk, table(2, 32));
        checkOpenOS("""
                local p = require("partition")
                local disk = assert(p.read())
                p.read = function() return disk end
                power(false)
                denied(p.discover(disk.storage))
                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0"})
    void installerStopsWhenItsBlankDriveScanOrFormatProbeIsDenied(String index) throws Exception {
        addDisk();
        checkOpenOS("""
                local p = require("partition")
                local disk = assert(p.read())
                disk.sectors = 2048
                p.read = function() return disk end
                local message
                io.stderr = {write = function(_, text) message = text end}
                io.stdout = {tty = false}
                print = function() end
                power(false)
                assert(loadfile("/bin/install.lua"))(%s)
                assert(message and message:find("not enough energy"), message)
                """.formatted(index.isEmpty() ? "" : "'0'"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void installerReportsFailureToSaveTheBootAddress(boolean mounted) throws Exception {
        addDisk();
        checkOpenOS("""
                local computer = require("computer")
                local fs = require("filesystem")
                local previous, set = computer.getBootAddress(), computer.setBootAddress
                local attempted = false
                computer.setBootAddress = function(address)
                  attempted = true
                  power(false)
                  return set(address)
                end
                local message
                io.stderr = {write = function(_, text) message = text end}
                io.stdout = {tty = false}
                print = function() end
                local install = assert(loadfile("/bin/install.lua"))
                if %s then
                  assert(fs.makeDirectory("/minimal"))
                  local prop = assert(io.open("/minimal/.prop", "w"))
                  assert(prop:write("{setboot=true}"))
                  assert(prop:close())
                  assert(fs.copy("/init.lua", "/minimal/init.lua"))
                  io.write = function() end
                  io.read = function() return "y" end
                  install("--from=/minimal", "--to=/tmp")
                else
                  fs.get("/").list = function() return {"init.lua"} end
                  install("0")
                end
                assert(attempted, "expected an EEPROM write")
                assert(message and message:find("not enough energy"), message or "missing EEPROM error")
                assert(computer.getBootAddress() == previous)
                """.formatted(mounted));
    }

    @ParameterizedTest
    @ValueSource(strings = {"seek", "close", "flush"})
    void bufferedWritesReportPowerFailuresAndOnlyRetryPendingData(String operation) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local file = assert(io.open("/disk/test", "a"))
                file:setvbuf("full", 3)
                assert(file:write("abc"))
                assert(file:write("def"))
                power(false)
                denied(file:%s())
                assert(fs.size("/disk/test") == 3)
                assert(file.closed == ("%s" == "close"))
                if not file.closed then
                  power(true)
                  assert(file:flush())
                  assert(file:close())
                  local input = assert(io.open("/disk/test"))
                  assert(input:read("*a") == "abcdef")
                  input:close()
                end
                """.formatted(floppy.address(), operation, operation));
    }

    @ParameterizedTest
    @ValueSource(strings = {"'*n'", "3"})
    void retryAfterDeniedReadIncludesTheBufferedPrefix(String format) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                assert(require("filesystem").mount("%s", "/disk"))
                local file = assert(io.open("/disk/test", "w"))
                assert(file:write("X123"))
                assert(file:close())
                local input = assert(io.open("/disk/test"))
                input:setvbuf("full", 3)
                assert(input:read(1) == "X")
                power(false)
                denied(input:read(%s))
                power(true)
                local expected = %s == 3 and "123" or 123
                assert(input:read(%s) == expected)
                input:close()
                """.formatted(floppy.address(), format, format, format));
    }

    @Test
    void bootsWholeDiskAheadOfOtherMedia() throws Exception {
        setup();
        var fallback = new UUID(0, 1);
        attach(fallback, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        writeInit(fallback, "error('unexpected fallback')");
        var id = volume(addDisk(), 1, 64, "assert(computer.getBootAddress())");
        expectBoot(id);
    }

    @Test
    void installerRememberedByOlderBiosDoesNotOverrideBootableHdd() throws Exception {
        setup();
        var installer = UUID.randomUUID();
        attach(installer, OpenOS.installer());
        chip.invoke("setData", machine, installer.toString());
        var id = volume(addDisk(), 1, 64, "assert(computer.getBootAddress())");
        expectBoot(id);
        assertEquals(0, machine.floppyAccesses());
    }

    @Test
    void missingPreferredPartitionKeepsItsPlaceDuringFloppyFallback() throws Exception {
        setup();
        var preferred = UUID.randomUUID().toString();
        var fallback = addFloppy().address();
        writeInit(fallback, "assert(computer.getBootAddress() == '" + fallback + "')");
        chip.invoke("setData", machine, preferred);
        expectBoot(preferred);
    }

    @Test
    void writableFloppyFallbackWithAnotherBlankHddIsAlsoTemporary() throws Exception {
        setup();
        addDisk();
        var preferred = UUID.randomUUID().toString();
        var floppy = addFloppy().address();
        writeInit(floppy, "assert(computer.getBootAddress() == '" + floppy + "')");
        chip.invoke("setData", machine, preferred);
        expectBoot(preferred);
    }

    @Test
    void honorsPreferredPartitionAcrossDrivesAndEmptySlots() throws Exception {
        setup();
        volume(addDisk(), 1, 64, "error('wrong drive')");
        var disk = addDisk();
        volume(disk, 2, 12, "error('wrong partition')");
        var id = volume(disk, 14, 51, "assert(computer.getBootAddress())");
        save(disk, table(2, 12).position(61).putInt(14).putInt(51));
        chip.invoke("setData", machine, id);
        expectBoot(id);
    }

    @Test
    void skipsBrokenPreferredInitAndExcludesTemporaryMedia() throws Exception {
        temporary = new UUID(0, 1);
        setup();
        var broken = new UUID(0, 2);
        var fallback = new UUID(0, 3);
        for (var id : new UUID[]{temporary, broken, fallback}) {
            attach(id, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        }
        writeInit(temporary, "error('booted tmp')");
        writeInit(broken, "invalid !?");
        writeInit(fallback, "return");
        chip.invoke("setData", machine, broken.toString());
        expectBoot(fallback.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"checksum", "version", "overlap", "pastEnd", "incomplete", "header", "overflow"})
    void invalidTableCannotExposeEvenItsFirstValidPartition(String fault) throws Exception {
        setup();
        var disk = addDisk();
        var id = volume(disk, 2, 12, "error('mounted untrusted partition')");
        var data = table(2, 12);
        switch (fault) {
            case "version" -> data.put(4, (byte) 2);
            case "overlap" -> data.putInt(13).putInt(8);
            case "pastEnd" -> data.putInt(64).putInt(2);
            case "incomplete" -> data.putInt(14).putInt(0);
            case "header" -> data.putInt(1).putInt(1);
            case "overflow" -> data.putInt(14).putInt(-1);
        }
        save(disk, data);
        if (fault.equals("checksum")) new Component<>(Drive.TYPE, disk.drive).invoke("writeByte", machine, 400, 7);
        var before = disk.drive.image();
        var fallback = UUID.randomUUID();
        attach(fallback, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        writeInit(fallback, "return");
        chip.invoke("setData", machine, id);
        expectBoot(fallback.toString());
        assertNull(machine.device(UUID.fromString(id)));
        assertArrayEquals(before, disk.drive.image());
    }

    @Test
    void bootDiscoveryRunsEachVolumesAutorunOnlyOnce() throws Exception {
        temporary = UUID.randomUUID();
        var tmp = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(8192));
        attach(temporary, tmp);
        var boot = UUID.randomUUID();
        attach(boot, new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024)));
        var disk = addDisk();
        var id = (String) disk.storage.invoke("format", machine, 1, 64)[0];
        var fs = new Component<>(MemoryFileSystem.TYPE, (MemoryFileSystem)machine.device(UUID.fromString(id)));
        CallContext host = (name, args) -> false;
        var h = fs.invoke("open", host, "autorun.lua", "w")[0];
        assertEquals(true, fs.invoke("write", host, h, "local f=assert(io.open('/tmp/runs','a')); f:write('x'); f:close()")[0]);
        fs.invoke("close", host, h);
        disk.storage.device().close();
        setup();
        for (int i = 0; i < 250; i++) machine.tick();
        assertNull(machine.lastError());
        assertEquals(1, tmp.invoke("size", host, "runs")[0]);
    }

    @Test
    void honorsAlreadyMountedDiskAcrossCheckpoints() throws Exception {
        setup();
        var disk = addDisk();
        var id = volume(disk, 1, 64, "assert(computer.getBootAddress())");
        assertEquals(id, disk.storage.invoke("mount", machine, 1, 64)[0]);
        var fallback = new UUID(0, 1);
        attach(fallback, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        writeInit(fallback, "error('ignored mounted volume')");
        for (int i = 0; i < 100 && running(); i++) {
            machine.tick();
            if (!running()) break;
            var image = machine.snapshot();
            var handles = new ByteArrayOutputStream();
            disk.storage.device().writeHandles(machine, new DataOutputStream(handles));
            machine.stop();
            machine.restore(image);
            disk.storage.device().readHandles(machine, new DataInputStream(new ByteArrayInputStream(handles.toByteArray())));
        }
        expectBoot(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"copy", "rename", "cp", "mv", "cp -u", "write"})
    void powerLossDuringCopyKeepsBothFilesAndAllowsARetry(String operation) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local op = "%s"
                local src = op == "write" and "/tmp/source" or "/disk/source"
                local dst = (op == "write" or op == "cp -u") and "/disk/target" or "/tmp/target"
                local function put(path, value)
                  local file = assert(fs.open(path, "w"))
                  assert(file:write(value))
                  assert(file:close())
                end
                local function get(path)
                  local file = assert(fs.open(path, "r"))
                  local data = assert(file:read(1024))
                  assert(file:close())
                  return data
                end
                put(src, "new data")
                put(dst, "old data")
                local message
                io.stderr = {write = function(_, text) message = text end}
                local function transfer()
                  if op == "copy" or op == "write" then return fs.copy(src, dst) end
                  if op == "rename" then return fs.rename(src, dst) end
                  if op == "cp -u" then return assert(loadfile("/bin/cp.lua"))("-u", src, dst) end
                  return assert(loadfile("/bin/" .. op .. ".lua"))(src, dst)
                end
                power(false)
                local ok, reason = transfer()
                if type(ok) == "number" then
                  assert(ok == 1 and message and message:find("not enough energy"), message or ok)
                else
                  denied(ok, reason)
                end
                power(true)
                assert(get(src) == "new data")
                assert(get(dst) == "old data")
                local retried = transfer()
                assert(retried == true or retried == 0)
                assert(get(dst) == "new data")
                assert(fs.exists(src) == (op ~= "rename" and op ~= "mv"))
                """.formatted(floppy.address(), operation));
    }

    @Test
    void deniedSecondChunkDoesNotLeaveAPartialFileOrDeleteADeviceStream() throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local source = assert(fs.open("/disk/input", "w"))
                assert(source:write(string.rep("x", 1025)))
                source:close()
                local disk = fs.get("/disk/input")
                local read, count = disk.read, 0
                disk.read = function(...)
                  count = count + 1
                  if count == 2 then power(false) end
                  return read(...)
                end
                denied(fs.rename("/disk/input", "/tmp/new"))
                assert(count == 2 and not fs.exists("/tmp/new"))
                assert(fs.size("/disk/input") == 1025)
                local opened, removed = false, false
                assert(fs.mount({
                  address = "stream",
                  exists = function() return true end,
                  isDirectory = function() return false end,
                  open = function() opened = true return 1 end,
                  close = function() return true end,
                  remove = function() removed = true end
                }, "/stream"))
                denied(fs.copy("/disk/input", "/stream/sink"))
                assert(not removed, "existing stream removed after denied read")
                assert(not opened, "existing stream opened after denied first read")
                """.formatted(floppy.address()));
    }

    @Test
    void renameIntoAnEepromStreamKeepsTheSourceWhenProgrammingIsDeniedOnClose() throws Exception {
        checkOpenOS("""
                local fs = require("filesystem")
                local target = "/dev/components/by-address/" .. component.eeprom.address .. "/data"
                assert(fs.exists(target), target)
                local old = component.eeprom.getData()
                local file = assert(fs.open("/tmp/boot", "w"))
                assert(file:write("boot"))
                file:close()
                power(false)
                denied(fs.rename("/tmp/boot", target))
                assert(fs.exists("/tmp/boot"))
                assert(component.eeprom.getData() == old)
                power(true)
                assert(fs.rename("/tmp/boot", target))
                assert(not fs.exists("/tmp/boot"))
                assert(component.eeprom.getData() == "boot")
                """);
    }

    @Test
    void installerRefusesAnUnreadablePropertiesFile() throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local file = assert(io.open("/disk/.prop", "w"))
                assert(file:write("{setboot=true}"))
                assert(file:close())
                local install = assert(loadfile("/bin/install.lua"))
                local message
                io.stderr = {write = function(_, text) message = text end}
                io.read = function() error("should not start installing") end
                power(false)
                assert(install("--from=/disk", "--to=/tmp") == 1)
                assert(message and message:find("not enough energy"), tostring(message))
                """.formatted(floppy.address()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void flashPreservesBothFirmwareAndBackupOnDiskFailure(boolean backup) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local backup = %s
                local path = "/disk/bios"
                local old = component.eeprom.get()
                local file = assert(io.open(path, "wb"))
                assert(file:write("original"))
                assert(file:close())
                local flash = assert(loadfile("/bin/flash.lua"))
                local message
                io.stderr = {write = function(_, text) message = text end}
                -- Simulate power returning during the user's confirmation prompt.
                io.write = function() end
                io.read = function() power(true) return "y" end
                power(false)
                local code
                if backup then code = flash("-qr", path) else code = flash(path, "test") end
                power(true)
                assert(component.eeprom.get() == old, "flashed unreadable image")
                local saved = assert(io.open(path, "rb"))
                assert(saved:read("*a") == "original", "lost prior backup")
                saved:close()
                assert(code == 1 and message and message:find("not enough energy"), message or "no error")
                if backup then
                  assert(not flash("-qr", path))
                  saved = assert(io.open(path, "rb"))
                  assert(saved:read("*a") == old)
                  saved:close()
                else
                  assert(not flash("-q", path))
                  assert(component.eeprom.get() == "original")
                end
                """.formatted(floppy.address(), backup));
    }

    @ParameterizedTest
    @ValueSource(strings = {"backup", "write"})
    void editorSaveRetainsTheOriginalAndRetriesAfterPowerLoss(String stage) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs, term, keys = require("filesystem"), require("term"), require("keyboard")
                assert(fs.mount("%s", "/disk"))
                local path, stage = "/disk/note", "%s"
                local f = assert(io.open(path, "w"))
                assert(f:write("original"))
                assert(f:close())
                local function contents()
                  local input = assert(io.open(path))
                  local value = assert(input:read("*a"))
                  input:close()
                  return value
                end
                local x, y, status, step = 1, 1, "", 0
                term.isAvailable = function() return true end
                term.getGlobalArea = function() return 1, 1, 80, 25 end
                term.getCursor = function() return x, y end
                term.setCursor = function(cx, cy) x, y = cx, cy end
                term.clear = function() end
                term.setCursorBlink = function() end
                term.keyboard = function() return "keys" end
                term.gpu = function() return {set = function(col, row, text)
                  if col == 1 and row == 25 then status = text end
                end} end
                keys.isControlDown = function() return true end
                keys.isShiftDown = function() return false end
                keys.isAltDown = function() return false end
                local disk = fs.get(path)
                local write = disk.write
                disk.write = function(handle, data)
                  if step == 2 and stage == "write" and data == "new original" then power(false) end
                  return write(handle, data)
                end
                term.pull = function()
                  step = step + 1
                  if step == 1 then return "clipboard", "keys", "new " end
                  if step == 2 then
                    if stage == "backup" then power(false) end
                    return "key_down", "keys", 19, keys.keys.s
                  end
                  if step == 3 then
                    power(true)
                    assert(status:find("not enough energy"), status)
                    assert(contents() == "original", "failed save damaged the original")
                    return "key_down", "keys", 19, keys.keys.s
                  end
                  assert(step == 4 and status:find("written"), status)
                  return "key_down", "keys", 23, keys.keys.w
                end
                assert(loadfile("/bin/edit.lua"))(path)
                assert(step == 4 and contents() == "new original")
                """.formatted(floppy.address(), stage));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void autorunRemainsDisabledWhenItsSettingsCannotBeReadOrUpdated(boolean update) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/etc"))
                local path = "/etc/filesystem.cfg"
                local file = assert(io.open(path, "w"))
                assert(file:write("autorun=false -- custom"))
                assert(file:close())
                power(false)
                if %s then denied(fs.setAutorunEnabled(true)) end
                assert(not fs.isAutorunEnabled(), "autorun enabled after a denied operation")
                power(true)
                assert(not fs.isAutorunEnabled())
                local input = assert(io.open(path))
                assert(input:read("*a") == "autorun=false -- custom")
                input:close()
                assert(fs.setAutorunEnabled(true))
                assert(fs.isAutorunEnabled())
                input = assert(io.open(path))
                assert(input:read("*a") == "autorun=true")
                input:close()
                """.formatted(floppy.address(), update));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void editorPowerLossNeitherReplacesConfigNorLeavesAnEmptyDefault(boolean existing) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs, term = require("filesystem"), require("term")
                assert(fs.mount("%s", "/etc"))
                local path, existing = "/etc/edit.cfg", %s
                if existing then
                  local file = assert(io.open(path, "w"))
                  assert(file:write("keybinds={}"))
                  assert(file:close())
                end
                term.isAvailable = function() return true end
                term.clear = function() end
                term.setCursorBlink = function() end
                term.gpu = function() return {} end
                term.getGlobalArea = function() error("config loaded", 0) end
                local edit = assert(loadfile("/bin/edit.lua"))
                local function loadConfig()
                  local ok, reason = pcall(edit, "/tmp/new")
                  assert(not ok and reason == "config loaded", reason)
                end
                power(false)
                loadConfig()
                assert(fs.exists(path) == existing)
                power(true)
                loadConfig()
                local input = assert(io.open(path))
                local contents = assert(input:read("*a"))
                input:close()
                if existing then assert(contents == "keybinds={}")
                else assert(contents:find("keybinds=")) end
                """.formatted(floppy.address(), existing));
    }

    @Test
    void deviceStreamCannotCommitPartialFirmwareIfPowerReturnsDuringClose() throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/disk"))
                local path = "/disk/bios"
                local target = "/dev/components/by-address/" .. component.eeprom.address .. "/contents"
                local old = component.eeprom.get()
                local file = assert(fs.open(path, "wb"))
                local bios = string.rep("x", 1100)
                assert(file:write(bios))
                file:close()
                local disk = fs.get(path)
                local read, count = disk.read, 0
                disk.read = function(...)
                  count = count + 1
                  if count == 2 then power(false) end
                  local bytes, reason = read(...)
                  if count == 2 then power(true) end
                  return bytes, reason
                end
                denied(fs.rename(path, target))
                assert(count == 2 and fs.exists(path))
                assert(component.eeprom.get() == old, "partial firmware committed")
                assert(fs.copy(path, target))
                assert(component.eeprom.get() == bios)
                """.formatted(floppy.address()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hostname", "rc", "labels"})
    void settingsCommandsKeepTheirOldFilesOnDeniedWrites(String command) throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/etc"))
                local command = "%s"
                local path = "/etc/" .. (command == "rc" and "rc.cfg" or command)
                local old = command == "rc" and "enabled = {}" or "original"
                local file = assert(io.open(path, "w"))
                assert(file:write(old))
                assert(file:close())
                local disk = fs.get(path)
                local write = disk.write
                local message
                io.stderr = {write = function(_, first, reason) message = first .. (reason or "") end}
                local function invoke()
                  if command == "labels" then
                    return dofile("/lib/core/device_labeling.lua").saveRule({{label="new"}},path)
                  end
                  return assert(loadfile("/bin/"..command..".lua"))("new", "enable")
                end
                require("rc").loaded.new = {}
                disk.write = function(...) power(false) return write(...) end
                local code, reason = invoke()
                power(true)
                disk.write = write
                local function contents()
                  local input = assert(io.open(path))
                  local data = input:read("*a")
                  input:close()
                  return data
                end
                assert(contents() == old, "settings lost")
                if command == "labels" then denied(code, reason)
                else assert(code == 1 and message:find("not enough energy"), message) end
                invoke()
                assert(contents():find("new"))
                """.formatted(floppy.address(), command));
    }

    @Test
    void failedSettingsReadsPreserveTheLastKnownHostnameAndDeviceLabels() throws Exception {
        var floppy = addFloppy();
        checkOpenOS("""
                local fs = require("filesystem")
                assert(fs.mount("%s", "/etc"))
                local labels = dofile("/lib/core/device_labeling.lua")
                local device = {address = "example", label = "saved"}
                labels.saveRule({device}, "/etc/labels.lua")
                labels.loadRules("/etc")
                assert(labels.getDeviceLabel(device) == "saved")
                local hostname = assert(loadfile("/bin/hostname.lua"))
                hostname("saved")
                assert(os.getenv("HOSTNAME") == "saved")
                local message
                io.stderr = {write = function(_, text) message = text end}
                power(false)
                assert(hostname("--update") == 1 and message:find("not enough energy"))
                assert(os.getenv("HOSTNAME") == "saved")
                local ok, reason = pcall(labels.loadRules, "/etc")
                assert(not ok and reason:find("not enough energy"), tostring(reason))
                assert(labels.getDeviceLabel(device) == "saved")
                """.formatted(floppy.address()));
    }
}
