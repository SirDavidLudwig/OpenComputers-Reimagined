package li.cil.oc.world.level.block.entity;

import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.*;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.lua.OpenOS;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.*;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.level.redstone.Redstone;
import li.cil.oc.world.level.storage.CaseMedia;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static li.cil.oc.core.network.Visibility.NETWORK;
import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;

/** Server-owned session. */
final class CaseComputer implements AutoCloseable {
    final ComputerCaseEntity owner;
    private final ComputerRuntime runtime;
    private final Set<Node> owned = new HashSet<>();
    final Machine machine;
    final List<ScreenEntity> screens = new ArrayList<>();
    private Map<UUID, String> discovery;
    private static final int FORMAT = 0x4f434301;
    private final Map<UUID, byte[]> pendingFiles = new HashMap<>();
    private int reconnectTicks;
    private static final int TMP_SIZE = 256 * 1024;
    private record Installed(ItemStack stack, Node node) {}
    private record Disk(DiskFile media, Runnable flush) {
        void save() throws IOException {
            flush.run();
            media.save();
        }
    }

    // Socket order is the checkpoint order, independent of insertion history.
    private final List<Installed> expansion = new ArrayList<>();
    private List<Installed> hardware() {
        var devices = new ArrayList<>(installed.values());
        devices.addAll(expansion);
        return devices;
    }
    private final Map<CaseSocket, Installed> installed = new EnumMap<>(CaseSocket.class);
    private final Map<CaseSocket, Node> controllers = new EnumMap<>(CaseSocket.class);
    private MemoryFileSystem temporary;
    private FloppyDisk floppy;
    private Eeprom chip;
    private ItemStack processor;
    private byte[] lastChip;
    private final Map<CaseSocket, VolumeManager> volumes = new EnumMap<>(CaseSocket.class);
    private final Map<CaseSocket, Disk> disks = new EnumMap<>(CaseSocket.class);

    CaseComputer(ComputerCaseEntity owner) {
        this.owner = owner;
        runtime = ComputerRuntime.builder(owner).config(OCConfig.computerConfig())
                .architecture("lua", this::architecture).build();
        machine = runtime.createMachine("lua", owner.address());
        var server = owner.getLevel().getServer();
        var workers = LevelComputers.workers(server);
        machine.runAsync(workers, task -> {
            if (!server.isStopped()) server.execute(task);
        }, () -> owner.executionFinished(this));
    }

    void driveHealth(java.util.function.BiConsumer<Integer, Double> report) {
        disks.forEach((slot, disk) -> {
            if (slot != CaseSocket.FLOPPY) report.accept(slot == CaseSocket.HDD1 ? 1 : 2,
                    disk.media.health().percent());
        });
    }

    void refreshDisplays() {
        var devices = machine.node().components();
        if (discovery == devices) return;
        discovery = devices;
        screens.removeIf(screen -> screen.isRemoved() || !devices.containsKey(screen.address()));
        devices.forEach((id, kind) -> {
            if (!kind.equals("screen")) return;
            var screen = owner.grid.screens.get(id);
            screen.display = (TextScreen) machine.device(id);
            if (!screens.contains(screen)) screens.add(screen);
        });
    }

    private Node ownedNode(UUID id) {
        var node = runtime.network().addNode(id, NETWORK);
        owned.add(node);
        return node;
    }

    private void release(Node node) {
        owned.remove(node);
        node.remove();
    }

    Node neighbor(UUID parent, String name) {
        return neighbor(UUID.nameUUIDFromBytes((parent + "/" + name).getBytes(StandardCharsets.UTF_8)));
    }

    Node neighbor(UUID id) {
        var node = ownedNode(id);
        machine.node().connect(node);
        return node;
    }

    private LuaArchitecture architecture(ExecutionContext context) throws Exception {
        var gpu = hardware().stream().map(Installed::node)
                .filter(n -> machine.device(n.address()) instanceof GraphicsCard).findFirst().orElse(null);
        if (temporary == null && gpu != null && !screens.isEmpty()) {
            var primary = screens.stream().filter(ScreenEntity::hasKeyboard).findFirst().orElse(screens.getFirst());
            machine.node().invoke(gpu.address(), "bind", primary.address().toString());
        }
        if (temporary == null) {
            OpenOS.prepareBoot(chip, null);
            temporary = new MemoryFileSystem(TMP_SIZE);
        }
        var tmp = neighbor(owner.address(), "tmp");
        tmp.attach(new Component<>(MemoryFileSystem.TYPE, temporary), NEIGHBORS);
        machine.onShutdown(caller -> {
            release(tmp);
            temporary = null;
            volumes.values().forEach(VolumeManager::close);
        });
        return new LuaArchitecture(context, tmp.address());
    }

    long boot(Path folder) throws Exception {
        reconfigure(folder);
        if (owner instanceof RobotComputer mobile) {
            neighbor(owner.address(), mobile.drone == null ? "robot" : "drone").attach(mobile.upgrades.tanks.controller(), NEIGHBORS);
            mobile.upgrades.attach(this);
            for (var stack : mobile.bays.getItems()) {
                if (!(stack.getItem() instanceof HardwareItem card)) continue;
                var node = device(folder,CaseSocket.CARD4,stack,card);
                machine.node().connect(node);
                expansion.add(new Installed(stack,node));
            }
        }
        if (owner instanceof TabletComputer tablet) tablet.attach(this);
        if (owner instanceof MicrocontrollerEntity controller) controller.attach(this);
        machine.node().connect(owner.port);
        var checkpoint = owner.load(owner.address(), "lua");
        if (checkpoint.isPresent()) {
            long uptime = restore(checkpoint.get());
            // OC's 0.25 second settling time. The first tick consumes one count before dispatch.
            machine.pause(6);
            return uptime;
        }
        refreshDisplays();
        if (!machine.start()) throw machine.lastError();
        return 0;
    }

    void reconfigure(Path folder) throws Exception {
        var current = owner.parts.getItem(CaseSocket.CPU.ordinal());
        if (processor != null && processor != current) {
            machine.stop();
            return;
        }
        processor = current;
        var parts = new EnumMap<ComputerCase.Slot, ComputerCase.Part>(ComputerCase.Slot.class);
        Cpu cpu = Cpu.NONE;
        var memory = new ArrayList<Ram>();
        var buses = new ArrayList<Integer>();
        for (var socket : CaseSocket.values()) {
            var stack = owner.parts.getItem(socket.ordinal());
            var previous = installed.get(socket);
            if (previous != null && (stack.isEmpty() || previous.stack != stack)) unplug(socket);
            if (stack.isEmpty()) continue;
            if (!socket.accepts(stack, owner.tier(), owner instanceof ServerBlade)) throw new IllegalArgumentException("Incompatible hardware");
            var item = (HardwareItem) stack.getItem();
            switch (socket) {
                case CPU -> {
                    cpu = Cpu.values()[item.tier()];
                    if (item.type == HardwareItem.Type.APU && !installed.containsKey(socket)) {
                        var gpu = device(folder, socket, stack, item);
                        machine.node().connect(gpu);
                        installed.put(socket, new Installed(stack, gpu));
                    }
                }
                case RAM1, RAM2, RAM3, RAM4 -> memory.add(Ram.values()[item.model - 1]);
                case BUS1, BUS2, BUS3 -> buses.add(item.model);
                default -> {
                    if (!installed.containsKey(socket)) {
                        var node = device(folder, socket, stack, item);
                        installed.put(socket, new Installed(stack, node));
                    }
                    parts.put(socket.slot, new ComputerCase.Part(socket.kind, item.tier(), installed.get(socket).node));
                }
            }
        }
        machine.install(new ComputerCase(owner.tier(), cpu, memory, parts, owner instanceof ServerBlade, buses));
        if (owner instanceof ServerBlade blade) patchCards(blade);
    }

    void moved() {
        for (var part : hardware())
            if (machine.device(part.node.address()) instanceof Modem modem) modem.relocate(owner.radioPosition());
    }

    void patchCards(ServerBlade blade) {
        for (var part : hardware())
            if (machine.device(part.node.address()) instanceof Modem modem) blade.patch(modem, part.stack);
    }

    void sampleRadios() {
        if (owner.grid.radios.isEmpty()) return;
        for (var part : hardware()) {
            if (machine.device(part.node.address()) instanceof AdvancedRedstone radio) radio.sample();
        }
    }

    void redstoneChanged(int side, int old, int value) {
        for (var part : hardware()) {
            var device = machine.device(part.node.address());
            if (device instanceof Redstone || device instanceof AdvancedRedstone)
                part.node.emit("redstone_changed",side,old,value);
        }
    }

    private void unplug(CaseSocket socket) throws IOException {
        var disk = disks.get(socket);
        if (disk != null) {
            disk.save();
            if (volumes.containsKey(socket)) {
                volumes.remove(socket).close();
                release(controllers.remove(socket));
            }
            disks.remove(socket).media.close();
        }
        if (socket == CaseSocket.EEPROM) {
            chip = null;
            lastChip = null;
        }
        if (socket == CaseSocket.FLOPPY) floppy = null;
        release(installed.remove(socket).node);
    }

    private Node device(Path folder, CaseSocket socket, ItemStack stack, HardwareItem item) throws Exception {
        var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
        boolean fresh = !data.contains("oc_id");
        UUID id = fresh ? UUID.randomUUID() : UUID.fromString(data.getStringOr("oc_id", ""));
        var node = ownedNode(id);
        switch (item.type) {
            case GPU, APU -> {
                var card = new GraphicsCard(DisplayTier.values()[item.model - 1]);
                node.attach(new Component<>(GraphicsCard.TYPE, card), NEIGHBORS);
            }
            case DEBUG -> node.attach(new Component<>(DebugCard.TYPE, owner), NEIGHBORS);
            case DATA -> node.attach(DataCard.create(item.model), NEIGHBORS);
            case INTERNET -> node.attach(new Component<>(InternetCard.TYPE, new InternetCard(owner.grid.internet())), NEIGHBORS);
            case REDSTONE -> {
                if (item.model == 2) node.attach(new Component<>(AdvancedRedstone.TYPE,
                        new AdvancedRedstone(owner,node,stack)),NEIGHBORS);
                else node.attach(new Component<>(Redstone.TYPE,owner.redstone),NEIGHBORS);
            }
            case MODEM, WIRELESS, LINKED -> owner.attachModem(node, stack, item);
            case EEPROM -> {
                if (fresh && !data.contains("oc_chip")) {
                    chip = new Eeprom();
                    new Component<>(Eeprom.TYPE, chip).invoke("set", (name, args) -> false,
                            data.getBooleanOr("oc_hover",false)
                                    ? "local d=component.proxy(component.list('drone')()) d.setLightColor(65535) d.setStatusText('Hovering') while true do computer.pullSignal() end"
                                    : LuaArchitecture.diskFirmware());
                } else {
                    lastChip = data.getByteArray("oc_chip").orElseThrow(IOException::new);
                    chip = Eeprom.restore(lastChip);
                }
                node.attach(new Component<>(Eeprom.TYPE, chip), NEIGHBORS);
            }
            case HDD -> {
                var media = new DiskFile(folder, id, 1048576 << (item.model - 1), fresh);
                var speed = switch (item.model) {
                    case 1 -> DrivePerformance.HDD_ONE;
                    case 2 -> DrivePerformance.HDD_TWO;
                    default -> DrivePerformance.HDD_THREE;
                };
                media.health().configure(OCConfig.driveHealth());
                var drive = new Drive(BlockDevice.wrap(media.bytes), speed, media.health());
                disks.put(socket, new Disk(media, drive::flush));
                node.attach(new Component<>(Drive.TYPE, drive), NEIGHBORS);
                var manager = new VolumeManager(runtime.network(), machine.node(), id);
                volumes.put(socket, manager);
                var storage = neighbor(id, "storage");
                controllers.put(socket, storage);
                storage.attach(new Component<>(VolumeManager.TYPE, manager), NEIGHBORS);
            }
            case FLOPPY -> {
                var media = new DiskFile(folder, id, FloppyDisk.CAPACITY, fresh);
                try {
                    floppy = new FloppyDisk(BlockDevice.wrap(media.bytes));
                    disks.put(socket, new Disk(media, floppy::flush));
                    node.attach(new Component<>(MemoryFileSystem.TYPE, floppy.filesystem()), NEIGHBORS);
                } catch (Exception failure) {
                    media.close();
                    throw failure;
                }
            }
            case INSTALLER -> node.attach(CaseMedia.installer(stack), NEIGHBORS);
            default -> throw new IllegalArgumentException("Invalid device");
        }
        if (fresh) {
            CustomData.update(CUSTOM_DATA, stack, tag -> tag.putString("oc_id", id.toString()));
            owner.setChanged();
        }
        return node;
    }

    void checkpoint(long uptime) throws IOException {
        save();
        if (temporary == null) return;
        var devices = devices();
        owner.save(owner.address(), "lua", DeviceImage.encode(FORMAT, out -> {
            out.writeUTF(owner.getLevel().dimension().identifier().toString());
            out.writeLong(owner.getBlockPos().asLong());
            out.writeLong(uptime);
            out.writeInt(devices.size());
            for (var id : devices) out.writeUTF(id.toString());
            for (var disk : disks.values()) out.writeInt(disk.media.checksum());
            for (var volume : volumes.values()) volume.writeMounts(out);
            writeBytes(out, temporary.snapshot());
            writeBytes(out, machine.snapshot());
            temporary.writeHandles(machine, out);
            for (var volume : volumes.values()) volume.writeHandles(machine, out);
            if (floppy != null) out.writeInt(floppy.headPosition());
            // Legacy checkpoints duplicated screen buffers. Only the physical screen owns them now.
            out.writeInt(0);
            for (var id : devices) {
                switch (machine.device(id)) {
                    case MemoryFileSystem fs -> fs.writeHandles(machine, out);
                    case Drive drive -> out.writeInt(drive.headPosition());
                    case GraphicsCard card -> {
                        out.writeUTF(Objects.toString(card.binding(), ""));
                        card.writePages(out);
                    }
                    case Modem modem -> {
                        var ports = modem.openPorts(machine);
                        out.writeInt(ports.length);
                        for (int port : ports) out.writeInt(port);
                    }
                    default -> { }
                }
            }
            // Old checkpoints end here. Only save descriptors owned by this computer.
            var handles = new HashMap<>(pendingFiles);
            for (var id : machine.node().components().keySet()) {
                if (machine.device(id) instanceof RaidController raid) raid.save();
                var file = externalFile(id);
                if (file == null) continue;
                var fs = file.fs;
                synchronized (fs.mutex()) {
                    if (file.drive != null && !file.drive.saveDisk()) throw new IOException("External floppy save failed");
                    if (fs.hasHandles(machine)) {
                        var bytes = new ByteArrayOutputStream();
                        fs.writeHandles(machine, new DataOutputStream(bytes));
                        handles.put(file.mount, bytes.toByteArray());
                    }
                }
            }
            out.writeInt(handles.size());
            for (var entry : handles.entrySet()) {
                out.writeUTF(entry.getKey().toString());
                writeBytes(out, entry.getValue());
            }
        }));
    }

    private record ExternalFile(UUID mount, MemoryFileSystem fs, DiskDriveEntity drive) {}

    private ExternalFile externalFile(UUID id) {
        if (machine.device(id) instanceof MemoryFileSystem fs && fs.mutex() instanceof RaidController)
            return new ExternalFile(id, fs, null);
        var drive = owner.grid.drives.get(id);
        if (drive == null) return null;
        var media = ((DiskDrive) machine.device(id)).mediaAddress();
        return media != null && machine.device(media) instanceof MemoryFileSystem fs
                ? new ExternalFile(drive.mount, fs, drive) : null;
    }

    void reconnectFiles() {
        if (pendingFiles.isEmpty()) return;
        for (var id : machine.node().components().keySet()) {
            var file = externalFile(id);
            if (file == null) continue;
            var bytes = pendingFiles.remove(file.mount);
            if (bytes == null) continue;
            var fs = file.fs;
            synchronized (fs.mutex()) {
                try {
                    fs.readHandles(machine, new DataInputStream(new ByteArrayInputStream(bytes)));
                } catch (IOException changed) {
                    fs.detach(machine);
                    OpenComputers.LOGGER.warn("Could not reopen external files", changed);
                }
            }
        }
        if (--reconnectTicks == 0) pendingFiles.clear();
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private List<UUID> devices() {
        return hardware().stream().map(part -> part.node.address()).toList();
    }

    private long restore(byte[] image) throws Exception {
        var devices = devices();
        var in = DeviceImage.open(FORMAT, image);
        if (!owner.getLevel().dimension().identifier().toString().equals(in.readUTF())
                || owner.getBlockPos().asLong() != in.readLong())
            throw new IOException("Checkpoint belongs to a different case location");
        long uptime = in.readLong();
        if (uptime < 0 || in.readInt() != devices.size()) throw new IOException("Invalid case state");
        for (var id : devices)
            if (!id.toString().equals(in.readUTF())) throw new IOException("Case hardware changed");
        for (var disk : disks.values())
            if (in.readInt() != disk.media.checksum()) throw new IOException("Disk changed since save");
        for (var volume : volumes.values()) volume.readMounts(in);
        temporary = MemoryFileSystem.restore(TMP_SIZE, DeviceImage.read(in, in.readInt(), 2 * 1024 * 1024));
        machine.restore(DeviceImage.read(in, in.readInt(), image.length));
        temporary.readHandles(machine, in);
        for (var volume : volumes.values()) volume.readHandles(machine, in);
        if (floppy != null) floppy.restoreHeadPosition(in.readInt());
        int count = in.readInt();
        if (count < 0 || count > 6) throw new IOException("Invalid screen count");
        for (int i = 0; i < count; i++) {
            var id = UUID.fromString(in.readUTF());
            var screen = owner.grid.screens.get(id);
            // Early saves kept the only copy in the case. Never overwrite a panel's own frame.
            var buffer = screen != null && screen.display == null && machine.device(id) instanceof TextScreen live
                    ? live : new TextScreen(DisplayTier.THREE);
            buffer.read(in);
        }
        for (var id : devices) {
            switch (machine.device(id)) {
                case MemoryFileSystem fs -> fs.readHandles(machine, in);
                case Drive drive -> drive.restoreHeadPosition(in.readInt());
                case GraphicsCard card -> {
                    String bound = in.readUTF();
                    if (!bound.isEmpty()) card.restoreBinding(UUID.fromString(bound));
                    card.readPages(machine, in);
                }
                case Modem ignored -> {
                    int ports = in.readInt();
                    if (ports < 0 || ports > 16) throw new IOException("Invalid port count");
                    for (int i = 0; i < ports; i++)
                        if (!Boolean.TRUE.equals(machine.node().invoke(id, "open", in.readInt())[0]))
                            throw new IOException("Invalid modem port");
                }
                default -> { }
            }
        }
        if (in.available() > 0) {
            int countFiles = in.readInt();
            if (countFiles < 0 || countFiles > 1024) throw new IOException("Invalid external drive count");
            for (int i = 0; i < countFiles; i++)
                pendingFiles.put(UUID.fromString(in.readUTF()), DeviceImage.read(in, in.readInt(), 128 * 1024));
            reconnectTicks = 6;
        }
        if (in.available() != 0) throw new IOException("Trailing case data");
        return uptime;
    }

    void save() throws IOException {
        IOException failure = null;
        for (var disk : disks.values()) {
            try {
                disk.save();
            } catch (IOException | RuntimeException problem) {
                if (failure == null) failure = new IOException("Could not save disk", problem);
                else failure.addSuppressed(problem);
            }
        }
        saveChip();
        if (failure != null) throw failure;
    }

    void saveChip() throws IOException {
        if (chip != null) {
            var current = chip.snapshot();
            if (!Arrays.equals(current, lastChip)) {
                var stack = installed.get(CaseSocket.EEPROM).stack;
                CustomData.update(CUSTOM_DATA, stack, tag -> tag.putByteArray("oc_chip", current));
                lastChip = current;
                owner.setChanged();
            }
        }
    }

    @Override public void close() throws IOException {
        try {
            machine.awaitExecution();
            // A suspended machine must not send a shutdown frame to a still-loaded screen.
            if (owner.powered() && owner.hasCheckpoint()) machine.node().disconnect(owner.port);
            refreshDisplays();
            machine.close();
            save();
        } finally {
            // Restore can fail after mounting volumes but before Lua registers its shutdown hook.
            volumes.values().forEach(VolumeManager::close);
            for (var node : owned) node.remove();
            for (var screen : screens) screen.shutdown();
            for (var disk : disks.values()) {
                try { disk.media.close(); }
                catch (IOException e) { OpenComputers.LOGGER.warn("Could not release disk", e); }
            }
        }
    }
}
