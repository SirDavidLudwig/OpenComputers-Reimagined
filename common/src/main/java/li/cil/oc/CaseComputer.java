package li.cil.oc;

import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.*;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.lua.OpenOS;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.*;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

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
    final Machine machine;
    final List<ScreenEntity> screens = new ArrayList<>();
    private static final int FORMAT = 0x4f434301;
    private static final int TMP_SIZE = 256 * 1024;
    private final List<UUID> devices = new ArrayList<>();
    private MemoryFileSystem temporary;
    private FloppyDisk floppy;
    private Node gpu;
    private Eeprom chip;
    private byte[] lastChip;
    private final List<VolumeManager> volumes = new ArrayList<>();
    private final Map<CaseMedia, Runnable> disks = new LinkedHashMap<>();

    CaseComputer(ComputerCaseEntity owner) {
        this.owner = owner;
        runtime = ComputerRuntime.builder(owner).config(OCConfig.computerConfig())
                .architecture("lua", this::architecture).build();
        machine = runtime.createMachine("lua", owner.address());
        var server = owner.getLevel().getServer();
        var workers = OpenComputers.WORKERS.getOrCreate((InjectedAttachmentHolderExtension) server.overworld());
        machine.runAsync(workers, task -> {
            if (!server.isStopped()) server.execute(task);
        }, () -> screens.forEach(ScreenEntity::sync));
    }

    void refreshDisplays() {
        var level = owner.getLevel();
        screens.removeIf(screen -> {
            if (!screen.isRemoved() && screen.computer() == owner) return false;
            screen.disconnect(this);
            return true;
        });
        for (var direction : Direction.values()) {
            var pos = owner.getBlockPos().relative(direction);
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof ScreenEntity screen
                    && !screens.contains(screen) && screen.computer() == owner) {
                screen.connect(this);
                screens.add(screen);
            }
        }
        for (var screen : screens) screen.refresh();
    }

    Node neighbor(UUID parent, String name) {
        return neighbor(UUID.nameUUIDFromBytes((parent + "/" + name).getBytes(StandardCharsets.UTF_8)));
    }

    Node neighbor(UUID id) {
        var node = runtime.network().addNode(id, NETWORK);
        machine.node().connect(node);
        return node;
    }

    private LuaArchitecture architecture(ExecutionContext context) throws Exception {
        if (temporary == null && gpu != null && !screens.isEmpty()) {
            var primary = screens.stream().filter(ScreenEntity::hasKeyboard).findFirst().orElse(screens.getFirst());
            machine.node().invoke(gpu.address(), "bind", primary.address().toString());
        }
        if (temporary == null) temporary = new MemoryFileSystem(TMP_SIZE);
        var tmp = neighbor(owner.address(), "tmp");
        tmp.attach(new Component<>(MemoryFileSystem.TYPE, temporary), NEIGHBORS);
        machine.onShutdown(caller -> {
            tmp.remove();
            temporary = null;
            volumes.forEach(VolumeManager::close);
        });
        return new LuaArchitecture(context, tmp.address());
    }

    long boot(Path folder) throws Exception {
        var parts = new EnumMap<ComputerCase.Slot, ComputerCase.Part>(ComputerCase.Slot.class);
        Cpu cpu = Cpu.NONE;
        Ram ram1 = null, ram2 = null;
        for (var socket : CaseSocket.values()) {
            var stack = owner.parts.getItem(socket.ordinal());
            if (stack.isEmpty()) continue;
            if (!socket.accepts(stack, owner.tier())) throw new IllegalArgumentException("Incompatible hardware");
            var item = (HardwareItem) stack.getItem();
            switch (socket) {
                case CPU -> cpu = Cpu.values()[item.model];
                case RAM1 -> ram1 = Ram.values()[item.model - 1];
                case RAM2 -> ram2 = Ram.values()[item.model - 1];
                default -> parts.put(socket.slot, new ComputerCase.Part(socket.kind, item.tier(), device(folder, stack, item)));
            }
        }
        machine.install(new ComputerCase(owner.tier(), cpu, ram1, ram2, parts));
        refreshDisplays();
        var checkpoint = owner.load(owner.address(), "lua");
        if (checkpoint.isPresent()) return restore(checkpoint.get());
        if (!machine.start()) throw machine.lastError();
        return 0;
    }

    private Node device(Path folder, ItemStack stack, HardwareItem item) throws Exception {
        var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
        boolean fresh = !data.contains("oc_id");
        UUID id = fresh ? UUID.randomUUID() : UUID.fromString(data.getStringOr("oc_id", ""));
        var node = runtime.network().addNode(id, NETWORK);
        devices.add(id);
        switch (item.type) {
            case GPU -> {
                var card = new GraphicsCard(DisplayTier.values()[item.model - 1]);
                node.attach(new Component<>(GraphicsCard.TYPE, card), NEIGHBORS);
                if (gpu == null) gpu = node;
            }
            case MODEM -> node.attach(new Component<>(WiredModem.TYPE, new WiredModem(node)), NEIGHBORS);
            case EEPROM -> {
                if (fresh) {
                    chip = new Eeprom();
                    new Component<>(Eeprom.TYPE, chip).invoke("set", machine, LuaArchitecture.diskFirmware());
                } else {
                    lastChip = data.getByteArray("oc_chip").orElseThrow(IOException::new);
                    chip = Eeprom.restore(lastChip);
                }
                node.attach(new Component<>(Eeprom.TYPE, chip), NEIGHBORS);
            }
            case HDD -> {
                var media = new CaseMedia(folder, id, 1048576 << (item.model - 1), fresh);
                var speed = switch (item.model) {
                    case 1 -> DrivePerformance.HDD_ONE;
                    case 2 -> DrivePerformance.HDD_TWO;
                    default -> DrivePerformance.HDD_THREE;
                };
                var drive = new Drive(BlockDevice.wrap(media.bytes), speed);
                disks.put(media, drive::flush);
                node.attach(new Component<>(Drive.TYPE, drive), NEIGHBORS);
                var manager = new VolumeManager(runtime.network(), machine.node(), id);
                volumes.add(manager);
                neighbor(id, "storage").attach(new Component<>(VolumeManager.TYPE, manager), NEIGHBORS);
            }
            case FLOPPY -> {
                var media = new CaseMedia(folder, id, FloppyDisk.CAPACITY, fresh);
                try {
                    floppy = new FloppyDisk(BlockDevice.wrap(media.bytes));
                    disks.put(media, floppy::flush);
                    node.attach(new Component<>(MemoryFileSystem.TYPE, floppy.filesystem()), NEIGHBORS);
                } catch (Exception failure) {
                    media.close();
                    throw failure;
                }
            }
            case INSTALLER -> node.attach(OpenOS.installer(), NEIGHBORS);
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
        if (temporary == null || !LuaArchitecture.supportsSnapshots()) return;
        owner.save(owner.address(), "lua", DeviceImage.encode(FORMAT, out -> {
            out.writeUTF(owner.getLevel().dimension().identifier().toString());
            out.writeLong(owner.getBlockPos().asLong());
            out.writeLong(uptime);
            out.writeInt(devices.size());
            for (var id : devices) out.writeUTF(id.toString());
            for (var disk : disks.keySet()) out.writeInt(DiskStore.checksum(disk.bytes));
            for (var volume : volumes) volume.writeMounts(out);
            writeBytes(out, temporary.snapshot());
            writeBytes(out, machine.snapshot());
            temporary.writeHandles(machine, out);
            for (var volume : volumes) volume.writeHandles(machine, out);
            if (floppy != null) out.writeInt(floppy.headPosition());
            out.writeInt(screens.size());
            for (var screen : screens) {
                out.writeUTF(screen.address().toString());
                screen.display.write(out);
            }
            for (var id : devices) {
                switch (machine.device(id)) {
                    case MemoryFileSystem fs -> fs.writeHandles(machine, out);
                    case Drive drive -> out.writeInt(drive.headPosition());
                    case GraphicsCard card -> {
                        try {
                            var bound = machine.node().invoke(id, "getScreen")[0];
                            out.writeUTF(bound == null ? "" : bound.toString());
                        } catch (Exception e) {
                            throw new IOException("Cannot read GPU binding", e);
                        }
                        card.writePages(out);
                    }
                    case WiredModem modem -> {
                        var ports = modem.openPorts(machine);
                        out.writeInt(ports.length);
                        for (int port : ports) out.writeInt(port);
                    }
                    default -> { }
                }
            }
        }));
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private long restore(byte[] image) throws Exception {
        var in = DeviceImage.open(FORMAT, image);
        if (!owner.getLevel().dimension().identifier().toString().equals(in.readUTF())
                || owner.getBlockPos().asLong() != in.readLong())
            throw new IOException("Checkpoint belongs to a different case location");
        long uptime = in.readLong();
        if (uptime < 0 || in.readInt() != devices.size()) throw new IOException("Invalid case state");
        for (var id : devices)
            if (!id.toString().equals(in.readUTF())) throw new IOException("Case hardware changed");
        for (var disk : disks.keySet())
            if (in.readInt() != DiskStore.checksum(disk.bytes)) throw new IOException("Disk changed since save");
        for (var volume : volumes) volume.readMounts(in);
        temporary = MemoryFileSystem.restore(TMP_SIZE, DeviceImage.read(in, in.readInt(), 2 * 1024 * 1024));
        machine.restore(DeviceImage.read(in, in.readInt(), image.length));
        temporary.readHandles(machine, in);
        for (var volume : volumes) volume.readHandles(machine, in);
        if (floppy != null) floppy.restoreHeadPosition(in.readInt());
        int count = in.readInt();
        if (count < 0 || count > 6) throw new IOException("Invalid screen count");
        for (int i = 0; i < count; i++) {
            var id = UUID.fromString(in.readUTF());
            var screen = screens.stream().filter(s -> s.address().equals(id)).findFirst();
            // An adjacent panel can be in a chunk that hasn't loaded yet.
            var display = screen.isPresent() ? screen.get().display : new TextScreen(DisplayTier.THREE);
            display.read(in);
        }
        for (var id : devices) {
            switch (machine.device(id)) {
                case MemoryFileSystem fs -> fs.readHandles(machine, in);
                case Drive drive -> drive.restoreHeadPosition(in.readInt());
                case GraphicsCard card -> {
                    String bound = in.readUTF();
                    if (!bound.isEmpty() && machine.node().canReach(UUID.fromString(bound)))
                        machine.node().invoke(id, "bind", bound, false);
                    card.readPages(machine, in);
                }
                case WiredModem ignored -> {
                    int ports = in.readInt();
                    if (ports < 0 || ports > 16) throw new IOException("Invalid port count");
                    for (int i = 0; i < ports; i++)
                        if (!Boolean.TRUE.equals(machine.node().invoke(id, "open", in.readInt())[0]))
                            throw new IOException("Invalid modem port");
                }
                default -> { }
            }
        }
        if (in.available() != 0) throw new IOException("Trailing case data");
        return uptime;
    }

    void save() throws IOException {
        machine.awaitExecution();
        IOException failure = null;
        for (var entry : disks.entrySet()) {
            try {
                entry.getValue().run();
                entry.getKey().save();
            } catch (IOException | RuntimeException problem) {
                if (failure == null) failure = new IOException("Could not save disk", problem);
                else failure.addSuppressed(problem);
            }
        }
        if (chip != null) {
            var current = chip.snapshot();
            if (!Arrays.equals(current, lastChip)) {
                var stack = owner.parts.getItem(CaseSocket.EEPROM.ordinal());
                CustomData.update(CUSTOM_DATA, stack, tag -> tag.putByteArray("oc_chip", current));
                lastChip = current;
                owner.setChanged();
            }
        }
        if (failure != null) throw failure;
    }

    @Override public void close() throws IOException {
        try {
            machine.close();
            save();
        } finally {
            for (var screen : screens) screen.disconnect(this);
            for (var disk : disks.keySet()) {
                try { disk.close(); }
                catch (IOException e) { OpenComputers.LOGGER.warn("Could not release disk", e); }
            }
        }
    }
}
