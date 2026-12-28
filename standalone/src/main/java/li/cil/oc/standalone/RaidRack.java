package li.cil.oc.standalone;

import li.cil.oc.core.device.DeviceImage;
import li.cil.oc.core.device.DiskFile;
import li.cil.oc.core.device.DriveHealth;
import li.cil.oc.core.device.RaidArray;
import li.cil.oc.core.device.RaidController;

import java.io.*;
import java.nio.file.Path;
import java.util.*;

/** The standalone equivalent of a player's inventory and six physical slots. */
final class RaidRack {
    private static final int FORMAT = 0x52414301;
    private final Path folder;
    private final Map<UUID,Integer> inventory = new LinkedHashMap<>();
    private final Map<Integer,UUID> slots = new TreeMap<>();
    final RaidController controller;

    private final DriveHealth.Settings wear;

    RaidRack(Path folder, RaidController controller, DriveHealth.Settings wear) {
        this.wear = wear;
        this.folder = folder;
        this.controller = controller;
    }

    record View(String status, String level, String drive, double progress, int errors,
                List<Map<String,Object>> disks, Map<UUID,Integer> spares) {}

    View view() {
        synchronized (controller) {
            var spares = new LinkedHashMap<>(inventory);
            slots.values().forEach(spares::remove);
            return new View(controller.status(), controller.level(), controller.address(), controller.progress(),
                    controller.errors(), controller.disks(), spares);
        }
    }

    private void insert(int bay, UUID id, int tier, boolean fresh) throws IOException {
        if (tier < 1 || tier > 3 || bay < 1 || bay > RaidArray.BAYS || slots.containsKey(bay)
                || slots.containsValue(id)) throw new IllegalArgumentException("Invalid disk or bay");
        var disk = new DiskFile(folder, id, 1048576 << (tier - 1), fresh);
        try {
            disk.health().configure(wear);
            controller.insert(bay, disk);
        } catch (IOException | RuntimeException failure) {
            disk.close();
            throw failure;
        }
        slots.put(bay, id);
        inventory.put(id, tier);
    }

    void change(String command) throws IOException {
        var args = command.split(" ", -1);
        int length = switch (args[0]) {
            case "new", "insert" -> 3;
            case "scrub" -> 1;
            default -> 2;
        };
        if (args.length != length) throw new IllegalArgumentException("Invalid RAID arguments");
        int bay = length > 1 && !args[0].equals("create") ? Integer.parseInt(args[1]) : 0;
        switch (args[0]) {
            case "new" -> {
                if (inventory.size() >= 256) throw new IllegalArgumentException("Disk inventory full");
                insert(bay, UUID.randomUUID(), Integer.parseInt(args[2]), true);
            }
            case "insert" -> {
                var id = UUID.fromString(args[2]);
                insert(bay, id, inventory.getOrDefault(id, 0), false);
            }
            case "eject" -> {
                if (!slots.containsKey(bay)) throw new IllegalArgumentException("Empty bay");
                controller.eject(bay);
                slots.remove(bay);
            }
            case "create" -> controller.create(args[1], List.copyOf(slots.keySet()));
            case "rebuild" -> controller.rebuild(bay, 0);
            case "scrub" -> controller.scrub();
            default -> throw new IllegalArgumentException("Unknown RAID action");
        }
    }

    byte[] snapshot() throws IOException {
        return DeviceImage.encode(FORMAT, out -> {
            out.writeInt(inventory.size());
            for (var disk : inventory.entrySet()) {
                out.writeUTF(disk.getKey().toString());
                out.writeByte(disk.getValue());
            }
            out.writeByte(slots.size());
            for (var slot : slots.entrySet()) {
                out.writeByte(slot.getKey());
                out.writeUTF(slot.getValue().toString());
            }
            out.write(controller.snapshot());
        });
    }

    void restore(byte[] image) throws IOException {
        var in = DeviceImage.open(FORMAT, image);
        int count = in.readInt();
        if (count < 0 || count > 256) throw new IOException("Invalid disk inventory");
        for (int i = 0; i < count; i++) {
            var id = UUID.fromString(in.readUTF());
            int tier = in.readUnsignedByte();
            if (tier < 1 || tier > 3 || inventory.put(id, tier) != null) throw new IOException("Invalid disk");
        }
        for (int i = in.readUnsignedByte(); i > 0; i--) {
            int bay = in.readUnsignedByte();
            var id = UUID.fromString(in.readUTF());
            insert(bay, id, inventory.getOrDefault(id, 0), false);
        }
        controller.restore(in.readAllBytes());
    }
}
