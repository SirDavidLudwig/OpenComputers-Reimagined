package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.Visibility;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;

/** Native filesystem service. The caller supplies the block range, including for a whole disk. */
public final class VolumeManager implements AutoCloseable {
    public static final ComponentType<VolumeManager> TYPE = new ComponentType<>("storage", Map.of(
            "getDrive", new Callback<>("Raw drive address", (m,c,a) -> new Object[]{m.address.toString()}),
            "volumes", new Callback<>("Mounted ranges", (m,c,a) -> new Object[]{m.mounts.entrySet().stream()
                    .map(e -> Map.of("start", e.getKey(), "count", e.getValue().count,
                            "address", e.getValue().node.address().toString())).toList()}),
            "format", new Callback<>("Format and mount start, count[, label, force]", (m,c,a) -> m.open(a, true)),
            "mount", new Callback<>("Mount a native filesystem at start, count", (m,c,a) -> m.open(a, false)),
            "unmount", new Callback<>("Release a mounted range by starting sector", (m,c,a) -> m.unmount(Drive.integer(a, 0)))
    ), 0);
    // The backing drive already consumes its hardware slot.
    private static final ComponentType<MemoryFileSystem> VOLUME;
    static {
        var methods = new java.util.HashMap<>(MemoryFileSystem.TYPE.methods());
        methods.replaceAll((name, method) -> new Callback<>(method.doc(), method.directLimit(), method.access(),
                (fs, caller, args) -> {
                    var drive = fs.backingDrive();
                    if (drive.failed() && !name.equals("close")) return new Object[]{null, "drive failed"};
                    boolean transfer = name.equals("read") || name.equals("write");
                    if (transfer) drive.beginFileTransfer();
                    try { return method.handler().call(fs, caller, args); }
                    finally { if (transfer) drive.endFileTransfer(); }
                }, method.deviceLimit()));
        VOLUME = new ComponentType<>("filesystem", methods, 0);
    }

    private record Mount(Drive drive, int count, ComponentNetwork.Node node, MemoryFileSystem fs) {}
    private final Map<Integer, Mount> mounts = new TreeMap<>();
    private final ComponentNetwork network;
    private final ComponentNetwork.Node computer;
    private final UUID address;
    private final Drive shared;
    private final Visibility visibility;

    public VolumeManager(ComponentNetwork network, ComponentNetwork.Node computer, UUID address) {
        this(network, computer, address, null);
    }

    VolumeManager(ComponentNetwork network, ComponentNetwork.Node computer, UUID address, Drive shared) {
        this.shared = shared;
        this.visibility = shared == null ? NEIGHBORS : Visibility.NETWORK;
        this.network = network;
        this.computer = computer;
        this.address = address;
    }

    private Drive drive() {
        if (shared != null) return shared;
        if (computer.device(address) instanceof Drive drive) return drive;
        throw new IllegalArgumentException("no such drive");
    }

    private Object[] open(Arguments args, boolean format) {
        synchronized (shared == null ? this : shared.mutex()) {
            if (drive().failed()) return new Object[]{null, "drive failed"};
            return openRange(args, format);
        }
    }

    private Object[] openRange(Arguments args, boolean format) {
        int start = Drive.integer(args, 0);
        int count = Drive.integer(args, 1);
        try {
            if (count < 2) throw new IllegalArgumentException("volume needs at least two sectors");
            var drive = drive();
            var range = drive.slice(start, count);
            var fs = format ? MemoryFileSystem.format(range, args.isDefined(2) ? args.checkString(2) : null,
                    args.isDefined(3) && args.checkBoolean(3)) : MemoryFileSystem.mount(range);
            fs.flush();
            fs.attach(drive, start);
            var node = network.addNode(fs.volumeId(), visibility);
            node.attach(new Component<>(VOLUME, fs), visibility);
            drive.claim(start, count, fs::flush);
            mounts.put(start, new Mount(drive, count, node, fs));
            computer.connect(node);
            return new Object[]{node.address().toString()};
        } catch (IOException | IllegalArgumentException invalid) {
            return new Object[]{null, invalid.getMessage()};
        }
    }

    private Object[] unmount(int start) {
        synchronized (shared == null ? this : shared.mutex()) {
            return unmountRange(start);
        }
    }

    private Object[] unmountRange(int start) {
        var mount = mounts.get(start);
        if (mount == null) return new Object[]{null, "not mounted"};
        if (mount.fs.busy()) return new Object[]{null, "files are open"};
        release(start, mount);
        return new Object[]{true};
    }

    private void release(int start, Mount mount) {
        mount.fs.disconnect();
        mount.fs.flush();
        mounts.remove(start);
        mount.drive.release(start);
        mount.node.remove();
    }

    @Override public void close() {
        for (int start : java.util.List.copyOf(mounts.keySet())) release(start, mounts.get(start));
    }

    // Restore devices before resuming Lua, then bind descriptors to the running machine.
    public void writeMounts(DataOutputStream out) throws IOException {
        out.writeInt(mounts.size());
        for (var entry : mounts.entrySet()) {
            out.writeInt(entry.getKey());
            out.writeInt(entry.getValue().count);
            out.writeUTF(entry.getValue().node.address().toString());
        }
    }

    public void readMounts(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (!mounts.isEmpty() || count < 0 || count > drive().sectors() / 2) throw new IOException("Invalid mount count");
        try {
            for (int i = 0; i < count; i++) {
                var range = new Arguments(in.readInt(), in.readInt());
                if (!in.readUTF().equals(openRange(range, false)[0])) throw new IOException("Cannot restore volume");
            }
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    public void writeHandles(CallContext owner, DataOutputStream out) throws IOException {
        for (var mount : mounts.values()) mount.fs.writeHandles(owner, out);
    }

    public void readHandles(CallContext owner, DataInputStream in) throws IOException {
        for (var mount : mounts.values()) mount.fs.readHandles(owner, in);
    }
}
