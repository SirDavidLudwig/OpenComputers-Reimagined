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
import li.cil.oc.core.device.FloppyDisk;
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
import li.cil.oc.core.runtime.EnergyBuffer;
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
    private static final int OPEN_OS_MEDIA = 0x4f43530c;
    private static final int LIVE_MEDIA_OS = 0x4f43530d;
    private static final int POWER = 0x80;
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
    private Floppy floppy;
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
    private double supply = 1;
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
        EnergyBuffer coldPower = null;
        boolean hasPages = false;
        Integer driveCrc = null;
        int head = 0;
        String selection = "empty";
        Integer floppyCrc = null;
        int floppyHead = 0;
        var tiers = new TreeMap<Integer, DisplayTier>();
        tiers.put(1, DisplayTier.TWO);
        if (Files.notExists(file)) {
            id = UUID.randomUUID();
            chip = new Eeprom();
            disk = openOS ? null : new MemoryFileSystem(CAPACITY);
            if (openOS) selection = "installer";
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
                boolean hasPower = (version & POWER) != 0;
                version &= ~POWER;
                if (hasPower && version != FORMAT && version != LIVE_GPU && version != OPEN_OS_MEDIA && version != LIVE_MEDIA_OS)
                    throw new IOException("Unknown powered computer image");
                if (version < LEGACY || version > LIVE_MEDIA_OS) throw new IOException("Unknown computer image");
                hasPages = version >= LIVE_GPU;
                if ((version == OPEN_OS || version == LIVE_OS || version == LIVE_GPU_OS || version >= OPEN_OS_DRIVE) != openOS) {
                    throw new IOException("Save belongs to " + (openOS ? "the Lua console" : "OpenOS"));
                }
                id = new UUID(in.readLong(), in.readLong());
                if (version >= OPEN_OS_DRIVE) driveCrc = in.readInt();
                boolean running = version >= LIVE && version != OPEN_OS_DRIVE && version != OPEN_OS_MEDIA;
                if (running && version >= LIVE_DRIVE_HEAD_OS) head = in.readInt();
                boolean systemDisk = version < OPEN_OS_MEDIA || in.readBoolean();
                if (version >= OPEN_OS_MEDIA) {
                    selection = in.readUTF();
                    if (selection.equals("data")) {
                        floppyCrc = in.readInt();
                        if (running) floppyHead = in.readInt();
                    }
                }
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
                if (hasPower) {
                    supply = in.readDouble();
                    if (!validSetting(supply)) throw new IOException("Invalid power supply");
                    if (!running) coldPower = EnergyBuffer.read(in);
                }
                int length = in.readInt();
                if (length < 0 || length > 8192) throw new IOException("Invalid EEPROM size");
                chip = Eeprom.restore(in.readNBytes(length));
                if (systemDisk) {
                    var system = MemoryFileSystem.restore(CAPACITY,
                            running ? DeviceImage.read(in, in.readInt(), 8 * CAPACITY) : in.readAllBytes());
                    disk = openOS && driveCrc == null ? OpenOS.upgrade(system) : system;
                } else disk = null;
                if (running) live = in.readAllBytes();
                else if (in.available() != 0) throw new IOException("Trailing computer data");
                if (version < FORMAT) installConsole(true);
            }
        }
        runtime = ComputerRuntime.builder(this).architecture("lua", this::architecture).build();
        machine = runtime.createMachine("lua", id);
        if (coldPower != null)
            machine.power().configure(coldPower.capacity(), coldPower.stored(), coldPower.unlimited());
        attach(Eeprom.TYPE, chip);
        diskAddress = disk == null ? null : attach(MemoryFileSystem.TYPE, disk).address();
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
        var keys = node("keyboard");
        keyboard = new Keyboard(keys);
        keys.attach(new Component<>(Keyboard.TYPE, keyboard), NEIGHBORS);
        modemNode = node("modem");
        modemNode.attach(new Component<>(WiredModem.TYPE, new WiredModem(modemNode)), NEIGHBORS);
        try {
            floppy = insert(selection, floppyCrc, floppyHead);
            if (saved == null) saveDevices();
            if (live == null) power("start");
            else {
                if (openOS) drive.restoreHeadPosition(head);
                restoreLive(new DataInputStream(new ByteArrayInputStream(live)), hasPages, driveCrc != null);
            }
        } catch (Exception | Error e) {
            machine.close();
            if (floppy != null) floppy.close();
            if (openOS) volumes.close();
            if (live != null) throw new IOException("Cannot restore live computer", e);
            throw e;
        }
    }

    private record Floppy(ComponentNetwork.Node node, MemoryFileSystem files, DiskStore store,
                          ByteBuffer medium, FloppyDisk disk) implements AutoCloseable {
        @Override public void close() {
            node.remove();
            if (store != null) store.close();
        }
    }

    UUID temporaryAddress() { return temporary == null ? null : address("tmp"); }
    UUID floppyAddress() { return floppy == null ? null : floppy.node.address(); }
    String floppy() { return floppy == null ? "empty" : floppy.disk == null ? "installer" : "data"; }

    private Floppy insert(String selection, Integer crc, int head) throws Exception {
        if (selection.equals("empty")) return null;
        if (selection.equals("installer")) {
            var installer = OpenOS.installer();
            var node = node("installer");
            node.attach(installer, NEIGHBORS);
            return new Floppy(node, installer.device(), null, null, null);
        }
        if (!selection.equals("data")) throw new IOException("Unknown floppy disk");
        var store = new DiskStore(file.getParent(), FloppyDisk.CAPACITY, "floppy.ocdisk");
        try {
            var buffer = store.load(crc);
            var data = new FloppyDisk(BlockDevice.wrap(buffer));
            data.restoreHeadPosition(head);
            var node = node(data.address());
            node.attach(new Component<>(MemoryFileSystem.TYPE, data.filesystem()), NEIGHBORS);
            return new Floppy(node, data.filesystem(), store, buffer, data);
        } catch (Exception | Error failure) {
            store.close();
            throw failure;
        }
    }

    void floppy(String selection) throws IOException {
        if (!openOS || !List.of("installer", "data", "empty").contains(selection))
            throw new IllegalArgumentException("Invalid floppy disk");
        if (running()) throw new IllegalStateException("Power off before changing media");
        if (selection.equals(floppy())) return;
        saveDevices();
        var old = floppy;
        try {
            floppy = insert(selection, null, 0);
            if (selection.equals("installer")) selectInstaller();
            else saveDevices();
        } catch (Exception failure) {
            if (floppy != old && floppy != null) floppy.close();
            floppy = old;
            if (failure instanceof IOException io) throw io;
            throw new IOException("Cannot change floppy disk", failure);
        }
        if (old != null) old.close();
    }

    // Upgrade only known stock firmware on explicit installer insertion.
    private void selectInstaller() throws Exception {
        var rom = new Component<>(Eeprom.TYPE, chip);
        var code = (byte[]) rom.invoke("get", HOST)[0];
        var data = (byte[]) rom.invoke("getData", HOST)[0];
        var bios = LuaArchitecture.diskFirmware();
        String hash = scriptHash(code);
        boolean legacy = hash.equals("09e681ab21d829324a443b02a2f1108846cc1c188b74d6f0fb00b89812bdfd60");
        boolean previous = hash.equals("2dd6e5be3e6b3c23cf684aa8c3c514bca6e979faaede0348b6b53b807543af2a");
        boolean upgraded = (legacy || previous) && rom.invoke("set", HOST, bios).length == 0;
        // The second stock BIOS can already boot an installed HDD even if locked.
        if (legacy && !upgraded)
            throw new IOException("Locked legacy EEPROM cannot boot a hard drive");
        try {
            if (upgraded || previous || hash.equals(scriptHash(bios)))
                rom.invoke("setData", HOST, floppyAddress().toString().getBytes(UTF_8));
            saveDevices();
        } catch (Exception failure) {
            if (upgraded) rom.invoke("set", HOST, code);
            rom.invoke("setData", HOST, data);
            throw failure;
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

    private static String scriptHash(byte[] bytes) throws java.security.NoSuchAlgorithmException {
        String source = new String(bytes, UTF_8).replace("\r\n", "\n");
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(UTF_8)));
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
                String hash = scriptHash(contents.toByteArray());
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

    private UUID address(String name) {
        return UUID.nameUUIDFromBytes((id + "/" + name).getBytes(UTF_8));
    }

    private ComponentNetwork.Node node(String name) {
        return node(address(name));
    }

    private ComponentNetwork.Node node(UUID address) {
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
    double energy() { return machine.power().stored(); }
    double capacity() { return machine.power().capacity(); }
    double supply() { return supply; }
    boolean unlimited() { return machine.power().unlimited(); }

    private static boolean validSetting(double value) {
        return Double.isFinite(value) && value >= 0 && value <= 1_000_000
                && java.math.BigDecimal.valueOf(value).stripTrailingZeros().scale() <= 6;
    }

    void configureEnergy(double capacity, double supply, boolean unlimited) throws IOException {
        if (!validSetting(capacity) || capacity == 0 || !validSetting(supply))
            throw new IllegalArgumentException("Invalid power settings");
        double oldSupply = this.supply, oldCapacity = capacity(), balance = energy();
        boolean oldMode = unlimited();
        if (oldSupply == supply && oldCapacity == capacity && oldMode == unlimited) return;
        var previous = saved;
        machine.power().configure(capacity, Math.min(capacity, balance), unlimited);
        this.supply = supply;
        try {
            saveDevices();
            saveError = "";
        } catch (IOException e) {
            if (saved == previous) {
                machine.power().configure(oldCapacity, balance, oldMode);
                this.supply = oldSupply;
            }
            throw e;
        }
    }

    String error() {
        return machine.lastError() == null ? saveError : machine.lastError().toString();
    }

    boolean running() {
        return state() == Machine.State.RUNNING || state() == Machine.State.SLEEPING;
    }

    void tick() {
        ticks++;
        machine.power().charge(supply);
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
        if (disk != null) disk.writeHandles(machine, out);
        if (floppy != null) floppy.files.writeHandles(machine, out);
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
        if (disk != null) disk.readHandles(machine, in);
        if (floppy != null) floppy.files.readHandles(machine, in);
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
        out.writeInt(POWER | (openOS ? (live ? LIVE_MEDIA_OS : OPEN_OS_MEDIA) : (live ? LIVE_GPU : FORMAT)));
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
        DiskStore data = floppy == null ? null : floppy.store;
        if (openOS) {
            out.writeInt(DiskStore.checksum(medium));
            if (live) out.writeInt(drive.headPosition());
            out.writeBoolean(disk != null);
            out.writeUTF(floppy());
            if (data != null) {
                floppy.disk.flush();
                out.writeInt(DiskStore.checksum(floppy.medium));
                if (live) out.writeInt(floppy.disk.headPosition());
            }
        }
        out.writeByte(screenTier());
        out.writeByte(gpuTier());
        out.writeByte(screens.size() - 1);
        for (int slot : screens.tailMap(2).keySet()) {
            out.writeByte(slot);
            out.writeByte(screenTier(slot));
        }
        out.writeDouble(supply);
        if (!live) machine.power().write(out);
        byte[] firmware = chip.snapshot();
        out.writeInt(firmware.length);
        out.write(firmware);
        if (disk != null) {
            var system = disk.snapshot();
            if (live) out.writeInt(system.length);
            out.write(system);
        }
        if (live) writeLive(out);
        out.writeInt((int) crc.getValue());
        byte[] image = bytes.toByteArray();
        if (image.length > MAX_IMAGE) throw new IOException("Oversized computer image");
        if (Arrays.equals(saved, image) && (!openOS || !store.needsCompaction())
                && (data == null || !data.needsCompaction())) return;
        if (openOS) store.stage(medium);
        if (data != null) data.stage(floppy.medium);
        Path temp = Files.createTempFile(file.getParent(), "computer-", ".tmp");
        try {
            Files.write(temp, image);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            saved = null;
            // Both stores must know that their pending versions belong to a published save.
            try {
                if (openOS) store.commit();
            } finally {
                if (data != null) data.commit();
            }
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
        try (lock; store; var media = floppy) {
            try { saveDevices(); }
            finally { machine.close(); }
        }
    }
}
