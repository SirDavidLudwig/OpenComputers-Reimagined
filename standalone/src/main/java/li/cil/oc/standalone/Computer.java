package li.cil.oc.standalone;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.WiredModem;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.RuntimeHost;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.CRC32;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;
import static li.cil.oc.core.network.Visibility.*;

final class Computer implements RuntimeHost, AutoCloseable {
    private static final int CAPACITY = 1024 * 1024;
    private static final int LEGACY = 0x4f435301;
    private static final int FORMAT = 0x4f435302; // OCS v2
    private static final CallContext HOST = (name, args) -> false;

    private final Path file;
    private final FileChannel lock;
    private final UUID id;
    private final Eeprom chip;
    private final MemoryFileSystem disk;
    private final ComputerRuntime runtime;
    private final Machine machine;
    private final Keyboard keyboard;
    private ComponentNetwork.Node screenNode;
    private ComponentNetwork.Node gpuNode;
    private DisplayTier screenTier = DisplayTier.TWO;
    private DisplayTier gpuTier = DisplayTier.TWO;
    private TextScreen screen;
    private long ticks;
    private long started;
    private byte[] saved;
    private String saveError = "";

    static Computer open(Path folder) throws Exception {
        Files.createDirectories(folder);
        var lock = FileChannel.open(folder.resolve("computer.lock"), CREATE, WRITE);
        try {
            try {
                if (lock.tryLock() == null) throw new IOException("Computer is already open");
            } catch (OverlappingFileLockException e) {
                throw new IOException("Computer is already open", e);
            }
            return new Computer(folder.resolve("computer.bin"), lock);
        } catch (Exception e) {
            lock.close();
            throw e;
        }
    }

    private Computer(Path file, FileChannel lock) throws Exception {
        this.file = file;
        this.lock = lock;
        if (Files.notExists(file)) {
            id = UUID.randomUUID();
            chip = new Eeprom();
            disk = new MemoryFileSystem(CAPACITY);
            new Component<>(Eeprom.TYPE, chip).invoke("set", HOST, LuaArchitecture.diskFirmware());
            installConsole(false);
            saveDevices();
        } else {
            // Even 2048 maximum-length paths, the full disk and the EEPROM fit in 8 MiB.
            try (var stream = Files.newInputStream(file)) {
                saved = stream.readNBytes(8 * CAPACITY);
                if (stream.read() != -1) throw new IOException("Oversized computer image");
                int length = saved.length - Integer.BYTES;
                var crc = new CRC32();
                if (length < 0) throw new IOException("Truncated computer image");
                crc.update(saved, 0, length);
                if ((int) crc.getValue() != ByteBuffer.wrap(saved).getInt(length)) {
                    throw new IOException("Damaged computer image");
                }
            }
            try (var in = new DataInputStream(new ByteArrayInputStream(saved, 0, saved.length - Integer.BYTES))) {
                int version = in.readInt();
                if (version != FORMAT && version != LEGACY) throw new IOException("Unknown computer image");
                id = new UUID(in.readLong(), in.readLong());
                if (version == FORMAT) {
                    try {
                        screenTier = tier(in.readUnsignedByte());
                        gpuTier = tier(in.readUnsignedByte());
                    } catch (IllegalArgumentException e) {
                        throw new IOException("Invalid display hardware", e);
                    }
                }
                int length = in.readInt();
                if (length < 0 || length > 8192) throw new IOException("Invalid EEPROM size");
                chip = Eeprom.restore(in.readNBytes(length));
                disk = MemoryFileSystem.restore(CAPACITY, in.readAllBytes());
                if (version == LEGACY) installConsole(true);
            }
        }
        runtime = ComputerRuntime.builder(this).architecture("lua", context -> {
            started = ticks;
            return new LuaArchitecture(context);
        }).build();
        machine = runtime.createMachine("lua", id);
        attach(Eeprom.TYPE, chip);
        attach(MemoryFileSystem.TYPE, disk);
        installDisplay();
        var keys = node("keyboard");
        keyboard = new Keyboard(keys);
        keys.attach(new Component<>(Keyboard.TYPE, keyboard), NEIGHBORS);
        var modem = node("modem");
        modem.attach(new Component<>(WiredModem.TYPE, new WiredModem(modem)), NEIGHBORS);
        power("start");
    }

    private void installConsole(boolean upgrade) throws Exception {
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        byte[] script;
        try (var in = Computer.class.getResourceAsStream("/init.lua")) {
            if (in == null) throw new IOException("Missing init.lua");
            script = in.readAllBytes();
        }
        if (upgrade) {
            // Nonzero backgrounds render white in one-bit mode. Only patch the exact stock v1 file.
            var prior = new String(script, UTF_8).replace("gpu.setBackground(0x000000)",
                    "gpu.setBackground(0x0a1012)").replace("0x44ee88", "0x73efba").getBytes(UTF_8);
            if (!fs.invoke("size", HOST, "/init.lua")[0].equals(prior.length)) return;
            var handle = fs.invoke("open", HOST, "/init.lua", "r")[0];
            try {
                var contents = new ByteArrayOutputStream();
                while (fs.invoke("read", HOST, handle, 2048)[0] instanceof byte[] chunk) contents.write(chunk);
                if (!Arrays.equals(prior, contents.toByteArray())) return;
            } finally {
                fs.invoke("close", HOST, handle);
            }
        }
        var handle = fs.invoke("open", HOST, "/init.lua", "w")[0];
        if (!Boolean.TRUE.equals(fs.invoke("write", HOST, handle, script)[0])) {
            throw new IOException("Cannot install init.lua");
        }
        fs.invoke("close", HOST, handle);
    }

    private static DisplayTier tier(int level) {
        if (level < 1 || level > DisplayTier.values().length) throw new IllegalArgumentException("Invalid tier");
        return DisplayTier.values()[level - 1];
    }

    int screenTier() { return screenTier.ordinal() + 1; }
    int gpuTier() { return gpuTier.ordinal() + 1; }

    private void installDisplay() {
        screen = new TextScreen(screenTier);
        screenNode = attach(TextScreen.TYPE, screen);
        gpuNode = attach(GraphicsCard.TYPE, new GraphicsCard(gpuTier));
    }

    void display(int monitor, int graphics) {
        var nextScreen = tier(monitor);
        var nextGpu = tier(graphics);
        if (screenTier == nextScreen && gpuTier == nextGpu) return;
        boolean restart = running();
        machine.stop();
        screenNode.remove();
        gpuNode.remove();
        screenTier = nextScreen;
        gpuTier = nextGpu;
        installDisplay();
        checkpoint();
        if (restart) machine.start();
    }

    private ComponentNetwork.Node node(String name) {
        var address = UUID.nameUUIDFromBytes((id + "/" + name).getBytes(UTF_8));
        var node = runtime.network().addNode(address, NETWORK);
        machine.node().connect(node);
        return node;
    }

    private <T> ComponentNetwork.Node attach(ComponentType<T> type, T device) {
        var node = node(type.name());
        node.attach(new Component<>(type, device), NEIGHBORS);
        return node;
    }

    Machine.State state() { return machine.state(); }
    String address() { return id.toString(); }
    TextScreen screen() { return screen; }
    Map<UUID, String> devices() { return machine.node().components(); }
    long uptime() { return running() ? (ticks - started) / 20 : 0; }
    String error() {
        return machine.lastError() == null ? saveError : machine.lastError().toString();
    }

    boolean running() {
        return state() == Machine.State.RUNNING || state() == Machine.State.SLEEPING;
    }

    void tick() {
        ticks++;
        boolean wasRunning = running();
        machine.tick();
        if (ticks % 100 == 0 || (wasRunning && !running())) checkpoint();
    }

    void key(boolean down, int character, int code) {
        if (!running()) throw new IllegalStateException("Computer is off");
        if (down) keyboard.keyDown(character, code);
        else keyboard.keyUp(character, code);
    }

    void paste(String text) {
        if (!running()) throw new IllegalStateException("Computer is off");
        keyboard.paste(text);
    }

    void power(String action) {
        switch (action) {
            case "stop", "restart" -> {
                machine.stop();
                checkpoint();
                if (action.equals("stop")) return;
            }
            case "start" -> { if (running()) return; }
            default -> throw new IllegalArgumentException("Unknown power action");
        }
        machine.start();
    }

    private void checkpoint() {
        try {
            saveDevices();
            saveError = "";
        } catch (IOException e) {
            saveError = "Disk save failed. " + e.getMessage();
        }
    }

    private void saveDevices() throws IOException {
        var bytes = new ByteArrayOutputStream();
        var crc = new CRC32();
        var out = new DataOutputStream(new java.util.zip.CheckedOutputStream(bytes, crc));
        out.writeInt(FORMAT);
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
        out.writeByte(screenTier());
        out.writeByte(gpuTier());
        byte[] firmware = chip.snapshot();
        out.writeInt(firmware.length);
        out.write(firmware);
        out.write(disk.snapshot());
        out.writeInt((int) crc.getValue());
        byte[] image = bytes.toByteArray();
        if (Arrays.equals(saved, image)) return;
        Path temp = Files.createTempFile(file.getParent(), "computer-", ".tmp");
        try {
            Files.write(temp, image);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            saved = image;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override public long worldTime() { return ticks; }
    @Override public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
    @Override public void save(UUID computer, String architecture, byte[] data) throws IOException {
        throw new IOException("Live Lua snapshots are unavailable");
    }

    @Override
    public void close() throws IOException {
        try (lock) {
            machine.close();
            saveDevices();
        }
    }
}
