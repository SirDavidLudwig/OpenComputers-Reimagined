package li.cil.oc.standalone;

import li.cil.oc.core.device.DiskStore;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.BlockDevice;
import li.cil.oc.core.device.Drive;
import li.cil.oc.core.device.DriveHealth;
import li.cil.oc.core.device.DrivePerformance;
import li.cil.oc.core.device.VolumeManager;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.*;

record HardDisk(DiskStore store, ByteBuffer medium, Drive drive, Node raw, Node storage,
                VolumeManager volumes) implements AutoCloseable {
    static HardDisk open(Path folder, int tier, Integer checksum, int head, ComponentNetwork network,
                         Node computer, UUID address, UUID controller, DriveHealth.Settings wear) throws IOException {
        var profile = switch (tier) {
            case 1 -> DrivePerformance.HDD_ONE;
            case 2 -> DrivePerformance.HDD_TWO;
            case 3 -> DrivePerformance.HDD_THREE;
            default -> throw new IllegalArgumentException("Unknown drive");
        };
        var store = new DiskStore(folder, 1024 * 1024 << (tier - 1),
                tier == 1 ? "drive.ocdisk" : "drive-" + tier + ".ocdisk");
        Node raw = null, storage = null;
        try {
            var medium = store.load(checksum);
            store.health().configure(wear);
            var drive = new Drive(BlockDevice.wrap(medium), profile, store.health());
            drive.restoreHeadPosition(head);
            raw = network.addNode(address, NETWORK);
            raw.attach(new Component<>(Drive.TYPE, drive), NEIGHBORS);
            var volumes = new VolumeManager(network, computer, address);
            storage = network.addNode(controller, NETWORK);
            storage.attach(new Component<>(VolumeManager.TYPE, volumes), NEIGHBORS);
            return new HardDisk(store, medium, drive, raw, storage, volumes);
        } catch (IOException | RuntimeException | Error failure) {
            if (storage != null) storage.remove();
            if (raw != null) raw.remove();
            store.close();
            throw failure;
        }
    }

    @Override public void close() {
        volumes.close();
        storage.remove();
        raw.remove();
        store.close();
    }
}
