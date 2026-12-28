package li.cil.oc.core.device;

import li.cil.oc.core.component.*;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.EnergyBuffer;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.core.network.Visibility.NETWORK;

/** Host-owned bays. Guests see one controller and, while recoverable, one ordinary drive. */
public final class RaidController implements BlockDevice, Component.Shared, AutoCloseable {
    public static final ComponentType<RaidController> TYPE = new ComponentType<>("raid", Map.ofEntries(
            Map.entry("getDisks", new Callback<>("List occupied bays", (r,c,a) -> new Object[]{r.disks()})),
            Map.entry("getSmart", new Callback<>("Physical disk health by bay", (r,c,a) ->
                    new Object[]{disk(r.files.get(Drive.integer(a,0))).health().smart()})),
            Map.entry("getStatus", new Callback<>("Array health", (r,c,a) -> new Object[]{r.status()})),
            Map.entry("getLevel", new Callback<>("RAID level", (r,c,a) -> new Object[]{r.level()})),
            Map.entry("getCapacity", new Callback<>("Usable bytes", (r,c,a) -> new Object[]{r.capacity()})),
            Map.entry("getDrive", new Callback<>("Logical drive address", (r,c,a) -> new Object[]{r.address()})),
            Map.entry("create", new Callback<>("Create on blank disks: level[, bays]", (r,c,a) -> {
                String level = a.checkAny(0) instanceof Number ? Integer.toString(Drive.integer(a,0)) : a.checkString(0);
                var bays = new ArrayList<Integer>();
                if (a.isDefined(1)) {
                    var table = a.checkTable(1);
                    var ordered = new TreeMap<Integer,Integer>();
                    for (var e : table.entrySet()) {
                        var pair = new Arguments(e.getKey(), e.getValue());
                        int key = Drive.integer(pair,0);
                        if (key < 1 || key > table.size()) throw new IllegalArgumentException("expected a list of bays");
                        ordered.put(key, Drive.integer(pair,1));
                    }
                    bays.addAll(ordered.values());
                } else bays.addAll(r.files.keySet());
                r.create(level, bays);
                return new Object[]{r.address()};
            })),
            Map.entry("rebuild", new Callback<>("Rebuild bay[, missing member]", (r,c,a) -> {
                r.rebuild(Drive.integer(a,0), a.isDefined(1) ? Drive.integer(a,1) : 0);
                return new Object[]{true};
            })),
            Map.entry("scrub", new Callback<>("Check parity or mirrors", (r,c,a) -> {
                r.scrub();
                return new Object[]{true};
            })),
            Map.entry("getRebuildProgress", new Callback<>("Fraction of work completed", (r,c,a) -> new Object[]{r.progress()})),
            Map.entry("getErrors", new Callback<>("Mismatching stripes", (r,c,a) -> new Object[]{r.errors()}))
    ));

    private final ComponentNetwork graph;
    private final Node port;
    private final TreeMap<Integer,DiskFile> files = new TreeMap<>();
    private final EnergyBuffer power;
    private RaidArray array;
    private Node raw, storage;
    private Drive drive;
    private VolumeManager volumes;
    private long priorAccesses;
    private boolean pending;

    public RaidController(ComponentNetwork graph, UUID id) {
        this.graph = graph;
        port = graph.addNode(id, NETWORK);
        power = port.addBuffer();
        port.attach(new Component<>(TYPE, this), NETWORK);
    }

    @Override public void detach(CallContext caller) {}

    public synchronized void writeHandles(CallContext owner, DataOutputStream out) throws IOException {
        if (volumes != null) volumes.writeHandles(owner, out);
    }

    public synchronized void readHandles(CallContext owner, DataInputStream in) throws IOException {
        if (volumes != null) volumes.readHandles(owner, in);
    }

    public Node port() { return port; }
    public EnergyBuffer power() { return power; }
    public String status() { return array == null ? "unconfigured" : array.status(); }
    public String level() { return array == null ? "" : array.level(); }
    public String address() { return raw == null ? null : raw.address().toString(); }
    public int errors() { return array == null ? 0 : array.errors(); }
    public double progress() { return array == null || array.target() == -1 ? 0 : (double) array.cursor() / array.rows(); }
    public synchronized long accesses() { return priorAccesses + (array == null ? 0 : array.accesses()); }

    public synchronized List<Map<String,Object>> disks() {
        var result = new ArrayList<Map<String,Object>>();
        files.forEach((slot,file) -> {
            int index = array == null ? -1 : array.index(file.id);
            String state = file.health().failed() ? "failed" : index < 0 ? "unused" : !array.present(index) ? "stale" :
                    index == array.target() ? "rebuilding" : "online";
            result.add(Map.of("slot",slot, "id",file.id.toString(), "member",index+1,
                    "capacity",file.bytes.capacity(), "status",state, "health",file.health().percent()));
        });
        return result;
    }

    private static RaidArray.Disk disk(DiskFile file) {
        if (file == null) throw new IllegalArgumentException("empty bay");
        return new RaidArray.Disk(file.id, file.bytes, file.health());
    }

    /** Ownership transfers only on success. */
    public synchronized void insert(int slot, DiskFile file) throws IOException {
        if (slot < 1 || slot > RaidArray.BAYS || files.containsKey(slot)) throw new IllegalArgumentException("invalid bay");
        if (files.values().stream().anyMatch(d -> d.id.equals(file.id))) throw new IllegalArgumentException("duplicate disk");
        save();
        var set = new ArrayList<>(files.values());
        set.add(file);
        var next = RaidArray.assemble(set.stream().map(RaidController::disk).toList(), array);
        if (array != null && array.online() && next != null && !next.online())
            throw new IllegalArgumentException("conflicting disk generation");
        checkAddresses(next);
        files.put(slot, file);
        attach(next);
    }

    public synchronized void eject(int slot) throws IOException {
        var file = files.get(slot);
        if (file == null) return;
        save();
        var next = RaidArray.assemble(files.values().stream().filter(d -> d != file).map(RaidController::disk).toList(), array);
        files.remove(slot);
        attach(next);
        file.close();
    }

    public synchronized void create(String level, List<Integer> bays) throws IOException {
        if (array != null) throw new IllegalArgumentException("array already configured");
        var members = bays.stream().map(slot -> disk(files.get(slot))).toList();
        var created = RaidArray.create(level.toLowerCase(Locale.ROOT), members);
        pending = true;
        attach(created);
        save();
    }

    private RaidArray configured() {
        if (array == null) throw new IllegalArgumentException("no array");
        return array;
    }

    public synchronized void rebuild(int slot, int member) throws IOException {
        var current = configured();
        var replacement = disk(files.get(slot));
        int index = member - 1;
        if (member == 0) {
            index = current.index(replacement.id());
            if (index < 0) {
                index = 0;
                while (index < current.width() && current.present(index)) index++;
            }
        }
        current.rebuild(replacement,index);
        save();
    }

    public synchronized void scrub() throws IOException {
        configured().scrub();
        save();
    }

    private static UUID storageId(RaidArray array) {
        return UUID.nameUUIDFromBytes((array.id() + "/storage").getBytes(UTF_8));
    }

    private void checkAddresses(RaidArray next) {
        if (next == null || !next.online() || (raw != null && next.id().equals(raw.address()))) return;
        if (graph.contains(next.id()) || graph.contains(storageId(next)))
            throw new IllegalArgumentException("array already connected");
    }

    private void attach(RaidArray next) {
        priorAccesses = accesses();
        if (drive != null && (next == null || !next.online() || !raw.address().equals(next.id())
                || array.generation() != next.generation())) disconnect();
        array = next;
        if (drive != null || next == null || !next.online()) return;
        drive = new Drive(this, speed());
        raw = graph.addNode(next.id(),NETWORK);
        raw.attach(new Component<>(Drive.TYPE,drive), NETWORK);
        volumes = new VolumeManager(graph,port,next.id(),drive);
        storage = graph.addNode(storageId(next),NETWORK);
        storage.attach(new Component<>(VolumeManager.TYPE,volumes), NETWORK);
        graph.batch(() -> {
            port.connect(raw);
            port.connect(storage);
        });
    }

    private void disconnect() {
        if (volumes == null) return;
        volumes.close();
        storage.remove();
        raw.remove();
        volumes = null;
        drive = null;
        raw = storage = null;
    }

    private DrivePerformance speed() {
        // A mirror can come online before all disks are inserted. Keep the same head geometry.
        int size = array.smallestMemberBytes();
        var base = size >= 4194304 ? DrivePerformance.HDD_THREE :
                size >= 2097152 ? DrivePerformance.HDD_TWO : DrivePerformance.HDD_ONE;
        int lanes = array.columns();
        int penalty = switch (array.level()) {case "5" -> 2; case "6" -> 3; default -> 1;};
        return new DrivePerformance(base.sectorReads()*lanes, base.sectorWrites()*lanes/penalty,
                base.byteReads(), base.byteWrites()/penalty, base.fileReads()*lanes,
                Math.max(1,base.fileWrites()*lanes/penalty), base.platters()*lanes, 0, base.seekTicks());
    }

    synchronized int cost(boolean write) {
        // The worker prices a direct callback before the network rechecks its target.
        if (array == null) return 1;
        if (!write) return array.status().equals("degraded") || array.target() >= 0 ? array.columns() : 1;
        return switch (array.level()) {
            case "1", "5", "6" -> array.width();
            case "10" -> 2;
            default -> 1;
        };
    }

    /** Background maintenance is budgeted separately from guest I/O. */
    public void tick() { tick(power); }

    public synchronized void tick(EnergyBuffer power) {
        // Direct calls can run on workers. Only the host thread may edit the graph.
        if (drive != null && !array.online()) disconnect();
        if (drive == null || array.target() == -1) return;
        int budget = Math.max(1, drive.performance().sectorWrites() / array.columns());
        for (int i = 0; i < budget && array.target() != -1; i++) {
            if (array.status().equals("degraded")) return;
            if (!power.consume(0.05 * array.width() + (array.target() >= 0 ? 0.125 : 0))) return;
            array.beginAccess();
            try { array.step(1); }
            finally { array.endAccess(drive); }
            if (!array.online()) {
                disconnect();
                break;
            }
        }
    }

    @Override public int capacity() { return array == null ? 0 : array.capacity(); }
    RaidArray volume() { return configured(); }

    @Override public synchronized void read(int offset, ByteBuffer target) {
        configured().beginAccess();
        try { array.read(offset,target); }
        finally { array.endAccess(drive); }
    }

    @Override public synchronized void write(int offset, ByteBuffer source) {
        configured().beginAccess();
        try { array.write(offset,source); }
        finally { array.endAccess(drive); }
    }

    public synchronized void save() throws IOException {
        if (array == null) return;
        if (drive != null && !array.online()) disconnect();
        if (drive != null) drive.flush();
        if (!pending && !array.dirty() && !array.healthChanged()) return;
        pending = true;
        array.checkpoint();
        DiskFile.saveGroup(files.values().stream().filter(f -> {
            int i = array.index(f.id);
            // A spare may have taken the failed disk's member index before this checkpoint.
            return f.health().failed() || (i >= 0 && array.present(i));
        }).toList());
        array.saved();
        pending = false;
    }

    public synchronized byte[] snapshot() throws IOException {
        save();
        return DeviceImage.encode(0x52414901, out -> {
            power.write(out);
            out.writeUTF(array == null ? "" : array.id().toString());
            out.writeLong(array == null ? 0 : array.generation());
            out.writeBoolean(drive != null);
            if (drive != null) {
                out.writeUTF(address());
                out.writeInt(drive.headPosition());
                volumes.writeMounts(out);
            }
        });
    }

    public synchronized void restore(byte[] image) throws IOException {
        var in = DeviceImage.open(0x52414901,image);
        var saved = EnergyBuffer.read(in);
        power.configure(saved.capacity(),saved.stored(),saved.unlimited());
        String expected = in.readUTF();
        long generation = in.readLong();
        if (array != null && expected.equals(array.id().toString()) && generation > array.generation())
            attach(array.offline(generation));
        if (!in.readBoolean() || drive == null || !in.readUTF().equals(address())) return;
        drive.restoreHeadPosition(in.readInt());
        volumes.readMounts(in);
    }

    @Override public synchronized void close() throws IOException {
        try {
            save();
        } finally {
            disconnect();
            port.remove();
            array = null;
            for (var file : files.values()) file.close();
            files.clear();
        }
    }
}
