package li.cil.oc.standalone;

import li.cil.oc.core.device.DiskDrive;
import li.cil.oc.core.device.DiskStore;
import li.cil.oc.core.device.DriveHealth;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.DeviceImage;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.runtime.Beep;
import li.cil.oc.core.runtime.ComputerCase;
import li.cil.oc.core.runtime.ComputerCase.Kind;
import li.cil.oc.core.runtime.ComputerCase.Part;
import li.cil.oc.core.runtime.ComputerCase.Slot;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.FloppyDisk;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.Modem;
import li.cil.oc.core.device.Relay;
import li.cil.oc.core.device.RaidController;
import li.cil.oc.core.device.TunnelNetwork;
import li.cil.oc.core.device.WirelessNetwork;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executor;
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
    private static final int RAID = 0x8000;
    private RaidRack raid;
    private static final int POWER = 0x80;
    private static final int MAX_IMAGE = 24 * CAPACITY;
    private MemoryFileSystem temporary;
    private static final int EXTERNAL = 0x20;
    private static final int ASSEMBLED = 0x40;
    private boolean restoring;
    private Hardware hardware;
    private static final int MODEMS = 0x10;
    private record Card(ComponentNetwork.Node node, Modem device, int tier) {}
    private final Map<String, Card> modems = new TreeMap<>();
    private final ComponentNetwork.Node[] chips = new ComponentNetwork.Node[2];
    private final TreeMap<Integer, HardDisk> drives = new TreeMap<>();
    static final int MAX_SCREENS = 8;
    private static final CallContext HOST = (name, args) -> false;

    private final DriveHealth.Settings wear;
    private final Path file;
    final boolean openOS;
    final UUID diskAddress;
    private final FileChannel lock;
    private final UUID id;
    private final Eeprom chip;
    private Eeprom spare;
    private final MemoryFileSystem disk;
    private Floppy floppy;
    private ComponentNetwork.Node externalPort;
    private DiskDrive externalDrive;
    private Floppy externalDisk;
    private Floppy ejected;
    private final ComputerRuntime runtime;
    private final Machine machine;
    private final Keyboard keyboard;
    private record Monitor(DisplayTier tier, TextScreen screen, ComponentNetwork.Node node) {}
    private final TreeMap<Integer, Monitor> screens = new TreeMap<>();
    private ComponentNetwork.Node gpuNode;
    private double supply = 1;
    private long ticks;
    private boolean checkpointDue;
    private long started;
    private byte[] saved;
    private String saveError = "";

    static Computer open(Path folder) throws Exception {
        return open(folder, false);
    }

    static Computer open(Path folder, boolean openOS) throws Exception {
        return open(folder, openOS, null, 0);
    }

    static Computer open(Path folder, boolean openOS, Computer primary, int distance) throws Exception {
        LuaArchitecture.requireNative();
        Files.createDirectories(folder);
        var lock = FileChannel.open(folder.resolve("computer.lock"), CREATE, WRITE);
        try {
            try {
                if (lock.tryLock() == null) throw new IOException("Computer is already open");
            } catch (OverlappingFileLockException e) {
                throw new IOException("Computer is already open", e);
            }
            return new Computer(folder.resolve("computer.bin"), lock, openOS, primary, distance);
        } catch (Exception | Error e) {
            lock.close();
            throw e;
        }
    }

    private final ComponentNetwork network;
    private final WirelessNetwork air;
    private final TunnelNetwork links;
    private Relay relay;

    @Override public ComponentNetwork componentNetwork() { return network; }

    private Computer(Path file, FileChannel lock, boolean openOS, Computer primary, int distance) throws Exception {
        network = primary != null && distance == 0 ? primary.network : new ComponentNetwork();
        links = primary == null ? new TunnelNetwork() : primary.links;
        air = primary == null ? new WirelessNetwork() : primary.air;
        this.file = file;
        wear = readWearSettings(file.resolveSibling("hard-drives.properties"));
        this.openOS = openOS;
        this.lock = lock;
        var radioSettings = new HashMap<String, Modem.Settings>();
        byte[] live = null;
        byte[] rack = null;
        EnergyBuffer coldPower = null;
        boolean hasPages = false;
        Integer driveCrc = null;
        var checksums = new HashMap<Integer, Integer>();
        var heads = new HashMap<Integer, Integer>();
        hardware = Hardware.stock(2);
        String selection = "empty", externalSelection = "disconnected";
        Integer externalCrc = null;
        int externalHead = 0;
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
                boolean assembled = (version & ASSEMBLED) != 0;
                boolean external = (version & EXTERNAL) != 0;
                boolean hasModems = (version & MODEMS) != 0;
                boolean hasRaid = (version & RAID) != 0;
                version &= ~(RAID | POWER | ASSEMBLED | EXTERNAL | MODEMS);
                if (hasModems && !assembled) throw new IOException("Invalid modem image");
                if (external && (!openOS || !assembled)) throw new IOException("Invalid external drive image");
                if (assembled && !hasPower) throw new IOException("Invalid case image");
                if (hasPower && version != FORMAT && version != LIVE_GPU && version != OPEN_OS_MEDIA && version != LIVE_MEDIA_OS)
                    throw new IOException("Unknown powered computer image");
                if (version < LEGACY || version > LIVE_MEDIA_OS) throw new IOException("Unknown computer image");
                hasPages = version >= LIVE_GPU;
                if ((version == OPEN_OS || version == LIVE_OS || version == LIVE_GPU_OS || version >= OPEN_OS_DRIVE) != openOS) {
                    throw new IOException("Save belongs to " + (openOS ? "the Lua console" : "OpenOS"));
                }
                id = new UUID(in.readLong(), in.readLong());
                if (!assembled && version >= OPEN_OS_DRIVE) driveCrc = in.readInt();
                boolean running = version >= LIVE && version != OPEN_OS_DRIVE && version != OPEN_OS_MEDIA;
                if (!assembled && running && version >= LIVE_DRIVE_HEAD_OS) heads.put(1, in.readInt());
                boolean systemDisk = version < OPEN_OS_MEDIA || in.readBoolean();
                if (version >= OPEN_OS_MEDIA) {
                    selection = in.readUTF();
                    if (selection.equals("data")) {
                        floppyCrc = in.readInt();
                        if (running) floppyHead = in.readInt();
                    }
                }
                if (external) {
                    externalSelection = in.readUTF();
                    if (externalSelection.equals("data")) {
                        externalCrc = in.readInt();
                        if (running) externalHead = in.readInt();
                    }
                }
                if (version >= SINGLE_SCREEN) {
                    try {
                        tiers.put(1, tier(in.readUnsignedByte()));
                        int graphics = in.readUnsignedByte();
                        if (!assembled || graphics != 0) tier(graphics);
                        hardware = Hardware.stock(graphics);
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
                if (assembled) {
                    int graphics = hardware.gpu();
                    try {
                        hardware = Hardware.parse(in.readUTF());
                        if (hasModems) {
                            int count = in.readUnsignedByte();
                            for (int i = 0; i < count; i++) {
                                String key = in.readUTF();
                                var settings = new Modem.Settings(in.readDouble(), in.readBoolean() ? in.readUTF() : null, in.readBoolean());
                                if (radioSettings.putIfAbsent(key, settings) != null) throw new IOException("Duplicate modem");
                            }
                        }
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException("Invalid hardware", invalid);
                    }
                    if (graphics != hardware.gpu()) throw new IOException("Inconsistent GPU tier");
                    spare = Eeprom.restore(DeviceImage.read(in, in.readInt(), 8192));
                    if (openOS) for (int number : hardware.disks()) {
                        checksums.put(number, in.readInt());
                        if (running) heads.put(number, in.readInt());
                    }
                } else if (driveCrc != null) checksums.put(1, driveCrc);
                if (hasRaid) rack = DeviceImage.read(in, in.readInt(), MAX_IMAGE);
                int length = in.readInt();
                if (length < 0 || length > 8192) throw new IOException("Invalid EEPROM size");
                chip = Eeprom.restore(in.readNBytes(length));
                if (systemDisk) {
                    var system = MemoryFileSystem.restore(CAPACITY,
                            running ? DeviceImage.read(in, in.readInt(), 8 * CAPACITY) : in.readAllBytes());
                    disk = openOS && !assembled && driveCrc == null ? OpenOS.upgrade(system) : system;
                } else disk = null;
                if (running) live = in.readAllBytes();
                else if (in.available() != 0) throw new IOException("Trailing computer data");
                if (version < FORMAT) installConsole(true);
            }
        }
        if (spare == null) {
            spare = new Eeprom();
            new Component<>(Eeprom.TYPE, spare).invoke("set", HOST, LuaArchitecture.diskFirmware());
        }
        runtime = ComputerRuntime.builder(this).architecture("lua", this::architecture).build();
        machine = runtime.createMachine("lua", id);
        if (coldPower != null)
            machine.power().configure(coldPower.capacity(), coldPower.stored(), coldPower.unlimited());
        chips[0] = part("eeprom", Eeprom.TYPE, chip);
        chips[1] = part("eeprom-2", Eeprom.TYPE, spare);
        diskAddress = disk == null ? null : attach(MemoryFileSystem.TYPE, disk).address();
        tiers.forEach(this::installScreen);
        gpuNode = graphics(hardware.gpu());
        var keys = node("keyboard");
        keyboard = new Keyboard(keys, machine);
        keys.attach(new Component<>(Keyboard.TYPE, keyboard), NEIGHBORS);
        try {
            var position = new WirelessNetwork.Position(distance, 0, 0);
            for (String suffix : List.of("", "-2")) {
                for (var kind : Modem.Kind.values()) {
                    String key = switch (kind) {
                        case WIRED -> "modem";
                        case WIRELESS_1 -> "radio1";
                        case WIRELESS_2 -> "radio2";
                    } + suffix;
                    var node = runtime.network().addNode(address(key), NETWORK);
                    var modem = Modem.attach(node, kind, air, position);
                    addCard(key, node, modem, kind == Modem.Kind.WIRELESS_2 ? 2 : 1, radioSettings);
                }
            }
            var linked = runtime.network().addNode(address("linked"),NETWORK);
            addCard("linked", linked, links.attach(linked, (primary == null ? this : primary).address("pair")), 3, radioSettings);
            if (!modems.keySet().containsAll(radioSettings.keySet())) throw new IOException("Unknown modem");
            floppy = insert(selection, floppyCrc, floppyHead, false);
            if (!externalSelection.equals("disconnected"))
                externalDisk = insert(externalSelection, externalCrc, externalHead, true);
            if (openOS) for (int number : hardware.disks())
                openDrive(number, checksums.get(number), heads.getOrDefault(number, 0));
            install(hardware);
            if (rack != null) {
                connectRaid();
                raid.restore(rack);
            }
            if (primary != null && distance == 0) machine.node().connect(primary.machine.node());
            if (saved == null) saveDevices();
            if (live == null) power("start");
            else {
                restoreLive(new DataInputStream(new ByteArrayInputStream(live)), hasPages, !checksums.isEmpty());
            }
        } catch (Exception | Error e) {
            machine.close();
            modems.values().forEach(card -> card.node().remove());
            if (floppy != null) floppy.close();
            closeExternal();
            drives.values().forEach(HardDisk::close);
            if (raid != null) raid.controller.close();
            if (live != null) throw new IOException("Cannot restore live computer", e);
            if (e instanceof IllegalArgumentException) throw new IOException("Invalid hardware", e);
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

    private Floppy insert(String selection, Integer crc, int head, boolean external) throws Exception {
        if (selection.equals("empty")) {
            if (external) changeExternalMedium();
            return null;
        }
        if (selection.equals("installer")) {
            var installer = OpenOS.installer();
            var node = runtime.network().addNode(address(external ? "external-installer" : "installer"), NETWORK);
            if (external) changeExternalMedium().insert(node, installer);
            else node.attach(installer, NEIGHBORS);
            return new Floppy(node, installer.device(), null, null, null);
        }
        if (!selection.equals("data")) throw new IOException("Unknown floppy disk");
        var store = new DiskStore(file.getParent(), FloppyDisk.CAPACITY, external ? "external.ocdisk" : "floppy.ocdisk");
        try {
            var buffer = store.load(crc);
            var data = new FloppyDisk(BlockDevice.wrap(buffer));
            data.restoreHeadPosition(head);
            var node = runtime.network().addNode(data.address(), NETWORK);
            var filesystem = new Component<>(MemoryFileSystem.TYPE, data.filesystem());
            if (external) changeExternalMedium().insert(node, filesystem);
            else node.attach(filesystem, NEIGHBORS);
            return new Floppy(node, data.filesystem(), store, buffer, data);
        } catch (Exception | Error failure) {
            store.close();
            throw failure;
        }
    }

    UUID externalAddress() { return externalDrive == null ? null : externalDrive.mediaAddress(); }

    String external() {
        if (externalDrive == null) return "disconnected";
        return externalDisk == null ? "empty" : externalDisk.disk == null ? "installer" : "data";
    }

    // Only release mounted media once the replacement has loaded successfully.
    private DiskDrive changeExternalMedium() {
        if (externalDrive != null) {
            externalDrive.remove();
            if (externalDisk != null && externalDisk.store != null) externalDisk.store.close();
            return externalDrive;
        }
        externalPort = node("disk_drive");
        externalDrive = new DiskDrive(externalPort, velocity -> {
            // A guest call is inside a CPU slice. Publish its disk and checkpoint after the slice.
            ejected = externalDisk;
            externalDisk = null;
            checkpointDue = true;
            return true;
        });
        return externalDrive;
    }

    private void closeExternal() {
        if (externalDrive != null) {
            externalDrive.remove();
            externalPort.remove();
            externalDrive = null;
            externalPort = null;
        }
        if (externalDisk != null && externalDisk.store != null) externalDisk.store.close();
        externalDisk = null;
        if (ejected != null && ejected.store != null) ejected.store.close();
        ejected = null;
    }

    void external(String selection) throws IOException {
        if (!openOS || !List.of("installer", "data", "empty", "disconnected").contains(selection))
            throw new IllegalArgumentException("Invalid external disk");
        if (selection.equals(external())) return;
        saveDevices();
        if (selection.equals("disconnected")) closeExternal();
        else {
            try {
                externalDisk = insert(selection, null, 0, true);
                if (!running() && selection.equals("installer") && hardware.chip() != 0) {
                    selectInstaller(externalAddress());
                    return;
                }
            } catch (Exception failure) {
                throw new IOException("Cannot change external disk", failure);
            }
        }
        saveDevices();
    }

    void floppy(String selection) throws IOException {
        if (!openOS || !List.of("installer", "data", "empty").contains(selection))
            throw new IllegalArgumentException("Invalid floppy disk");
        if (selection.equals(floppy())) return;
        if (!selection.equals("empty") && Slot.FLOPPY.limit(hardware.tier()) == 0)
            throw new IllegalArgumentException("No floppy slot");
        saveDevices();
        var old = floppy;
        try {
            floppy = insert(selection, null, 0, false);
            install(hardware);
            if (!running() && selection.equals("installer") && hardware.chip() != 0) selectInstaller(floppyAddress());
            else saveDevices();
        } catch (Exception failure) {
            if (floppy != old && floppy != null) floppy.close();
            floppy = old;
            install(hardware);
            if (failure instanceof IOException io) throw io;
            throw new IOException("Cannot change floppy disk", failure);
        }
        if (old != null) old.close();
    }

    // Upgrade only known stock firmware on explicit installer insertion.
    private void selectInstaller(UUID installer) throws Exception {
        var rom = new Component<>(Eeprom.TYPE, hardware.chip() == 1 ? chip : spare);
        var code = (byte[]) rom.invoke("get", HOST)[0];
        var data = (byte[]) rom.invoke("getData", HOST)[0];
        try {
            OpenOS.prepareBoot(rom.device(), installer);
            saveDevices();
        } catch (Exception failure) {
            rom.invoke("set", HOST, code);
            rom.invoke("setData", HOST, data);
            throw failure;
        }
    }

    private LuaArchitecture architecture(ExecutionContext context) throws Exception {
        if (hardware.gpu() == 0 && !restoring) throw new IllegalStateException("no GPU");
        started = ticks;
        if (!openOS) return new LuaArchitecture(context);
        machine.onShutdown(caller -> drives.values().forEach(d -> d.volumes().close()));
        // Keep the shell on the panel with the keyboard, independent of Lua table order.
        if (temporary == null) {
            OpenOS.prepareBoot(hardware.chip() == 1 ? chip : spare, null);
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

    String hardware() { return hardware.encode(); }

    private void addCard(String key, ComponentNetwork.Node node, Modem modem, int tier, Map<String,Modem.Settings> settings) {
        modems.put(key, new Card(node, modem, tier));
        modem.configure(settings.getOrDefault(key, modem.settings()), new Modem.Host() {
            @Override public boolean active() { return machine.device(node.address()) == modem; }
            @Override public void wake() { if (!running()) power("start"); }
        });
    }

    Map<UUID, String> modemNames() {
        var names = new HashMap<UUID, String>();
        for (String key : hardware.cards()) {
            var card = modems.get(key);
            names.put(card.node().address(), key.equals("linked") ? "Linked card" : key.startsWith("modem") ? "Wired modem" : "Wireless modem T" + card.tier());
        }
        return names;
    }

    Map<Integer, UUID> driveAddresses() {
        var addresses = new TreeMap<Integer, UUID>();
        drives.forEach((number, disk) -> addresses.put(number, disk.raw().address()));
        return addresses;
    }

    private <T> ComponentNetwork.Node part(String name, ComponentType<T> type, T device) {
        var node = runtime.network().addNode(address(name), NETWORK);
        node.attach(new Component<>(type, device), NEIGHBORS);
        return node;
    }

    private ComponentNetwork.Node graphics(int level) {
        return part("gpu", GraphicsCard.TYPE, new GraphicsCard(tier(Math.max(1, level))));
    }

    private static DriveHealth.Settings readWearSettings(Path path) throws IOException {
        var defaults = DriveHealth.Settings.DEFAULT;
        if (Files.notExists(path)) return defaults;
        var settings = new java.util.Properties();
        try (var reader = Files.newBufferedReader(path)) { settings.load(reader); }
        String enabled = settings.getProperty("durabilityEnabled", "false");
        if (!enabled.equals("true") && !enabled.equals("false"))
            throw new IllegalArgumentException("Expected durabilityEnabled=true or false");
        return new DriveHealth.Settings(Boolean.parseBoolean(enabled),
                Integer.parseInt(settings.getProperty("durability", Integer.toString(defaults.durability()))),
                Double.parseDouble(settings.getProperty("readWearChance", Double.toString(defaults.readChance()))),
                Double.parseDouble(settings.getProperty("writeWearChance", Double.toString(defaults.writeChance()))));
    }

    private void openDrive(int number, Integer checksum, int head) throws IOException {
        String suffix = number == 1 ? "" : "-" + number;
        drives.put(number, HardDisk.open(file.getParent(), number, checksum, head, runtime.network(),
                machine.node(), address("drive" + suffix), address("storage" + suffix), wear));
    }

    private ComputerCase inventory(Hardware parts) {
        var slots = new EnumMap<Slot, Part>(Slot.class);
        if (parts.chip() != 0) slots.put(Slot.EEPROM, new Part(Kind.EEPROM, 1, chips[parts.chip() - 1]));
        boolean linked = parts.network().equals("linked");
        if (parts.gpu() != 0) slots.put(linked ? Slot.CARD2 : Slot.CARD1, new Part(Kind.CARD, parts.gpu(), gpuNode));
        var socket = linked ? Slot.CARD1 : Slot.CARD2;
        for (String key : parts.cards()) {
            var card = modems.get(key);
            slots.put(socket, new Part(Kind.CARD, card.tier(), card.node()));
            socket = Slot.CARD3;
        }
        if (floppy != null) slots.put(Slot.FLOPPY, new Part(Kind.FLOPPY, 1, floppy.node));
        if (openOS) {
            for (int number : parts.disks()) {
                var slot = number == parts.bay1() ? Slot.DRIVE1 : Slot.DRIVE2;
                slots.put(slot, new Part(Kind.DRIVE, number, drives.get(number).raw()));
            }
        } else if (parts.bay1() != 1 || parts.bay2() != 0) {
            throw new IllegalArgumentException("The basic console uses its system disk");
        }
        return new ComputerCase(parts.tier(), parts.cpu(), parts.first(), parts.second(), slots);
    }

    private void install(Hardware next) {
        var layout = inventory(next);
        if (hardware.gpu() != next.gpu()) {
            gpuNode.remove();
            gpuNode = graphics(next.gpu());
            layout = inventory(next);
        }
        machine.install(layout);
        drives.forEach((number, disk) -> {
            if (number == next.bay1() || number == next.bay2()) machine.node().connect(disk.storage());
            else machine.node().disconnect(disk.storage());
        });
        hardware = next;
    }

    void configure(String value) throws IOException {
        var next = Hardware.parse(value);
        if (running() && next.tier() != hardware.tier()) throw new IllegalStateException("Power off before changing cases");
        var previous = hardware;
        if (next.equals(previous)) return;
        saveDevices();
        var before = saved;
        try {
            if (openOS) for (int n : next.disks()) if (!drives.containsKey(n)) openDrive(n, null, 0);
            install(next);
            saveDevices();
            saveError = "";
        } catch (IOException failure) {
            if (saved == before && hardware != previous) install(previous);
            throw failure;
        } finally {
            drives.entrySet().removeIf(entry -> {
                int n = entry.getKey();
                if (n == hardware.bay1() || n == hardware.bay2()) return false;
                entry.getValue().close();
                return true;
            });
        }
    }

    int screenTier() { return screenTier(1); }
    int screenTier(int slot) { return monitor(slot).tier().ordinal() + 1; }
    int gpuTier() { return hardware.gpu(); }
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
        tier(graphics);
        if (graphics > Slot.CARD1.limit(hardware.tier())) throw new IllegalArgumentException("GPU exceeds case tier");
        if (current.tier() == nextScreen && gpuTier() == graphics) return;
        boolean restart = running();
        machine.stop();
        if (current.tier() != nextScreen) {
            current.node().remove();
            installScreen(slot, nextScreen);
        }
        if (gpuTier() != graphics) install(hardware.graphics(graphics));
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

    record Activity(long hdd, long fdd, long sequence, List<Beep> tones, Beep fault) {}
    private final java.util.ArrayDeque<Beep> tones = new java.util.ArrayDeque<>();
    private long sequence;

    @Override public void beep(UUID computer, Beep sound) {
        if (tones.size() == 8) tones.removeFirst();
        tones.addLast(sound);
        sequence++;
    }

    // Polling one browser tab must not consume another tab's sounds.
    Activity activity() {
        var fault = state() == Machine.State.CRASHED && machine.lastError() != null
                ? Beep.fault(machine.lastError().getMessage()) : null;
        return new Activity(machine.driveAccesses() + (raid == null ? 0 : raid.controller.accesses()), machine.floppyAccesses() + (externalDrive == null ? 0 : externalDrive.accesses()), sequence, List.copyOf(tones), fault);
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

    void runAsync(Executor workers, Executor owner) {
        machine.runAsync(workers, owner, () -> {
            if (checkpointDue || !running()) checkpoint();
        });
    }

    void awaitExecution() { machine.awaitExecution(); }

    void insertRelay(Computer primary) throws IOException {
        var candidate = new Relay(network, address("relay"), air, new WirelessNetwork.Position(1,0,0));
        var image = file.resolveSibling("relay.bin");
        try {
            if (Files.exists(image)) {
                if (Files.size(image) > 1024 * 1024) throw new IOException("Oversized relay image");
                candidate.restore(Files.readAllBytes(image));
            }
        } catch (IOException failure) {
            candidate.close();
            throw failure;
        }
        relay = candidate;
        network.batch(() -> {
            machine.node().disconnect(primary.machine.node());
            machine.node().connect(relay.side(0));
            primary.machine.node().connect(relay.side(1));
        });
    }

    private void connectRaid() {
        raid = new RaidRack(file.getParent(), new RaidController(runtime.network(), address("raid")), wear);
        machine.node().connect(raid.controller.port());
    }

    RaidRack.View raidView() { return raid == null ? null : raid.view(); }

    void raid(String command) throws IOException {
        if (!openOS) throw new IllegalArgumentException("OpenOS required");
        awaitExecution();
        if (raid != null) raid.change(command);
        else if (command.equals("connect")) connectRaid();
        else throw new IllegalArgumentException("No controller");
        saveDevices();
    }

    void tick() {
        if (!machine.executing()) awaitExecution();
        ticks++;
        machine.power().charge(supply);
        if (relay != null) relay.tick();
        if (raid != null) raid.controller.tick(machine.power());
        boolean wasRunning = running();
        checkpointDue |= ticks % 100 == 0;
        machine.tick();
        if (!machine.executing() && (checkpointDue || (wasRunning && !running()))) checkpoint();
    }

    void key(boolean down, int character, int code) {
        if (!running()) throw new IllegalStateException("Computer is off");
        if (down) keyboard.keyDown(character, code);
        else keyboard.keyUp(character, code);
        machine.wake();
    }

    void paste(String text) {
        if (!running()) throw new IllegalStateException("Computer is off");
        // A clipboard newline would execute shell commands before the user presses Enter.
        keyboard.paste(openOS ? text.replaceAll("[\\r\\n]+", " ") : text);
        machine.wake();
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
        checkpointDue = false;
        try {
            saveDevices();
            saveError = "";
        } catch (IOException e) {
            saveError = "Disk save failed. " + e.getMessage();
        }
    }

    // Checkpoints use disk number order, excluding detached media awaiting close.
    private List<HardDisk> installedDrives() {
        return Arrays.stream(hardware.disks()).sorted().mapToObj(drives::get).toList();
    }

    private void writeLive(DataOutputStream out) throws IOException {
        out.writeLong(ticks - started);
        if (openOS) {
            for (var drive : installedDrives()) drive.volumes().writeMounts(out);
            var tmp = temporary.snapshot();
            out.writeInt(tmp.length);
            out.write(tmp);
        }
        var image = machine.snapshot();
        out.writeInt(image.length);
        out.write(image);
        if (raid != null) raid.controller.writeHandles(machine, out);
        if (disk != null) disk.writeHandles(machine, out);
        if (floppy != null) floppy.files.writeHandles(machine, out);
        if (externalDisk != null) externalDisk.files.writeHandles(machine, out);
        if (openOS) {
            temporary.writeHandles(machine, out);
            for (var drive : installedDrives()) drive.volumes().writeHandles(machine, out);
        }
        for (var monitor : screens.values()) monitor.screen().write(out);
        try {
            var bound = gpuTier() == 0 ? null : machine.node().invoke(gpuNode.address(), "getScreen")[0];
            out.writeUTF(bound == null ? "" : bound.toString());
        } catch (Exception e) {
            throw new IOException("Cannot read GPU binding", e);
        }
        for (String key : hardware.cards()) {
            var ports = modems.get(key).device().openPorts(machine);
            out.writeInt(ports.length);
            for (int port : ports) out.writeInt(port);
        }
        if (gpuTier() != 0) ((GraphicsCard)machine.device(gpuNode.address())).writePages(out);
    }

    private void restoreLive(DataInputStream in, boolean hasPages, boolean hasDrive) throws Exception {
        long elapsed = in.readLong();
        if (elapsed < 0) throw new IOException("Invalid uptime");
        if (hasDrive) for (var disk : installedDrives()) disk.volumes().readMounts(in);
        if (openOS) temporary = MemoryFileSystem.restore(256 * 1024, DeviceImage.read(in, in.readInt(), 2 * CAPACITY));
        restoring = true;
        try { machine.restore(DeviceImage.read(in, in.readInt(), MAX_IMAGE)); }
        finally { restoring = false; }
        started = ticks - elapsed;
        if (raid != null) raid.controller.readHandles(machine, in);
        if (disk != null) disk.readHandles(machine, in);
        if (floppy != null) floppy.files.readHandles(machine, in);
        if (externalDisk != null) externalDisk.files.readHandles(machine, in);
        if (openOS) temporary.readHandles(machine, in);
        if (hasDrive) for (var disk : installedDrives()) disk.volumes().readHandles(machine, in);
        for (var monitor : screens.values()) monitor.screen().read(in);
        var screen = in.readUTF();
        if (!screen.isEmpty() && !Boolean.TRUE.equals(machine.node().invoke(gpuNode.address(), "bind", screen, false)[0]))
            throw new IOException("Invalid GPU binding");
        for (String key : hardware.cards()) {
            int ports = in.readInt();
            if (ports < 0 || ports > 16) throw new IOException("Invalid port count");
            for (int i = 0; i < ports; i++) {
                if (!Boolean.TRUE.equals(machine.node().invoke(modems.get(key).node().address(), "open", in.readInt())[0]))
                    throw new IOException("Invalid modem port");
            }
        }
        if (hasPages && gpuTier() != 0) ((GraphicsCard)machine.device(gpuNode.address())).readPages(machine, in);
        if (in.available() != 0) throw new IOException("Trailing computer data");
    }

    private void saveDevices() throws IOException {
        awaitExecution();
        var bytes = new ByteArrayOutputStream();
        var crc = new CRC32();
        var out = new DataOutputStream(new java.util.zip.CheckedOutputStream(bytes, crc));
        boolean live = running();
        out.writeInt((raid == null ? 0 : RAID) | MODEMS | ASSEMBLED | POWER | (externalDrive == null ? 0 : EXTERNAL) | (openOS ? (live ? LIVE_MEDIA_OS : OPEN_OS_MEDIA) : (live ? LIVE_GPU : FORMAT)));
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
        DiskStore data = floppy == null ? null : floppy.store;
        if (openOS) {
            out.writeBoolean(disk != null);
            out.writeUTF(floppy());
            if (data != null) {
                floppy.disk.flush();
                out.writeInt(DiskStore.checksum(floppy.medium));
                if (live) out.writeInt(floppy.disk.headPosition());
            }
        }
        if (externalDrive != null) {
            out.writeUTF(external());
            if (externalDisk != null && externalDisk.disk != null) {
                externalDisk.disk.flush();
                out.writeInt(DiskStore.checksum(externalDisk.medium));
                if (live) out.writeInt(externalDisk.disk.headPosition());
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
        out.writeUTF(hardware.encode());
        out.writeByte(modems.size());
        for (var entry : modems.entrySet()) {
            var settings = entry.getValue().device().settings();
            out.writeUTF(entry.getKey());
            out.writeDouble(settings.strength());
            out.writeBoolean(settings.wakeMessage() != null);
            if (settings.wakeMessage() != null) out.writeUTF(settings.wakeMessage());
            out.writeBoolean(settings.fuzzy());
        }
        byte[] extra = spare.snapshot();
        out.writeInt(extra.length);
        out.write(extra);
        var media = new ArrayList<DiskStore>();
        if (openOS) for (int n : hardware.disks()) {
            var disk = drives.get(n);
            disk.drive().flush();
            out.writeInt(disk.store().checkpointChecksum(disk.medium()));
            if (live) out.writeInt(disk.drive().headPosition());
            media.add(disk.store());
        }
        if (data != null) media.add(data);
        var external = ejected == null ? externalDisk : ejected;
        if (external != null && external.store != null) media.add(external.store);
        if (raid != null) {
            var image = raid.snapshot();
            out.writeInt(image.length);
            out.write(image);
        }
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
        if (Arrays.equals(saved, image) && media.stream().noneMatch(DiskStore::needsCompaction)) return;
        if (openOS) for (int n : hardware.disks()) {
            var disk = drives.get(n);
            disk.store().stage(disk.medium());
        }
        if (data != null) data.stage(floppy.medium);
        if (external != null && external.store != null) {
            if (ejected != null) external.disk.flush();
            external.store.stage(external.medium);
        }
        Path temp = Files.createTempFile(file.getParent(), "computer-", ".tmp");
        try {
            Files.write(temp, image);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            saved = null;
            // Every pending version belongs to the published checkpoint, even if a sibling fails.
            IOException failed = null;
            for (var store : media) {
                try { store.commit(); }
                catch (IOException e) {
                    if (failed == null) failed = e;
                    else failed.addSuppressed(e);
                }
            }
            if (failed != null) throw failed;
            if (ejected != null && ejected.store != null) ejected.store.close();
            ejected = null;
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
        try (lock; var media = floppy; var controller = raid == null ? null : raid.controller) {
            try {
                saveDevices();
                if (relay != null) {
                    var temp = Files.createTempFile(file.getParent(), "relay", ".tmp");
                    try {
                        Files.write(temp, relay.save());
                        Files.move(temp, file.resolveSibling("relay.bin"), ATOMIC_MOVE, REPLACE_EXISTING);
                    } finally { Files.deleteIfExists(temp); }
                }
            } finally {
                if (relay != null) relay.close();
                machine.close();
                modems.values().forEach(card -> card.node().remove());
                closeExternal();
                drives.values().forEach(HardDisk::close);
            }
        }
    }
}
