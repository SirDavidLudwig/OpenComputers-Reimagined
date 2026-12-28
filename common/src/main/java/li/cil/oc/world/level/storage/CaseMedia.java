package li.cil.oc.world.level.storage;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.DiskStore;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.lua.OpenOS;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

public final class CaseMedia implements AutoCloseable {
    public final ByteBuffer bytes;
    private final DiskStore store;
    private final FileChannel lock;

    public static Component<MemoryFileSystem> installer() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        for (String path : List.of("bin/redstone.lua", "usr/man/redstone", "boot/96_redstone.lua")) {
            try (var in = CaseMedia.class.getResourceAsStream("/li/cil/oc/openos/" + path)) {
                if (in == null) throw new IOException("Missing OpenOS file " + path);
                files.put(path, in.readAllBytes());
            }
        }
        return OpenOS.installer(files);
    }

    public static Path folder(Level level) throws IOException {
        var folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Invalid computer folder");
        return folder;
    }

    public CaseMedia(Path root, UUID id, int capacity, boolean fresh) throws IOException {
        Files.createDirectories(root);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) throw new IOException("Invalid computer folder");
        var folder = root.resolve("disks");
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
            bytes = store.load(null);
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

    public void save() throws IOException {
        store.stage(bytes);
        store.commit();
    }

    @Override public void close() throws IOException {
        try (lock) { store.close(); }
    }
}
