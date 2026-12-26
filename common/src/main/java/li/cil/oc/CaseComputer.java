package li.cil.oc;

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

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static li.cil.oc.core.network.Visibility.NETWORK;
import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;

/** Server-owned session. Only the item identities, firmware and world media outlive it. */
final class CaseComputer implements AutoCloseable {
    private final ComputerCaseEntity owner;
    private final ComputerRuntime runtime;
    final Machine machine;
    final List<ScreenEntity> screens = new ArrayList<>();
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
        for (var screen : screens) screen.refresh(this);
    }

    Node neighbor() { return neighbor(UUID.randomUUID()); }

    Node neighbor(UUID id) {
        var node = runtime.network().addNode(id, NETWORK);
        machine.node().connect(node);
        return node;
    }

    private LuaArchitecture architecture(ExecutionContext context) throws Exception {
        if (gpu != null && !screens.isEmpty()) {
            var primary = screens.stream().filter(ScreenEntity::hasKeyboard).findFirst().orElse(screens.getFirst());
            machine.node().invoke(gpu.address(), "bind", primary.address().toString());
        }
        var tmp = neighbor();
        tmp.attach(new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(256 * 1024)), NEIGHBORS);
        machine.onShutdown(caller -> {
            tmp.remove();
            volumes.forEach(VolumeManager::close);
        });
        return new LuaArchitecture(context, tmp.address());
    }

    void boot(Path folder) throws Exception {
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
        if (!machine.start()) throw machine.lastError();
    }

    private Node device(Path folder, ItemStack stack, HardwareItem item) throws Exception {
        var data = stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
        boolean fresh = !data.contains("oc_id");
        UUID id = fresh ? UUID.randomUUID() : UUID.fromString(data.getStringOr("oc_id", ""));
        var node = runtime.network().addNode(id, NETWORK);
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
                neighbor().attach(new Component<>(VolumeManager.TYPE, manager), NEIGHBORS);
            }
            case FLOPPY -> {
                var media = new CaseMedia(folder, id, FloppyDisk.CAPACITY, fresh);
                try {
                    var floppy = new FloppyDisk(BlockDevice.wrap(media.bytes));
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

    void save() throws IOException {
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
