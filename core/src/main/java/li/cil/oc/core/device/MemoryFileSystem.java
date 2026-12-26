package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Map.entry;

/** Guest filesystem callbacks for memory media and OCF1 volumes. Mounted files stay on the block device. */
public final class MemoryFileSystem implements Callback.DirectCost, Component.Detachable {
    private static final int ENTRY_COST = 512;
    private static final int MAX_PATH = 1024;
    private static final int MAX_HANDLES = 16;
    private static final int MAX_READ = 2048;
    private static final double READ_COST_PER_BYTE = 0.1 / 1024;
    private static final double WRITE_COST_PER_BYTE = 0.25 / 1024;
    public static final ComponentType<MemoryFileSystem> TYPE = new ComponentType<>("filesystem", Map.ofEntries(
            entry("getLabel", new Callback<>("Disk label", (d,c,a) -> result(d.label))),
            entry("setLabel", new Callback<>("Replace label", (d,c,a) -> {
                String label = a.isDefined(0) ? a.checkString(0) : null;
                if (label != null && label.length() > 32) throw new IllegalArgumentException("label too long");
                d.dirty = true;
                return result(d.label = label);
            })),
            entry("lastModified", direct("Timestamp unknown", (d,c,a) -> {
                path(a, 0);
                return result(0);
            })),
            entry("spaceTotal", direct("Capacity", (d,c,a) -> result(d.capacity))),
            entry("spaceUsed", direct("Allocated bytes", (d,c,a) -> result(d.used))),
            entry("isRemovable", direct("Removable media", (d,c,a) ->
                    result(d.drive != null && d.drive.performance() == DrivePerformance.FLOPPY))),
            entry("isReadOnly", direct("Write protection", (d,c,a) -> result(false))),
            entry("exists", direct("Test path", (d,c,a) -> result(d.files.containsKey(path(a, 0))))),
            entry("isDirectory", direct("Test directory", (d,c,a) -> result(d.directory(path(a, 0))))),
            entry("size", direct("File length", (d,c,a) -> {
                var file = d.files.get(path(a, 0));
                return result(file == null || file.directory() ? 0 : file.length());
            })),
            entry("list", direct("Directory entries", (d,c,a) -> d.list(path(a, 0)))),
            entry("makeDirectory", new Callback<>("Create directories", (d,c,a) -> result(d.mkdir(path(a, 0))))),
            entry("remove", new Callback<>("Remove tree", (d,c,a) -> result(d.remove(path(a, 0))))),
            entry("rename", new Callback<>("Move tree", (d,c,a) -> result(d.rename(path(a, 0), path(a, 1))))),
            entry("open", direct(4, "Open r, w or a", (d,c,a) -> d.open(c, path(a, 0),
                    a.isDefined(1) ? a.checkString(1) : "r"))),
            entry("close", direct("Release descriptor", (d,c,a) -> d.close(c, a.checkInteger(0)))),
            entry("read", direct(15, "Read bytes", (d,c,a) -> d.read(c, d.handle(c,a), a.checkInteger(1)))),
            entry("write", new Callback<MemoryFileSystem>("Write bytes", 0, Callback.Access.METHOD,
                    (d,c,a) -> d.write(c, d.handle(c,a), a.checkByteArray(1)),
                    d -> d.drive == null ? 0 : d.drive.performance().fileWrites())),
            entry("seek", direct("Seek set, cur or end", (d,c,a) ->
                    d.seek(c, d.handle(c,a), a.checkString(1), a.checkInteger(2))))
    ));

    private static Callback<MemoryFileSystem> direct(String doc, Callback.Handler<MemoryFileSystem> handler) {
        return direct(64, doc, handler);
    }

    private static Callback<MemoryFileSystem> direct(int limit, String doc, Callback.Handler<MemoryFileSystem> handler) {
        return new Callback<>(doc, limit, Callback.Access.METHOD, handler);
    }

    private static final class File {
        byte[] data;
        VolumeStorage.Contents blocks;
        int open;

        File(byte[] data) { this.data = data; }
        File(VolumeStorage volume, int offset, int length) { blocks = volume.new Contents(offset, length); }
        boolean directory() { return data == null && blocks == null; }
        int length() { return blocks == null ? data.length : blocks.length(); }
        int cost() { return ENTRY_COST + (directory() ? 0 : length()); }

        byte[] read(int offset, int count) {
            if (blocks == null) return Arrays.copyOfRange(data, offset, offset + count);
            var bytes = new byte[count];
            blocks.transfer(offset, bytes, false);
            return bytes;
        }
    }

    private static final class Handle {
        final File file;
        final char mode;
        int position;

        Handle(File file, char mode) {
            this.file = file;
            this.mode = mode;
            if (mode == 'a') position = file.length();
            file.open++;
        }
    }

    private final int capacity;
    private final TreeMap<String, File> files = new TreeMap<>();
    private final Map<CallContext, Map<Integer, Handle>> handles = new IdentityHashMap<>();
    @Override public void detach(CallContext caller) {
        release.accept(caller);
        caller.cancelShutdown(release);
    }

    private final Consumer<CallContext> release = caller -> {
        var owned = handles.remove(caller);
        if (owned != null) owned.values().forEach(h -> h.file.open--);
    };
    private String label;
    // As in OC, avoid reusing a stale descriptor when a disk is reinserted.
    private int nextId = java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
    private int used;
    private VolumeStorage volume;
    private Drive drive;
    private int firstSector;
    private UUID volumeId;
    private boolean dirty;

    private static int aligned(int size) { return (size + Drive.SECTOR - 1) & -Drive.SECTOR; }
    private int metadata(String path) { return volume == null ? ENTRY_COST : aligned(6 + path.getBytes(UTF_8).length); }
    private int allocated(int size) { return volume == null ? size : aligned(size); }

    public MemoryFileSystem(int capacity) {
        if (capacity < 0) throw new IllegalArgumentException("Negative disk capacity");
        this.capacity = capacity;
        files.put("", new File(null));
    }

    private static Object[] result(Object value) { return new Object[]{value}; }
    private static Object[] error(String reason) { return new Object[]{null, reason}; }

    private static String path(Arguments args, int index) {
        if (args.checkAny(index) instanceof byte[] bytes) {
            if (bytes.length > MAX_PATH * 3) throw new IllegalArgumentException("path too long");
            // Replacement characters would let malformed byte strings alias a different file.
            String path = args.checkString(index);
            if (!Arrays.equals(bytes, path.getBytes(UTF_8))) throw new IllegalArgumentException("invalid UTF-8 path");
            return normalize(path);
        }
        return normalize(args.checkString(index));
    }

    private static String normalize(String raw) {
        if (raw.length() > MAX_PATH || raw.indexOf(0) >= 0 || !UTF_8.newEncoder().canEncode(raw)) {
            throw new IllegalArgumentException("invalid path");
        }
        var parts = new ArrayDeque<String>();
        for (var part : raw.split("/")) {
            switch (part) {
                case "", "." -> {}
                case ".." -> {
                    if (parts.isEmpty()) throw new IllegalArgumentException("path escapes root");
                    parts.removeLast();
                }
                default -> parts.addLast(part);
            }
        }
        String path = parts.isEmpty() ? "" : "/" + String.join("/", parts);
        if (path.length() > MAX_PATH) throw new IllegalArgumentException("path too long");
        return path;
    }

    private static String parent(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    private boolean directory(String path) {
        var file = files.get(path);
        return file != null && file.directory();
    }

    private Object[] list(String path) {
        if (!directory(path)) return error("not a directory");
        return result(files.keySet().stream().filter(p -> !p.isEmpty() && parent(p).equals(path))
                .map(p -> p.substring(path.length() + 1) + (directory(p) ? "/" : "")).toList());
    }

    private boolean mkdir(String path) {
        var missing = new ArrayDeque<String>();
        while (!files.containsKey(path)) {
            missing.addFirst(path);
            path = parent(path);
        }
        int cost = missing.stream().mapToInt(this::metadata).sum();
        if (!directory(path) || missing.isEmpty() || cost > capacity - used) return false;
        missing.forEach(p -> files.put(p, new File(null)));
        used += cost;
        dirty = true;
        return true;
    }

    private Map<String, File> tree(String root) {
        var tree = new HashMap<String, File>();
        String prefix = root + "/";
        files.forEach((p, file) -> {
            if (p.equals(root) || p.startsWith(prefix)) tree.put(p, file);
        });
        return tree;
    }

    private boolean remove(String path) {
        if (path.isEmpty() || !files.containsKey(path)) return false;
        var tree = tree(path);
        if (tree.values().stream().anyMatch(file -> file.open > 0)) return false;
        for (String key : tree.keySet()) {
            var file = files.remove(key);
            used -= metadata(key) + (file.directory() ? 0 : allocated(file.length()));
            if (file.blocks != null) file.blocks.truncate();
        }
        dirty = true;
        return true;
    }

    private boolean rename(String from, String to) {
        if (from.isEmpty() || !files.containsKey(from) || files.containsKey(to)
                || !directory(parent(to)) || to.startsWith(from + "/")) return false;
        var tree = tree(from);
        if (tree.keySet().stream().anyMatch(p -> p.length() - from.length() + to.length() > MAX_PATH)) return false;
        long growth = 0;
        for (String p : tree.keySet()) growth += metadata(to + p.substring(from.length())) - metadata(p);
        if (growth > capacity - used) return false;
        used += (int) growth;
        dirty = true;
        tree.keySet().forEach(files::remove);
        tree.forEach((p, file) -> files.put(to + p.substring(from.length()), file));
        return true;
    }

    private Object[] open(CallContext caller, String path, String mode) {
        if (!mode.matches("[rwa]b?")) throw new IllegalArgumentException("unsupported mode");
        var file = files.get(path);
        if (directory(path)) return error("is a directory");
        if (file == null && (mode.startsWith("r") || !directory(parent(path)))) return error("no such file");
        if (file == null && capacity - used < metadata(path)) return error("not enough space");
        var owned = handles.get(caller);
        if (owned == null) {
            caller.onShutdown(release);
            owned = new HashMap<>();
            handles.put(caller, owned);
        }
        if (owned.size() >= MAX_HANDLES) return error("too many open files");
        if (file == null) {
            file = volume == null ? new File(new byte[0]) : new File(volume, 0, 0);
            files.put(path, file);
            used += metadata(path);
            dirty = true;
        } else if (mode.startsWith("w")) {
            used -= allocated(file.length());
            dirty = true;
            if (file.blocks != null) file.blocks.truncate();
            else file.data = new byte[0];
        }
        do { nextId = nextId == Integer.MAX_VALUE ? 1 : nextId + 1; } while (owned.containsKey(nextId));
        owned.put(nextId, new Handle(file, mode.charAt(0)));
        return result(nextId);
    }

    private Handle handle(CallContext caller, Arguments args) {
        return handles.getOrDefault(caller, Map.of()).get(args.checkInteger(0));
    }

    private Object[] close(CallContext caller, int id) {
        var owned = handles.get(caller);
        var handle = owned == null ? null : owned.remove(id);
        if (handle == null) return error("bad file descriptor");
        if (owned.isEmpty()) {
            handles.remove(caller);
            caller.cancelShutdown(release);
        }
        handle.file.open--;
        return result(true);
    }

    void attach(Drive drive, int first) {
        this.drive = drive;
        firstSector = first - 1;
    }

    @Override
    public double directCost(String method, Arguments args, double standard) {
        return directCost(null, method, args, standard);
    }

    @Override
    public double directCost(CallContext caller, String method, Arguments args, double standard) {
        if (drive == null) return standard;
        return switch (method) {
            case "read" -> standard + transferCost(Math.clamp(args.checkInteger(1), 0, MAX_READ), false);
            case "write" -> {
                var h = handle(caller, args);
                long size = args.checkByteArray(1).length;
                if (size > 0 && h != null && h.mode == 'w') size += Math.max(0, h.position - h.file.length());
                yield transferCost((int) Math.min(size, Integer.MAX_VALUE), true);
            }
            case "seek" -> 1.0 / drive.performance().fileReads();
            default -> standard;
        };
    }

    // A file call covers at most one 2 KiB chunk per charge, subject to the underlying sector rate.
    private double transferCost(int bytes, boolean writing) {
        var speed = drive.performance();
        int chunks = Math.max(1, Math.ceilDiv(bytes, MAX_READ));
        int sectors = Math.ceilDiv(bytes, Drive.SECTOR);
        return Math.max((double) chunks / (writing ? speed.fileWrites() : speed.fileReads()),
                (double) sectors / (writing ? speed.sectorWrites() : speed.sectorReads()));
    }

    private void transferred(CallContext caller, File file, int start, int bytes, boolean writing) {
        if (drive == null) return;
        // Deferred calls run outside the direct budget. Large writes still occupy the caller.
        int ticks = (int) Math.ceil(transferCost(bytes, writing) / caller.callBudget()) - 1;
        drive.complete(caller, firstSector + file.blocks.sector(start),
                firstSector + file.blocks.sector(start + bytes - 1), ticks);
    }

    private Object[] seek(CallContext caller, Handle h, String whence, int offset) {
        if (h == null) return error("bad file descriptor");
        long base = switch (whence) {
            case "set" -> 0;
            case "cur" -> h.position;
            case "end" -> h.file.length();
            default -> throw new IllegalArgumentException("invalid mode");
        };
        long next = base + offset;
        if (next < 0 || next > Integer.MAX_VALUE) return error("invalid offset");
        if (drive != null && next < h.file.length()) {
            int sector = firstSector + h.file.blocks.sector((int) next);
            drive.complete(caller, sector, sector, 0);
        }
        return result(h.position = (int) next);
    }

    private Object[] read(CallContext caller, Handle h, int count) {
        if (h == null || h.mode != 'r') return error("bad file descriptor");
        if (count < 0) throw new IllegalArgumentException("negative count");
        int n = Math.min(Math.min(MAX_READ, count), h.file.length() - h.position);
        if (n <= 0) return result(null);
        if (!caller.consumeEnergy(n * READ_COST_PER_BYTE)) return error("not enough energy");
        byte[] bytes = h.file.read(h.position, n);
        transferred(caller, h.file, h.position, n, false);
        h.position += n;
        return result(bytes);
    }

    private Object[] write(CallContext caller, Handle h, byte[] bytes) {
        if (h == null || h.mode == 'r') return error("bad file descriptor");
        if (bytes.length == 0) return result(true);
        var file = h.file;
        int start = h.mode == 'a' ? file.length() : h.position;
        long end = (long) start + bytes.length;
        if (end - allocated(file.length()) > capacity - used) return error("not enough space");
        // Filling a seek gap takes drive time, but only the guest's payload costs energy.
        if (!caller.consumeEnergy(bytes.length * WRITE_COST_PER_BYTE)) return error("not enough energy");
        int transferStart = Math.min(start, file.length());
        int transferredBytes = (int) end - transferStart;
        int previous = allocated(file.length());
        dirty = true;
        if (file.blocks != null) file.blocks.transfer(start, bytes, true);
        else {
            if (end > file.length()) file.data = Arrays.copyOf(file.data, (int) end);
            System.arraycopy(bytes, 0, file.data, start, bytes.length);
        }
        used += allocated(file.length()) - previous;
        transferred(caller, file, transferStart, transferredBytes, true);
        h.position = (int) end;
        return result(true);
    }

    private static final int OCF1 = 0x4f434631;

    UUID volumeId() { return volumeId; }
    void disconnect() {
        for (var caller : java.util.List.copyOf(handles.keySet())) detach(caller);
    }

    boolean busy() { return !handles.isEmpty(); }

    static MemoryFileSystem format(BlockDevice range, String label, boolean force) {
        if (label != null && (label.length() > 32 || !UTF_8.newEncoder().canEncode(label)))
            throw new IllegalArgumentException("invalid label");
        var fs = new MemoryFileSystem(range.capacity() - Drive.SECTOR);
        fs.volume = new VolumeStorage(range);
        if (!force) fs.volume.clearFrom(0, false);
        fs.volumeId = UUID.randomUUID();
        fs.label = label;
        fs.dirty = true;
        return fs;
    }

    void flush() {
        if (!dirty) return;
        // Relocate all payloads before writing metadata over old extents.
        int offset = Drive.SECTOR;
        for (var entry : files.tailMap("", false).entrySet()) {
            offset += metadata(entry.getKey());
            var file = entry.getValue();
            if (!file.directory()) {
                file.blocks.place(offset);
                offset += allocated(file.length());
            }
        }
        volume.clearFrom(offset, true);
        offset = Drive.SECTOR;
        for (var entry : files.tailMap("", false).entrySet()) {
            var file = entry.getValue();
            byte[] name = entry.getKey().getBytes(UTF_8);
            var record = ByteBuffer.allocate(aligned(6 + name.length));
            record.putShort((short) name.length).put(name).putInt(file.directory() ? -1 : file.length());
            volume.write(offset, record.clear());
            offset += record.capacity() + (file.directory() ? 0 : allocated(file.length()));
        }
        var header = ByteBuffer.allocate(Drive.SECTOR);
        header.putInt(OCF1).putInt(0).putInt(capacity).putInt(used);
        header.putLong(volumeId.getMostSignificantBits()).putLong(volumeId.getLeastSignificantBits());
        if (label == null) header.putShort((short) -1);
        else {
            byte[] name = label.getBytes(UTF_8);
            header.putShort((short) name.length).put(name);
        }
        volume.write(0, header.clear());
        volume.write(4, ByteBuffer.allocate(4).putInt(volume.checksum()).flip());
        dirty = false;
    }

    static MemoryFileSystem mount(BlockDevice range) throws IOException {
        var fs = new MemoryFileSystem(range.capacity() - Drive.SECTOR);
        var volume = fs.volume = new VolumeStorage(range);
        var in = volume.read(0, Drive.SECTOR);
        if (in.getInt() != OCF1) throw new IOException("not an OCF1 filesystem");
        if (in.getInt() != volume.checksum()) throw new IOException("damaged filesystem");
        int capacity = in.getInt();
        int used = in.getInt();
        if (capacity != fs.capacity || used < 0 || used > capacity || used % Drive.SECTOR != 0)
            throw new IOException("invalid volume size");
        fs.volumeId = new UUID(in.getLong(), in.getLong());
        int labelSize = in.getShort();
        if (labelSize != -1) fs.label = readName(in, labelSize, 32);
        int end = Drive.SECTOR + used;
        try {
            for (int offset = Drive.SECTOR; offset < end;) {
                int length = volume.read(offset, 2).getShort();
                if (length <= 0 || length > MAX_PATH * 3 || length + 6 > end - offset)
                    throw new IOException("invalid volume entry");
                var entry = volume.read(offset + 2, length + 4);
                String path = readName(entry, length, MAX_PATH);
                if (!path.equals(normalize(path)) || fs.files.containsKey(path) || !fs.directory(parent(path)))
                    throw new IOException("invalid volume path");
                int size = entry.getInt();
                offset += aligned(6 + length);
                if (size < -1 || size > end - offset) throw new IOException("invalid file size");
                fs.files.put(path, size == -1 ? new File(null) : new File(volume, offset, size));
                if (size >= 0) offset += aligned(size);
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("invalid volume entry", invalid);
        }
        fs.used = used;
        return fs;
    }

    private static String readName(ByteBuffer in, int length, int limit) throws IOException {
        if (length < 0 || length > limit * 3 || length > in.remaining()) throw new IOException("invalid name size");
        byte[] bytes = new byte[length];
        in.get(bytes);
        String name = new String(bytes, UTF_8);
        if (name.length() > limit || !Arrays.equals(bytes, name.getBytes(UTF_8))) throw new IOException("invalid name");
        return name;
    }

    private static final int FORMAT = 0x4f434401; // OCD v1

    private static final int LABELLED = 0x4f434402;

    public byte[] snapshot() throws IOException {
        return DeviceImage.encode(label == null ? FORMAT : LABELLED, out -> {
            if (label != null) out.writeUTF(label);
            for (var entry : files.entrySet()) {
                if (entry.getKey().isEmpty()) continue;
                out.writeUTF(entry.getKey());
                var file = entry.getValue();
                out.writeInt(file.directory() ? -1 : file.length());
                if (file.blocks != null) {
                    for (int i = 0; i < file.length(); i += MAX_READ)
                        out.write(file.read(i, Math.min(MAX_READ, file.length() - i)));
                } else if (!file.directory()) out.write(file.data);
            }
        });
    }

    public static MemoryFileSystem restore(int capacity, byte[] image) throws IOException {
        boolean labelled = image.length >= 4 && java.nio.ByteBuffer.wrap(image).getInt() == LABELLED;
        var in = DeviceImage.open(labelled ? LABELLED : FORMAT, image);
        var disk = new MemoryFileSystem(capacity);
        if (labelled) {
            disk.label = in.readUTF();
            if (disk.label.length() > 32) throw new IOException("Invalid disk label");
        }
        while (in.available() > 0) {
            String path = in.readUTF();
            try {
                if (!path.equals(normalize(path)) || disk.files.containsKey(path) || !disk.directory(parent(path))) {
                    throw new IOException("Invalid disk entry");
                }
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid disk path", e);
            }
            int remaining = capacity - disk.used - ENTRY_COST;
            if (remaining < 0) throw new IOException("Disk exceeds capacity");
            int size = in.readInt();
            var file = new File(size == -1 ? null : DeviceImage.read(in, size, remaining));
            disk.files.put(path, file);
            disk.used += file.cost();
        }
        return disk;
    }

    /** Companion data for a live CPU checkpoint. File contents stay in the disk image. */
    public void writeHandles(CallContext owner, java.io.DataOutputStream out) throws IOException {
        var owned = handles.getOrDefault(owner, Map.of());
        out.writeInt(nextId);
        out.writeInt(owned.size());
        for (var entry : owned.entrySet()) {
            var h = entry.getValue();
            out.writeInt(entry.getKey());
            out.writeUTF(files.entrySet().stream().filter(e -> e.getValue() == h.file).findFirst().orElseThrow().getKey());
            out.writeChar(h.mode);
            out.writeInt(h.position);
        }
    }

    public void readHandles(CallContext owner, java.io.DataInputStream in) throws IOException {
        nextId = in.readInt();
        int count = in.readInt();
        if (nextId < 0 || count < 0 || count > MAX_HANDLES || handles.containsKey(owner))
            throw new IOException("Invalid open file count");
        if (count == 0) return;
        var owned = new HashMap<Integer, Handle>();
        owner.onShutdown(release);
        handles.put(owner, owned);
        for (int i = 0; i < count; i++) {
            int id = in.readInt();
            var file = files.get(in.readUTF());
            char mode = in.readChar();
            int position = in.readInt();
            if (id <= 0 || owned.containsKey(id) || file == null || file.directory()
                    || "rwa".indexOf(mode) < 0 || position < 0) throw new IOException("Invalid saved file handle");
            var handle = new Handle(file, mode);
            handle.position = position;
            owned.put(id, handle);
        }
    }
}
