package li.cil.oc.core.lua;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.runtime.ComputerRuntime;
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
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.Adler32;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static org.junit.jupiter.api.Assertions.*;

class DiskFirmwareTest {
    private boolean nativeEngine;
    private UUID temporary;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new RuntimeHost() {
        public long worldTime() { return 0; }
        public Optional<byte[]> load(UUID id, String name) { return Optional.empty(); }
        public void save(UUID id, String name, byte[] data) { fail(); }
    }).architecture("lua", context -> nativeEngine ? new NativeLua(context, temporary)
            : new CobaltArchitecture(context, temporary)).build();
    private final Machine machine = runtime.createMachine("lua", UUID.randomUUID());
    private final Component<Eeprom> chip = new Component<>(Eeprom.TYPE, new Eeprom());

    private void attach(UUID address, Component<?> component) {
        var node = runtime.network().addNode(address, NEIGHBORS);
        node.attach(component, NEIGHBORS);
        machine.node().connect(node);
    }

    private void setup(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        chip.invoke("set", machine, LuaArchitecture.diskFirmware());
        attach(UUID.randomUUID(), chip);
        assertTrue(machine.start());
    }

    @AfterEach void close() { machine.close(); }

    private void writeInit(UUID address, String script) throws Exception {
        var h = machine.node().invoke(address, "open", "/init.lua", "w")[0];
        assertEquals(true, machine.node().invoke(address, "write", h, script)[0]);
        machine.node().invoke(address, "close", h);
    }

    private record Disk(Drive drive, Component<VolumeManager> storage) {}

    private Disk addDisk() {
        var drive = new Drive(64);
        var id = UUID.randomUUID();
        attach(id, new Component<>(Drive.TYPE, drive));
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
        for (int i = 0; machine.state() == Machine.State.RUNNING && i < 200; i++) machine.tick();
        assertEquals(Machine.State.STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
        assertEquals(expected, new String((byte[]) chip.invoke("getData", machine)[0], UTF_8));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bootsWholeDiskAheadOfOtherMedia(boolean nativeEngine) throws Exception {
        setup(nativeEngine);
        var fallback = new UUID(0, 1);
        attach(fallback, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        writeInit(fallback, "error('unexpected fallback')");
        var id = volume(addDisk(), 1, 64, "assert(computer.getBootAddress())");
        expectBoot(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void honorsPreferredPartitionAcrossDrivesAndEmptySlots(boolean nativeEngine) throws Exception {
        setup(nativeEngine);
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
        setup(true);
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
        setup(true);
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
        li.cil.oc.core.component.CallContext host = (name, args) -> false;
        var h = fs.invoke("open", host, "autorun.lua", "w")[0];
        assertEquals(true, fs.invoke("write", host, h, "local f=assert(io.open('/tmp/runs','a')); f:write('x'); f:close()")[0]);
        fs.invoke("close", host, h);
        disk.storage.device().close();
        setup(true);
        for (int i = 0; i < 250; i++) machine.tick();
        assertNull(machine.lastError());
        assertEquals(1, tmp.invoke("size", host, "runs")[0]);
    }

    @Test
    void honorsAlreadyMountedDiskAcrossCheckpoints() throws Exception {
        setup(true);
        var disk = addDisk();
        var id = volume(disk, 1, 64, "assert(computer.getBootAddress())");
        assertEquals(id, disk.storage.invoke("mount", machine, 1, 64)[0]);
        var fallback = new UUID(0, 1);
        attach(fallback, new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        writeInit(fallback, "error('ignored mounted volume')");
        for (int i = 0; i < 100 && machine.state() == Machine.State.RUNNING; i++) {
            machine.tick();
            if (machine.state() != Machine.State.RUNNING) break;
            var image = machine.snapshot();
            var handles = new ByteArrayOutputStream();
            disk.storage.device().writeHandles(machine, new DataOutputStream(handles));
            machine.stop();
            machine.restore(image);
            disk.storage.device().readHandles(machine, new DataInputStream(new ByteArrayInputStream(handles.toByteArray())));
        }
        expectBoot(id);
    }
}
