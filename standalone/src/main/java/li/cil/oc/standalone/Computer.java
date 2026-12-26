package li.cil.oc.standalone;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.DeviceImage;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.DrivePerformance;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.device.WiredModem;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.lua.OpenOS;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.ExecutionContext;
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
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.CRC32;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;
import static li.cil.oc.core.network.Visibility.*;

final class Computer implements RuntimeHost, AutoCloseable {
    private static final int CAPACITY = 1024 * 1024;
    private static final int LEGACY = 0x4f435301;
    private static final int SINGLE_SCREEN = 0x4f435302;
    private static final int FORMAT = 0x4f435303;
    private static final int OPEN_OS = 0x4f435304;
    private static final int LIVE = 0x4f435305;
    private static final int LIVE_OS = 0x4f435306;
    private static final int LIVE_GPU = 0x4f435307;
    private static final int LIVE_GPU_OS = 0x4f435308;
    private static final int OPEN_OS_DRIVE = 0x4f435309;
    private static final int LIVE_DRIVE_HEAD_OS = 0x4f43530b;
    private static final int MAX_IMAGE = 24 * CAPACITY;
    private MemoryFileSystem temporary;
    private final ComponentNetwork.Node modemNode;
    static final int MAX_SCREENS = 8;
    private static final CallContext HOST = (name, args) -> false;

    private final Path file;
    final boolean openOS;
    final UUID diskAddress;
    private final FileChannel lock;
    private final UUID id;
    private final Eeprom chip;
    private final MemoryFileSystem disk;
    private final Drive drive;
    private final ByteBuffer medium;
    private final DiskStore store;
    private final VolumeManager volumes;
    private final ComputerRuntime runtime;
    private final Machine machine;
    private final Keyboard keyboard;
    private record Monitor(DisplayTier tier, TextScreen screen, ComponentNetwork.Node node) {}
    private final TreeMap<Integer, Monitor> screens = new TreeMap<>();
    private ComponentNetwork.Node gpuNode;
    private DisplayTier gpuTier = DisplayTier.TWO;
    private long ticks;
    private long started;
    private byte[] saved;
    private String saveError = "";

    static Computer open(Path folder) throws Exception {
        return open(folder, false);
    }

    static Computer open(Path folder, boolean openOS) throws Exception {
        Files.createDirectories(folder);
        var lock = FileChannel.open(folder.resolve("computer.lock"), CREATE, WRITE);
        var store = openOS ? new DiskStore(folder, CAPACITY) : null;
        try {
            try {
                if (lock.tryLock() == null) throw new IOException("Computer is already open");
            } catch (OverlappingFileLockException e) {
                throw new IOException("Computer is already open", e);
            }
            return new Computer(folder.resolve("computer.bin"), lock, store);
        } catch (Exception | Error e) {
            if (store != null) store.close();
            lock.close();
            throw e;
        }
    }

    private Computer(Path file, FileChannel lock, DiskStore store) throws Exception {
        this.file = file;
        this.store = store;
        this.openOS = store != null;
        this.lock = lock;
        byte[] live = null;
        boolean hasPages = false;
        Integer driveCrc = null;
        int head = 0;
        var tiers = new TreeMap<Integer, DisplayTier>();
        tiers.put(1, DisplayTier.TWO);
        if (Files.notExists(file)) {
            id = UUID.randomUUID();
            chip = new Eeprom();
            disk = openOS ? OpenOS.disk(CAPACITY) : new MemoryFileSystem(CAPACITY);
            new Component<>(Eeprom.TYPE, chip).invoke("set", HOST, LuaArchitecture.diskFirmware());
            if (!openOS) installConsole(false);
        } else {
            try (var stream = Files.newInputStream(file)) {
                saved = stream.readNBytes(MAX_IMAGE);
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
                if (version < LEGACY || version > LIVE_DRIVE_HEAD_OS) throw new IOException("Unknown computer image");
                hasPages = version >= LIVE_GPU;
                if ((version == OPEN_OS || version == LIVE_OS || version == LIVE_GPU_OS || version >= OPEN_OS_DRIVE) != openOS) {
                    throw new IOException("Save belongs to " + (openOS ? "the Lua console" : "OpenOS"));
                }
                id = new UUID(in.readLong(), in.readLong());
                if (version >= OPEN_OS_DRIVE) driveCrc = in.readInt();
                if (version >= LIVE_DRIVE_HEAD_OS) head = in.readInt();
                if (version >= SINGLE_SCREEN) {
                    try {
                        tiers.put(1, tier(in.readUnsignedByte()));
                        gpuTier = tier(in.readUnsignedByte());
                        if (version >= FORMAT) {
                            int extra = in.readUnsignedByte();
                            if (extra >= MAX_SCREENS) throw new IOException("Too many screens");
                            for (int i = 0; i < extra; i++) {
                                int slot = in.readUnsignedByte();
                                if (slot < 2 || slot > MAX_SCREENS || tiers.containsKey(slot)) {
                                    throw new IOException("Invalid screen number");
                                }
                                tiers.put(slot, tier(in.readUnsignedByte()));
                            }
                        }
                    } catch (IllegalArgumentException e) {
                        throw new IOException("Invalid display hardware", e);
                    }
                }
                int length = in.readInt();
                if (length < 0 || length > 8192) throw new IOException("Invalid EEPROM size");
                chip = Eeprom.restore(in.readNBytes(length));
                boolean running = version >= LIVE && version != OPEN_OS_DRIVE;
                var system = MemoryFileSystem.restore(CAPACITY,
                        running ? DeviceImage.read(in, in.readInt(), 8 * CAPACITY) : in.readAllBytes());
                disk = openOS && driveCrc == null ? OpenOS.upgrade(system) : system;
                if (running) live = in.readAllBytes();
                if (version < FORMAT) installConsole(true);
            }
        }
        runtime = ComputerRuntime.builder(this).architecture("lua", this::architecture).build();
        machine = runtime.createMachine("lua", id);
        attach(Eeprom.TYPE, chip);
        diskAddress = attach(MemoryFileSystem.TYPE, disk).address();
        if (openOS) {
            medium = store.load(driveCrc);
            drive = new Drive(BlockDevice.wrap(medium), DrivePerformance.HDD_ONE);
            var raw = attach(Drive.TYPE, drive);
            volumes = new VolumeManager(runtime.network(), machine.node(), raw.address());
            attach(VolumeManager.TYPE, volumes);
        } else {
            medium = null;
            drive = null;
            volumes = null;
        }
        tiers.forEach(this::installScreen);
        gpuNode = attach(GraphicsCard.TYPE, new GraphicsCard(gpuTier));
        if (saved == null) saveDevices();
        var keys = node("keyboard");
        keyboard = new Keyboard(keys);
        keys.attach(new Component<>(Keyboard.TYPE, keyboard), NEIGHBORS);
        modemNode = node("modem");
        modemNode.attach(new Component<>(WiredModem.TYPE, new WiredModem(modemNode)), NEIGHBORS);
        if (live == null) power("start");
        else try {
            if (openOS) drive.restoreHeadPosition(head);
            restoreLive(new DataInputStream(new ByteArrayInputStream(live)), hasPages, driveCrc != null);
        } catch (Exception e) {
            machine.close();
            if (openOS) volumes.close();
            throw new IOException("Cannot restore live computer", e);
        }
    }

    private LuaArchitecture architecture(ExecutionContext context) throws Exception {
        started = ticks;
        if (!openOS) return new LuaArchitecture(context);
        machine.onShutdown(caller -> volumes.close());
        // Keep the shell on the panel with the keyboard, independent of Lua table order.
        if (temporary == null) {
            machine.node().invoke(gpuNode.address(), "bind", screenAddress(1).toString());
            temporary = new MemoryFileSystem(256 * 1024);
        }
        var tmp = node("tmp");
        tmp.attach(new Component<>(MemoryFileSystem.TYPE, temporary), NEIGHBORS);
        machine.onShutdown(caller -> { tmp.remove(); temporary = null; });
        return new LuaArchitecture(context, tmp.address());
    }

    private void installConsole(boolean upgrade) throws Exception {
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        byte[] script;
        try (var in = Computer.class.getResourceAsStream("/init.lua")) {
            if (in == null) throw new IOException("Missing init.lua");
            script = in.readAllBytes();
        }
        if (upgrade) {
            // Only upgrade the unmodified v1 and v2 consoles when the replacement fits.
            int priorSize = (int) fs.invoke("size", HOST, "/init.lua")[0];
            if (priorSize == 0 || priorSize > 4096 ||
                    (int) fs.invoke("spaceUsed", HOST)[0] - priorSize + script.length > CAPACITY) return;
            var handle = fs.invoke("open", HOST, "/init.lua", "r")[0];
            try {
                var contents = new ByteArrayOutputStream();
                while (fs.invoke("read", HOST, handle, 2048)[0] instanceof byte[] chunk) contents.write(chunk);
                var prior = contents.toString(UTF_8).replace("\r\n", "\n");
                var digest = MessageDigest.getInstance("SHA-256").digest(prior.getBytes(UTF_8));
                String hash = HexFormat.of().formatHex(digest);
                if (!hash.equals("0bd0e01bd80926972cd64794fc160089a14f84b9dc195fc68905e08568640831") &&
                        !hash.equals("31f2c05282e5d3b7ff7e878005bfbf62135a990d36de791cfcf05c981dd6f0f0")) return;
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

    private Monitor monitor(int slot) {
        var monitor = screens.get(slot);
        if (monitor == null) throw new IllegalArgumentException("No such screen");
        return monitor;
    }

    int screenTier() { return screenTier(1); }
    int screenTier(int slot) { return monitor(slot).tier().ordinal() + 1; }
    int gpuTier() { return gpuTier.ordinal() + 1; }
    TextScreen screen() { return screen(1); }
    TextScreen screen(int slot) { return monitor(slot).screen(); }
    UUID screenAddress(int slot) { return monitor(slot).node().address(); }
    Map<Integer, UUID> screenAddresses() {
        var addresses = new TreeMap<Integer, UUID>();
        screens.forEach((slot, monitor) -> addresses.put(slot, monitor.node().address()));
        return addresses;
    }

    private void installScreen(int slot, DisplayTier tier) {
        var node = node(slot == 1 ? "screen" : "screen-" + slot);
        var device = new TextScreen(tier);
        var methods = new HashMap<>(TextScreen.TYPE.methods());
        methods.put("getIndex", new Callback<>("Standalone screen number", 16, Callback.Access.METHOD,
                (screen, caller, args) -> new Object[]{slot}));
        methods.put("getKeyboards", new Callback<>("Attached keyboard addresses", 16, Callback.Access.METHOD,
                (screen, caller, args) -> new Object[]{slot == 1
                        ? List.of(keyboard.node().address().toString()) : List.of()}));
        node.attach(new Component<>(new ComponentType<>(TextScreen.TYPE.name(), methods), device), NEIGHBORS);
        screens.put(slot, new Monitor(tier, device, node));
    }

    void addScreen(int slot) {
        if (slot < 2 || slot > MAX_SCREENS || screens.containsKey(slot)) {
            throw new IllegalArgumentException("Invalid screen number");
        }
        installScreen(slot, DisplayTier.TWO);
        checkpoint();
    }

    void removeScreen(int slot) {
        if (slot == 1) throw new IllegalArgumentException("Cannot remove the console");
        monitor(slot).node().remove();
        screens.remove(slot);
        checkpoint();
    }

    void display(int monitor, int graphics) { display(1, monitor, graphics); }

    void display(int slot, int monitor, int graphics) {
        var current = monitor(slot);
        var nextScreen = tier(monitor);
        var nextGpu = tier(graphics);
        if (current.tier() == nextScreen && gpuTier == nextGpu) return;
        boolean restart = running();
        machine.stop();
        if (current.tier() != nextScreen) {
            current.node().remove();
            installScreen(slot, nextScreen);
        }
        if (gpuTier != nextGpu) {
            gpuNode.remove();
            gpuTier = nextGpu;
            gpuNode = attach(GraphicsCard.TYPE, new GraphicsCard(gpuTier));
        }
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
        // A clipboard newline would execute shell commands before the user presses Enter.
        keyboard.paste(openOS ? text.replaceAll("[\\r\\n]+", " ") : text);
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

    private void writeLive(DataOutputStream out) throws IOException {
        out.writeLong(ticks - started);
        if (openOS) {
            volumes.writeMounts(out);
            var tmp = temporary.snapshot();
            out.writeInt(tmp.length);
            out.write(tmp);
        }
        var image = machine.snapshot();
        out.writeInt(image.length);
        out.write(image);
        disk.writeHandles(machine, out);
        if (openOS) {
            temporary.writeHandles(machine, out);
            volumes.writeHandles(machine, out);
        }
        for (var monitor : screens.values()) monitor.screen().write(out);
        try {
            var bound = machine.node().invoke(gpuNode.address(), "getScreen")[0];
            out.writeUTF(bound == null ? "" : bound.toString());
        } catch (Exception e) {
            throw new IOException("Cannot read GPU binding", e);
        }
        var ports = ((WiredModem)machine.device(modemNode.address())).openPorts(machine);
        out.writeInt(ports.length);
        for (int port : ports) out.writeInt(port);
        ((GraphicsCard)machine.device(gpuNode.address())).writePages(out);
    }

    private void restoreLive(DataInputStream in, boolean hasPages, boolean hasDrive) throws Exception {
        long elapsed = in.readLong();
        if (elapsed < 0) throw new IOException("Invalid uptime");
        if (hasDrive) volumes.readMounts(in);
        if (openOS) temporary = MemoryFileSystem.restore(256 * 1024, DeviceImage.read(in, in.readInt(), 2 * CAPACITY));
        machine.restore(DeviceImage.read(in, in.readInt(), MAX_IMAGE));
        started = ticks - elapsed;
        disk.readHandles(machine, in);
        if (openOS) temporary.readHandles(machine, in);
        if (hasDrive) volumes.readHandles(machine, in);
        for (var monitor : screens.values()) monitor.screen().read(in);
        var screen = in.readUTF();
        if (!screen.isEmpty() && !Boolean.TRUE.equals(machine.node().invoke(gpuNode.address(), "bind", screen, false)[0]))
            throw new IOException("Invalid GPU binding");
        int ports = in.readInt();
        if (ports < 0 || ports > 16) throw new IOException("Invalid port count");
        for (int i = 0; i < ports; i++) {
            if (!Boolean.TRUE.equals(machine.node().invoke(modemNode.address(), "open", in.readInt())[0]))
                throw new IOException("Invalid modem port");
        }
        if (hasPages) ((GraphicsCard)machine.device(gpuNode.address())).readPages(machine, in);
        if (in.available() != 0) throw new IOException("Trailing computer data");
    }

    private void saveDevices() throws IOException {
        var bytes = new ByteArrayOutputStream();
        var crc = new CRC32();
        var out = new DataOutputStream(new java.util.zip.CheckedOutputStream(bytes, crc));
        boolean live = running() && LuaArchitecture.supportsSnapshots();
        if (openOS) drive.flush();
        out.writeInt(openOS ? (live ? LIVE_DRIVE_HEAD_OS : OPEN_OS_DRIVE) : (live ? LIVE_GPU : FORMAT));
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
        if (openOS) out.writeInt(DiskStore.checksum(medium));
        if (openOS && live) out.writeInt(drive.headPosition());
        out.writeByte(screenTier());
        out.writeByte(gpuTier());
        out.writeByte(screens.size() - 1);
        for (int slot : screens.tailMap(2).keySet()) {
            out.writeByte(slot);
            out.writeByte(screenTier(slot));
        }
        byte[] firmware = chip.snapshot();
        out.writeInt(firmware.length);
        out.write(firmware);
        var system = disk.snapshot();
        if (live) out.writeInt(system.length);
        out.write(system);
        if (live) writeLive(out);
        out.writeInt((int) crc.getValue());
        byte[] image = bytes.toByteArray();
        if (image.length > MAX_IMAGE) throw new IOException("Oversized computer image");
        if (Arrays.equals(saved, image) && (!openOS || !store.needsCompaction())) return;
        if (openOS) store.stage(medium);
        Path temp = Files.createTempFile(file.getParent(), "computer-", ".tmp");
        try {
            Files.write(temp, image);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            saved = null;
            if (openOS) store.commit();
            saved = image;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override public long worldTime() { return System.currentTimeMillis() / 50; }
    @Override public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
    @Override public void save(UUID computer, String architecture, byte[] data) throws IOException {
        throw new IOException("Save the whole computer atomically");
    }

    @Override
    public void close() throws IOException {
        try (lock; store) {
            try { saveDevices(); }
            finally { machine.close(); }
        }
    }
}
