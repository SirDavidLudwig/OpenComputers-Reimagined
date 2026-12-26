package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;

import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;

/** Native filesystem service. The caller supplies the block range, including for a whole disk. */
public final class VolumeManager {
    public static final ComponentType<VolumeManager> TYPE = new ComponentType<>("storage", Map.of(
            "getDrive", new Callback<>("Raw drive address", (m,c,a) -> new Object[]{m.address.toString()}),
            "volumes", new Callback<>("Mounted ranges", (m,c,a) -> new Object[]{m.mounts.entrySet().stream()
                    .map(e -> Map.of("start", e.getKey(), "count", e.getValue().count,
                            "address", e.getValue().node.address().toString())).toList()}),
            "format", new Callback<>("Format and mount start, count[, label, force]", (m,c,a) -> m.open(a, true)),
            "mount", new Callback<>("Mount a native filesystem at start, count", (m,c,a) -> m.open(a, false)),
            "unmount", new Callback<>("Release a mounted range by starting sector", (m,c,a) -> m.unmount(a.checkInteger(0)))
    ), 0);
    // The backing drive already consumes its hardware slot.
    private static final ComponentType<MemoryFileSystem> VOLUME =
            new ComponentType<>("filesystem", MemoryFileSystem.TYPE.methods(), 0);

    private record Mount(int count, ComponentNetwork.Node node, MemoryFileSystem fs) {}
    private final Map<Integer, Mount> mounts = new TreeMap<>();
    private final ComponentNetwork network;
    private final ComponentNetwork.Node computer;
    private final UUID address;

    public VolumeManager(ComponentNetwork network, ComponentNetwork.Node computer, UUID address) {
        this.network = network;
        this.computer = computer;
        this.address = address;
    }

    private Drive drive() {
        if (computer.device(address) instanceof Drive drive) return drive;
        throw new IllegalArgumentException("no such drive");
    }

    private Object[] open(Arguments args, boolean format) {
        int start = args.checkInteger(0);
        int count = args.checkInteger(1);
        try {
            if (count < 2) throw new IllegalArgumentException("volume needs at least two sectors");
            var drive = drive();
            var range = drive.slice(start, count);
            var fs = format ? MemoryFileSystem.format(range, args.isDefined(2) ? args.checkString(2) : null,
                    args.isDefined(3) && args.checkBoolean(3)) : MemoryFileSystem.mount(range);
            var node = network.addNode(fs.volumeId(), NEIGHBORS);
            node.attach(new Component<>(VOLUME, fs), NEIGHBORS);
            drive.claim(range, fs::flush);
            mounts.put(start, new Mount(count, node, fs));
            fs.flush();
            computer.connect(node);
            return new Object[]{node.address().toString()};
        } catch (IOException | IllegalArgumentException invalid) {
            return new Object[]{null, invalid.getMessage()};
        }
    }

    private Object[] unmount(int start) {
        var mount = mounts.get(start);
        if (mount == null) return new Object[]{null, "not mounted"};
        if (mount.fs.busy()) return new Object[]{null, "files are open"};
        mount.fs.flush();
        drive().release(start);
        mounts.remove(start);
        mount.node.remove();
        return new Object[]{true};
    }
}
