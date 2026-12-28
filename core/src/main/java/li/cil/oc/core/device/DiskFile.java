package li.cil.oc.core.device;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

public final class DiskFile implements AutoCloseable {
    public final ByteBuffer bytes;
    public final UUID id;
    private final Path folder;
    private Path pending;
    private final DiskStore store;
    public DriveHealth health() { return store.health(); }
    public int checksum() { return store.checkpointChecksum(bytes); }
    private final FileChannel lock;

    public DiskFile(Path root, UUID id, int capacity, boolean fresh) throws IOException {
        Files.createDirectories(root);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) throw new IOException("Invalid computer folder");
        this.id = id;
        folder = root.resolve("disks");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Invalid disk folder");
        String name = id + ".ocdisk";
        store = new DiskStore(folder, capacity, name);
        lock = acquire(folder.resolve(id + ".lock"));
        try {
            var old = root.resolve(name);
            var disk = folder.resolve(name);
            if (!Files.notExists(old, NOFOLLOW_LINKS)) {
                if (fresh || !Files.isRegularFile(old, NOFOLLOW_LINKS) || !Files.notExists(disk, NOFOLLOW_LINKS))
                    throw new IOException("Conflicting or invalid legacy disk: " + id);
                var oldLock = root.resolve(id + ".lock");
                try (var held = acquire(oldLock)) {
                    Files.move(old, disk);
                }
                Files.deleteIfExists(oldLock);
            }
            if (fresh ? !Files.notExists(disk, NOFOLLOW_LINKS) : !Files.isRegularFile(disk, NOFOLLOW_LINKS))
                throw new IOException("Missing or invalid disk");
            var recovery = recovery();
            bytes = store.load(recovery);
            if (recovery != null) acknowledge();
            if (fresh) save();
        } catch (IOException | RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    // Commits replace the disk image, so the lock must live on a separate file.
    private static FileChannel acquire(Path path) throws IOException {
        var channel = FileChannel.open(path, CREATE, WRITE, NOFOLLOW_LINKS);
        try {
            if (channel.tryLock() == null) throw new IOException("Disk in use");
            return channel;
        } catch (OverlappingFileLockException busy) {
            channel.close();
            throw new IOException("Disk in use", busy);
        } catch (IOException | RuntimeException | Error failure) {
            channel.close();
            throw failure;
        }
    }

    // The journal contains only target checksums. Each disk can recover under its own
    // lock, even if it is next inserted in a different controller or a normal case.
    private static final int JOURNAL = 0x52434d01;

    private static Map<UUID,Integer> readJournal(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) > 256)
            throw new IOException("Invalid RAID commit record");
        var in = DeviceImage.open(JOURNAL, Files.readAllBytes(path));
        var entries = new LinkedHashMap<UUID,Integer>();
        while (in.available() > 0) {
            var id = new UUID(in.readLong(), in.readLong());
            if (entries.put(id, in.readInt()) != null) throw new IOException("Duplicate RAID disk");
        }
        return entries;
    }

    private static void publish(Path path, Map<UUID,Integer> entries) throws IOException {
        var image = DeviceImage.encode(JOURNAL, out -> {
            for (var entry : entries.entrySet()) {
                out.writeLong(entry.getKey().getMostSignificantBits());
                out.writeLong(entry.getKey().getLeastSignificantBits());
                out.writeInt(entry.getValue());
            }
        });
        var temp = Files.createTempFile(path.getParent(), "raid-", ".tmp");
        try {
            try (var channel = FileChannel.open(temp, WRITE)) {
                var data = ByteBuffer.wrap(image);
                while (data.hasRemaining()) channel.write(data);
                channel.force(true);
            }
            Files.move(temp, path, ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Integer recovery() throws IOException {
        synchronized (DiskFile.class) {
            try (var paths = Files.newDirectoryStream(folder, "*.raid-commit")) {
                for (var path : paths) {
                    if (!path.getFileName().toString().contains(id.toString())) continue;
                    Integer expected = readJournal(path).get(id);
                    if (expected != null) {
                        pending = path;
                        return expected;
                    }
                }
            }
        }
        return null;
    }

    private void acknowledge() throws IOException {
        synchronized (DiskFile.class) {
            var remaining = readJournal(pending);
            remaining.remove(id);
            if (remaining.isEmpty()) Files.delete(pending);
            else publish(pending, remaining);
            pending = null;
        }
    }

    static void prepare(List<DiskFile> files) throws IOException {
        if (files.isEmpty()) return;
        var folder = files.getFirst().folder;
        var group = new LinkedHashMap<UUID,Integer>();
        for (var file : files) {
            if (!folder.equals(file.folder) || group.containsKey(file.id)) throw new IOException("Invalid disk group");
            if (file.pending != null) file.commit();
            file.store.stage(file.bytes);
            group.put(file.id, file.checksum());
        }
        // Identify affected disks without decoding unrelated (possibly damaged) records.
        if (group.size() > RaidArray.BAYS) throw new IOException("Too many RAID members");
        String members = String.join("+", group.keySet().stream().map(UUID::toString).toList());
        var journal = folder.resolve(members + ".raid-commit");
        publish(journal, group);
        for (var file : files) file.pending = journal;
    }

    void commit() throws IOException {
        store.commit();
        if (pending != null) acknowledge();
    }

    public static void saveGroup(List<DiskFile> files) throws IOException {
        prepare(files);
        for (var file : files) file.commit();
    }

    public void save() throws IOException {
        if (pending != null) commit();
        store.stage(bytes);
        store.commit();
    }

    @Override public void close() throws IOException {
        try (lock) { store.close(); }
    }
}
