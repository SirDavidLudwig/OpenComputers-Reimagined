package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork.Node;

import java.util.Map;
import java.util.UUID;
import java.util.function.DoublePredicate;

import static li.cil.oc.core.network.Visibility.NETWORK;

/** A permanent drive port and a separately addressed, hot-swappable filesystem. */
public final class DiskDrive implements Component.DeviceInfo {
    public static final ComponentType<DiskDrive> TYPE = new ComponentType<>("disk_drive", Map.of(
            "isEmpty", new Callback<>("Check for a disk", (d,c,a) -> new Object[]{d.medium == null}),
            "media", new Callback<>("Inserted filesystem address", (d,c,a) -> d.medium == null
                    ? new Object[]{null, "drive is empty"} : new Object[]{d.medium.address().toString()}),
            "eject", new Callback<>("Eject disk with optional velocity", (d,c,a) -> {
                double velocity = a.isDefined(0) ? a.checkDouble(0) : 0;
                if (!Double.isFinite(velocity)) throw new IllegalArgumentException("invalid velocity");
                var previous = d.medium;
                if (previous == null || !d.ejector.test(Math.clamp(velocity, 0, 1))) return new Object[]{false};
                if (previous == d.medium) d.remove();
                return new Object[]{true};
            })
    ));

    private final Node port;
    private final DoublePredicate ejector;
    private Node medium;
    private MemoryFileSystem files;
    private volatile long accesses;

    public DiskDrive(Node port, DoublePredicate ejector) {
        this.port = port;
        this.ejector = ejector;
        port.attach(new Component<>(TYPE, this), NETWORK);
    }

    @Override public Map<String, String> deviceInfo() {
        return Map.of("class", "disk", "description", "Floppy disk drive",
                "vendor", "MightyPirates GmbH & Co. KG", "product", "Spinner 520p1");
    }

    public UUID mediaAddress() { return medium == null ? null : medium.address(); }

    public long accesses() { return accesses; }

    /** Takes ownership of a fresh node. Hosts retain responsibility for saving the medium. */
    public void insert(Node node, Component<MemoryFileSystem> filesystem) {
        if (medium != null) throw new IllegalStateException("Drive occupied");
        node.attach(filesystem, NETWORK);
        files = filesystem.device();
        files.activity = () -> accesses++;
        medium = node;
        port.connect(node);
    }

    public void remove() {
        if (medium == null) return;
        var old = medium;
        var previous = files;
        medium = null;
        files = null;
        try {
            old.remove();
        } finally {
            // A removal listener may already have mounted another disk.
            if (files != previous) previous.activity = null;
        }
    }
}
