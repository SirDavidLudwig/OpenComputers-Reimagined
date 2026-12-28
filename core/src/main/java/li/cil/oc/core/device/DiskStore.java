package li.cil.oc.core.device;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.CRC32;

import static java.nio.channels.FileChannel.MapMode.READ_ONLY;
import static java.nio.channels.FileChannel.MapMode.READ_WRITE;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;
import static li.cil.oc.core.device.Drive.SECTOR;

/** The host must hold an exclusive lock throughout the entire load, stage, checkpoint and commit sequence. */
public final class DiskStore implements AutoCloseable {
    private static final int PACKED = 0x4f435301; // OCS v1
    private static final int SMART = 0x4f434801; // OCH v1 wraps a raw or sparse image.
    private static final int PREFIX = 5 * Integer.BYTES + 2 * Long.BYTES;
    private static final int HEADER = 3 * Integer.BYTES;
    private static final byte[] ZERO = new byte[SECTOR];
    private final DriveHealth health = new DriveHealth();
    public DriveHealth health() { return health; }

    private final Path disk;
    private final int capacity;
    private final Arena working = Arena.ofShared();
    private boolean loaded;
    private Integer current;
    private Integer staged;
    private boolean committing;
    private boolean compact;

    public DiskStore(Path folder, int capacity) {
        this(folder, capacity, "drive.ocdisk");
    }

    public DiskStore(Path folder, int capacity, String name) {
        if (capacity <= 0 || capacity % SECTOR != 0) throw new IllegalArgumentException("Invalid drive capacity");
        disk = folder.resolve(name);
        this.capacity = capacity;
    }

    public static int checksum(ByteBuffer image) {
        var crc = new CRC32();
        crc.update(image.duplicate().clear());
        return (int) crc.getValue();
    }

    // A read can change durability without changing any guest bytes.
    public int checkpointChecksum(ByteBuffer image) {
        return checkpointChecksum(checksum(image), health.state());
    }

    private static int checkpointChecksum(int data, DriveHealth.State state) {
        if (state == null) return data;
        var bytes = ByteBuffer.allocate(PREFIX - 8).putInt(data);
        putState(bytes, state);
        return checksum(bytes);
    }

    private static void putState(ByteBuffer buffer, DriveHealth.State state) {
        buffer.putInt(state.maximum()).putInt(state.remaining()).putLong(state.reads()).putLong(state.writes());
    }

    // A pending write is valid only for the disk it was prepared to replace.
    private Path pending() {
        return disk.resolveSibling(disk.getFileName() + ".pending-" + (current == null ? "new" : Integer.toHexString(current)));
    }

    public ByteBuffer load(Integer expectedCrc) throws IOException {
        if (loaded || !working.scope().isAlive()) throw new IllegalStateException("Drive already loaded or closed");
        loaded = true;
        // Only the working map lives through checkpoint replacement. Its file is never published.
        var temp = disk.resolveSibling("drive-" + UUID.randomUUID() + ".tmp");
        try (var channel = FileChannel.open(temp, CREATE_NEW, READ, WRITE, SPARSE, DELETE_ON_CLOSE)) {
            current = read(disk, null, null).crc();
            if (expectedCrc != null && !expectedCrc.equals(current)) {
                // The machine checkpoint may have been published just before an interruption.
                publish(expectedCrc);
            } else {
                // Only compact unchanged raw media after a checkpoint has claimed it.
                compact = expectedCrc != null && Files.size(disk) == capacity;
                discardPending();
            }
            var image = channel.map(READ_WRITE, 0, capacity, working).asByteBuffer();
            if (current != null) verifyCurrent(image, null);
            return image;
        } catch (IOException | RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        if (working.scope().isAlive()) working.close();
    }

    private void requireOpen() {
        if (!loaded || !working.scope().isAlive()) throw new IllegalStateException("Drive is not open");
    }

    public boolean needsCompaction() { return compact; }

    public void stage(ByteBuffer image) throws IOException {
        requireOpen();
        if (image.capacity() != capacity) throw new IOException("Invalid drive image length");
        image = image.duplicate().clear();
        if (committing) commit(); // Preserve the last published checkpoint before preparing another.
        boolean unchanged = verifyCurrent(null, image);
        if (staged != null) discardPending(); // The previous machine checkpoint failed to publish.
        if (unchanged && !compact) return;
        var used = occupied(image);
        var state = health.state();
        int prefix = state == null ? 0 : PREFIX;
        long size = HEADER + bitmapSize() + (long) used.cardinality() * SECTOR;
        // Reserve exactly capacity bytes for legacy raw files, regardless of their first bytes.
        if (size + prefix >= capacity) size = capacity;
        if (unchanged && size == capacity) {
            compact = false;
            return;
        }
        try (var file = FileChannel.open(pending(), CREATE_NEW, READ, WRITE); var arena = Arena.ofConfined()) {
            int data = checksum(image);
            staged = checkpointChecksum(data, state);
            var mapping = file.map(READ_WRITE, 0, prefix + size, arena);
            var out = mapping.asByteBuffer();
            if (state != null) {
                out.putInt(SMART).putInt(capacity).putInt(staged);
                putState(out, state);
                out = out.slice();
            }
            if (size == capacity) {
                out.put(image);
            } else {
                out.putInt(PACKED).putInt(capacity).putInt(data);
                out.put(used.toByteArray()).position(HEADER + bitmapSize());
                for (int i = used.nextSetBit(0); i >= 0; i = used.nextSetBit(i + 1)) {
                    out.put(out.position(), image, i * SECTOR, SECTOR);
                    out.position(out.position() + SECTOR);
                }
            }
            mapping.force();
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    public void commit() throws IOException {
        requireOpen();
        if (staged == null) return;
        committing = true;
        publish(staged);
        staged = null;
        committing = false;
    }

    private void publish(int expectedCrc) throws IOException {
        if (!Objects.equals(read(pending(), null, null).crc(), expectedCrc))
            throw new IOException("Missing or damaged drive image");
        verifyCurrent(null, null);
        Files.move(pending(), disk, ATOMIC_MOVE, REPLACE_EXISTING);
        current = expectedCrc;
        compact = false;
    }

    private boolean verifyCurrent(ByteBuffer destination, ByteBuffer comparison) throws IOException {
        var saved = read(disk, destination, comparison);
        if (!Objects.equals(current, saved.crc())) throw new IOException("Drive changed outside this session");
        if (destination != null) health.restore(saved.state());
        return saved.matches() && Objects.equals(saved.state(), health.state());
    }

    private void discardPending() throws IOException {
        if (regularFile(pending())) Files.delete(pending());
        staged = null;
    }

    private static boolean regularFile(Path path) throws IOException {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false;
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Expected a regular file: " + path);
        return true;
    }

    private int bitmapSize() { return (capacity / SECTOR + 7) / 8; }

    private BitSet occupied(ByteBuffer image) {
        var used = new BitSet(capacity / SECTOR);
        var sector = image.duplicate();
        var zero = ByteBuffer.wrap(ZERO);
        for (int i = 0; i < capacity; i += SECTOR) {
            if (!sector.limit(i + SECTOR).position(i).equals(zero)) used.set(i / SECTOR);
        }
        return used;
    }

    private record Saved(Integer crc, boolean matches, DriveHealth.State state) {}

    // Validate, optionally restoring a fresh sparse working map or comparing a proposed checkpoint.
    private Saved read(Path path, ByteBuffer destination, ByteBuffer comparison) throws IOException {
        if (!regularFile(path)) return new Saved(null, false, null);
        try (var file = FileChannel.open(path, READ, NOFOLLOW_LINKS); var arena = Arena.ofConfined()) {
            long size = file.size();
            if (size > (long)capacity + PREFIX || size < HEADER + bitmapSize()) throw new IOException("Invalid drive image size");
            var in = file.map(READ_ONLY, 0, size, arena).asByteBuffer();
            if (size != capacity && in.getInt(0) == SMART) {
                if (size < PREFIX + HEADER + bitmapSize() || in.getInt(4) != capacity)
                    throw new IOException("Invalid SMART header");
                int expected = in.getInt(8);
                in.position(12);
                var state = new DriveHealth.State(in.getInt(), in.getInt(), in.getLong(), in.getLong());
                if (state.maximum() <= 0 || state.remaining() < 0 || state.remaining() > state.maximum()
                        || state.reads() < 0 || state.writes() < 0) throw new IOException("Invalid SMART state");
                var data = readImage(in.slice(), destination, comparison);
                if (checkpointChecksum(data.crc(), state) != expected) throw new IOException("Damaged SMART image");
                return new Saved(expected, data.matches(), state);
            }
            return readImage(in, destination, comparison);
        }
    }

    private Saved readImage(ByteBuffer in, ByteBuffer destination, ByteBuffer comparison) throws IOException {
        if (in.remaining() > capacity) throw new IOException("Invalid drive image size");
        // Full-length images are raw, even when a guest writes our magic into sector one.
        if (in.remaining() == capacity) {
            if (destination != null) {
                var used = occupied(in);
                for (int i = used.nextSetBit(0); i >= 0; i = used.nextSetBit(i + 1)) {
                    destination.put(i * SECTOR, in, i * SECTOR, SECTOR);
                }
            }
            return new Saved(checksum(in), in.equals(comparison), null);
        }
        if (in.getInt() != PACKED || in.getInt() != capacity) throw new IOException("Invalid packed drive header");
        int expected = in.getInt();
        var used = BitSet.valueOf(in.slice(HEADER, bitmapSize()));
        in.position(HEADER + bitmapSize());
        if (used.length() > capacity / SECTOR || in.remaining() != used.cardinality() * SECTOR)
            throw new IOException("Invalid packed drive sectors");

        var crc = new CRC32();
        var zero = ByteBuffer.wrap(ZERO);
        boolean matches = comparison != null;
        var other = matches ? comparison.duplicate() : null;
        for (int offset = 0; offset < capacity; offset += SECTOR) {
            boolean present = used.get(offset / SECTOR);
            if (present) {
                in.limit(in.position() + SECTOR);
                if (destination != null) destination.put(offset, in, in.position(), SECTOR);
            }
            if (matches) matches = other.limit(offset + SECTOR).position(offset).equals(present ? in : zero);
            if (present) crc.update(in);
            else crc.update(ZERO);
        }
        if ((int) crc.getValue() != expected) throw new IOException("Damaged packed drive image");
        return new Saved(expected, matches, null);
    }
}
