package li.cil.oc.core.device;

import java.nio.ByteBuffer;
import java.util.*;

import static li.cil.oc.core.device.Drive.SECTOR;

/** Sector-striped storage. Sector zero on each member is reserved for array metadata. */
public final class RaidArray implements BlockDevice {
    private static final int MAGIC = 0x4f435241; // OCRA
    public static final int BAYS = 6;
    public record Disk(UUID id, ByteBuffer data, DriveHealth health) {
        public Disk(UUID id, ByteBuffer data) { this(id, data, new DriveHealth()); }

        public Disk {
            Objects.requireNonNull(id);
            Objects.requireNonNull(health);
            data = data.duplicate().clear();
            require(!data.isReadOnly() && data.capacity() >= 2 * SECTOR && data.capacity() % SECTOR == 0,
                    "invalid disk capacity");
        }

        int rows() { return data.capacity() / SECTOR - 1; }

        private void requireBlank() {
            health.requireAvailable();
            for (int offset = 0; offset < data.capacity(); offset += 8)
                require(data.getLong(offset) == 0, "disk is not blank");
        }
    }

    private record Member(UUID id, int rows) {}
    private record Header(UUID array, String level, List<Member> members, long generation, UUID revision,
                          int target, int cursor, int errors) {}

    private final UUID id;
    private final String level;
    private final ArrayList<Member> members;
    private final Disk[] media;
    private final int count, rows, capacity, columns;
    private long generation;
    private int target, cursor, errors;
    private boolean dirty;
    private long accesses;
    private final byte[][] stripe;
    private final byte[] p = new byte[SECTOR], q = new byte[SECTOR];

    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalArgumentException(error);
    }

    private RaidArray(Header h) {
        id = h.array;
        level = h.level;
        members = new ArrayList<>(h.members);
        count = members.size();
        require(count >= 2 && count <= BAYS && members.stream().map(Member::id).distinct().count() == count,
                "expected 2 to 6 distinct disks");
        columns = switch (level) {
            case "jbod", "1" -> 1;
            case "0" -> count;
            case "5", "6" -> {
                int parity = level.equals("5") ? 1 : 2;
                require(count >= 2 + parity, "too few disks for parity");
                yield count - parity;
            }
            case "10" -> {
                require(count >= 4 && count % 2 == 0, "RAID 10 requires 4 or 6 disks");
                yield count / 2;
            }
            default -> throw new IllegalArgumentException("unknown RAID level");
        };
        int min = members.stream().mapToInt(Member::rows).min().orElseThrow();
        long length = level.equals("jbod") ? members.stream().mapToLong(Member::rows).sum() : min;
        require(min > 0 && length * columns * SECTOR <= Integer.MAX_VALUE, "invalid array size");
        rows = (int) length;
        capacity = rows * columns * SECTOR;
        generation = h.generation;
        target = h.target; // -1 idle, -2 scrubbing, otherwise the rebuilding member.
        cursor = h.cursor;
        errors = h.errors;
        require(generation >= 0 && target >= -2 && target < count && cursor >= 0 && cursor < rows && errors >= 0
                && (target == -1 || redundant()), "invalid array state");
        media = new Disk[count];
        stripe = new byte[count][SECTOR];
    }

    public static RaidArray create(String level, List<Disk> disks) {
        var members = disks.stream().map(d -> new Member(d.id, d.rows())).toList();
        var array = new RaidArray(new Header(UUID.randomUUID(), level, members, 0, UUID.randomUUID(), -1, 0, 0));
        disks.forEach(Disk::requireBlank);
        disks.toArray(array.media);
        array.dirty = true;
        array.checkpoint();
        return array;
    }

    private static int crc(ByteBuffer sector) {
        var crc = new java.util.zip.CRC32();
        crc.update(sector.slice(0, SECTOR - 4));
        return (int) crc.getValue();
    }

    private static UUID uuid(ByteBuffer b) { return new UUID(b.getLong(), b.getLong()); }
    private static void uuid(ByteBuffer b, UUID value) {
        b.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static Header header(Disk disk) {
        var b = disk.data.slice(0, SECTOR);
        if (b.getInt() != MAGIC) return null;
        require(b.getInt() == 1 && crc(b) == b.getInt(SECTOR - 4) && uuid(b).equals(disk.id),
                "invalid RAID member header");
        var array = uuid(b);
        int number = b.getInt();
        String level = number == -1 ? "jbod" : Integer.toString(number);
        int count = b.getInt();
        require(count >= 2 && count <= BAYS, "invalid member count");
        var members = new ArrayList<Member>();
        for (int i = 0; i < count; i++) members.add(new Member(uuid(b), b.getInt()));
        return new Header(array, level, members, b.getLong(), uuid(b), b.getInt(), b.getInt(), b.getInt());
    }

    /** Only the newest coherent generation is authoritative. A stale member must be rebuilt. */
    public static RaidArray assemble(List<Disk> disks) {
        return assemble(disks, null);
    }

    static RaidArray assemble(List<Disk> disks, RaidArray previous) {
        Header newest = null;
        var headers = new HashMap<UUID, Header>();
        for (var disk : disks) {
            var h = header(disk);
            if (h == null) continue;
            require(headers.put(disk.id, h) == null, "duplicate disk");
            require(newest == null || newest.array.equals(h.array), "mixed arrays");
            if (newest == null || h.generation > newest.generation) newest = h;
        }
        if (newest == null) return null;
        // Removing the last up-to-date member must not promote an old mirror.
        if (previous != null && previous.id.equals(newest.array) && previous.generation > newest.generation)
            return previous.offline(previous.generation);
        var array = new RaidArray(newest);
        for (var disk : disks) {
            var h = headers.get(disk.id);
            if (h == null || h.generation < newest.generation) continue;
            require(newest.equals(h), "conflicting array generations");
            int index = array.index(disk.id);
            require(index >= 0 && disk.rows() >= array.members.get(index).rows, "incorrect member size or id");
            if (!disk.health.failed()) array.media[index] = disk;
        }
        return array;
    }

    /** Seal the same generation on every participating disk before a grouped save. */
    public void checkpoint() {
        if (!dirty) return;
        var revision = UUID.randomUUID();
        generation = Math.incrementExact(generation);
        for (var disk : media) {
            if (disk == null) continue;
            var b = ByteBuffer.allocate(SECTOR);
            b.putInt(MAGIC).putInt(1);
            uuid(b, disk.id);
            uuid(b, id);
            b.putInt(level.equals("jbod") ? -1 : Integer.parseInt(level)).putInt(count);
            for (var member : members) {
                uuid(b, member.id);
                b.putInt(member.rows);
            }
            b.putLong(generation);
            uuid(b, revision);
            b.putInt(target).putInt(cursor).putInt(errors);
            b.putInt(SECTOR - 4, crc(b));
            disk.data.put(0, b, 0, SECTOR);
        }
        dirty = false;
    }

    RaidArray offline(long minimumGeneration) {
        return new RaidArray(new Header(id, level, members, minimumGeneration, null, -1, 0, 0));
    }

    int smallestMemberBytes() {
        return (members.stream().mapToInt(Member::rows).min().orElseThrow() + 1) * SECTOR;
    }

    long generation() { return generation; }
    public UUID id() { return id; }
    public String level() { return level; }
    public int cursor() { return cursor; }
    public int rows() { return rows; }
    public int errors() { return errors; }
    public long accesses() { return accesses; }
    public int width() { return count; }
    public int columns() { return columns; }
    public int target() { return target; }
    public boolean dirty() { return dirty; }
    @Override public int capacity() { return capacity; }

    public int index(UUID disk) {
        for (int i = 0; i < count; i++) if (members.get(i).id.equals(disk)) return i;
        return -1;
    }

    private boolean redundant() { return !level.equals("0") && !level.equals("jbod"); }
    private boolean good(int i) { return media[i] != null && i != target; }
    public boolean present(int i) { return media[i] != null; }

    public boolean online() {
        int available = 0;
        for (int i = 0; i < count; i++) {
            if (good(i)) available++;
            else if (level.equals("10") && !good(i ^ 1)) return false;
        }
        return available >= (level.equals("jbod") ? count : columns);
    }

    private boolean complete() {
        for (int i = 0; i < count; i++) if (!good(i)) return false;
        return true;
    }

    public String status() {
        if (!online()) return "offline";
        if (target >= 0 && present(target)) return "rebuilding";
        if (!complete()) return "degraded";
        if (target == -2) return "scrubbing";
        return errors > 0 ? "inconsistent" : "online";
    }

    public void rebuild(Disk replacement, int index) {
        replacement.health.requireAvailable();
        require(redundant() && online(), "array cannot reconstruct data");
        require(target < 0 || !present(target), "already rebuilding");
        require(index >= 0 && index < count && media[index] == null, "expected a missing member");
        require(replacement.rows() >= rows, "replacement too small");
        require(index(replacement.id) < 0 || index(replacement.id) == index, "wrong replacement position");
        var old = header(replacement);
        if (old == null) replacement.requireBlank();
        else require(old.array.equals(id) && old.generation < generation && index(replacement.id) == index,
                "not a stale member of this array");
        members.set(index, new Member(replacement.id, rows));
        media[index] = replacement;
        target = index;
        cursor = errors = 0;
        dirty = true;
    }

    public void scrub() {
        require(redundant() && complete() && target == -1, "scrub requires a healthy redundant array");
        target = -2;
        cursor = errors = 0;
        dirty = true;
    }

    /** Copy or verify at most this many rows. A rebuilding member is never a read source. */
    public void step(int limit) {
        if (!online() || target == -1 || (target == -2 ? !complete() : !present(target))) return;
        while (limit-- > 0 && cursor < rows) {
            dirty = true;
            if (target == -2) {
                if (!consistent(cursor)) errors++;
            } else if (level.equals("1") || level.equals("10")) {
                int source = mirror(target);
                load(source, cursor);
                store(target, cursor, stripe[source]);
            } else {
                recover(cursor);
                parity(cursor);
                store(target, cursor, target == pIndex(cursor) ? p : target == qIndex(cursor) ? q : stripe[target]);
            }
            cursor++;
        }
        if (cursor == rows) {
            cursor = 0;
            target = -1;
        }
    }

    private boolean consistent(int row) {
        for (int i = 0; i < count; i++) load(i, row);
        if (level.equals("1") || level.equals("10")) {
            for (int i = 1; i < count; i++)
                if (!Arrays.equals(stripe[i], stripe[level.equals("1") ? 0 : i & ~1])) return false;
            return true;
        }
        parity(row);
        return Arrays.equals(p, stripe[pIndex(row)]) && (qIndex(row) < 0 || Arrays.equals(q, stripe[qIndex(row)]));
    }

    // Finish the whole user request (or maintenance row) before retiring any member.
    private boolean tracking, memberFailed, healthChanged;
    void beginAccess() { tracking = true; }
    boolean healthChanged() { return healthChanged; }
    void saved() { healthChanged = false; }

    private void track(int disk, boolean write) {
        accesses++;
        if (!tracking) return;
        var health = media[disk].health;
        if (!health.enabled()) return;
        health.access(write);
        healthChanged = true;
        memberFailed |= health.failed();
    }

    void endAccess(Drive drive) {
        tracking = false;
        if (!memberFailed) return;
        // Seal the last accepted filesystem write while the full stripe is still available.
        drive.flush();
        for (int i = 0; i < count; i++)
            if (media[i] != null && media[i].health.failed()) media[i] = null;
        memberFailed = false;
    }

    private void load(int disk, int row) {
        media[disk].data.get((row + 1) * SECTOR, stripe[disk]);
        track(disk, false);
    }

    private void store(int disk, int row, byte[] bytes) {
        if (media[disk] == null) return;
        media[disk].data.put((row + 1) * SECTOR, bytes);
        track(disk, true);
    }

    private int mirror(int disk) {
        if (good(disk)) return disk;
        if (level.equals("10")) return disk ^ 1;
        for (int i = 0; i < count; i++) if (good(i)) return i;
        throw new IllegalStateException("no mirror");
    }

    private int pIndex(int row) { return count - 1 - row % count; }
    private int qIndex(int row) { return level.equals("6") ? (pIndex(row) + count - 1) % count : -1; }

    private int column(int row, int ordinal) {
        if (level.equals("10")) return ordinal * 2;
        if (level.equals("1") || level.equals("0")) return ordinal;
        for (int i = 0; i < count; i++)
            if (i != pIndex(row) && i != qIndex(row) && ordinal-- == 0) return i;
        throw new IllegalStateException("invalid stripe");
    }

    // RAID 6 Q parity uses distinct nonzero weights for each physical column in GF(256).
    private static int multiply(int a, int b) {
        int result = 0;
        while (b != 0) {
            if ((b & 1) != 0) result ^= a;
            a = (a << 1) ^ ((a & 128) == 0 ? 0 : 0x11d);
            b >>>= 1;
        }
        return result;
    }

    private static int inverse(int weight) {
        for (int i = 1; i < 256; i++) if (multiply(i, weight) == 1) return i;
        throw new IllegalStateException("invalid parity coefficient");
    }

    private void parity(int row) {
        int first = pIndex(row), second = qIndex(row);
        Arrays.fill(p, (byte) 0);
        Arrays.fill(q, (byte) 0);
        for (int i = 0; i < count; i++) {
            if (i == first || i == second) continue;
            for (int j = 0; j < SECTOR; j++) {
                p[j] ^= stripe[i][j];
                if (second >= 0) q[j] ^= (byte) multiply(stripe[i][j] & 255, 1 << i);
            }
        }
    }

    private void recover(int row) {
        int first = pIndex(row), second = qIndex(row);
        int a = -1, b = -1;
        for (int i = 0; i < count; i++) {
            if (i == first || i == second) continue;
            if (good(i)) load(i, row);
            else {
                Arrays.fill(stripe[i], (byte) 0);
                if (a < 0) a = i;
                else b = i;
            }
        }
        if (a < 0) return;
        parity(row);
        if (good(first)) load(first, row);
        if (b >= 0 || !good(first)) load(second, row);
        // Subtract the surviving data from P and Q, then solve for the missing bytes.
        int factor = b >= 0 ? inverse((1 << a) ^ (1 << b)) : !good(first) ? inverse(1 << a) : 0;
        for (int j = 0; j < SECTOR; j++) {
            int sum = (stripe[first][j] ^ p[j]) & 255;
            if (b < 0 && good(first)) stripe[a][j] = (byte) sum;
            else {
                int weighted = (stripe[second][j] ^ q[j]) & 255;
                if (b >= 0) weighted ^= multiply(sum, 1 << b);
                stripe[a][j] = (byte) multiply(weighted, factor);
                if (b >= 0) stripe[b][j] = (byte) (sum ^ stripe[a][j]);
            }
        }
    }

    @Override public void read(int offset, ByteBuffer target) { transfer(offset, target, false); }
    @Override public void write(int offset, ByteBuffer source) { transfer(offset, source, true); }

    private void transfer(int offset, ByteBuffer buffer, boolean write) {
        Objects.checkFromIndexSize(offset, buffer.remaining(), capacity);
        if (!online()) throw new IllegalStateException("array offline");
        if (write && buffer.hasRemaining()) dirty = true;
        while (buffer.hasRemaining()) {
            int sector = offset / SECTOR, start = offset % SECTOR;
            int length = Math.min(SECTOR - start, buffer.remaining());
            int row = sector / columns, disk;
            if (level.equals("jbod")) {
                disk = 0;
                while (row >= members.get(disk).rows) row -= members.get(disk++).rows;
            } else disk = column(row, sector % columns);
            boolean mirrors = level.equals("1") || level.equals("10");
            if (!write) {
                int source = mirrors ? mirror(disk) : disk;
                if (good(source)) load(source, row);
                else recover(row);
                buffer.put(stripe[source], start, length);
            } else if (level.equals("5") || level.equals("6")) {
                recover(row);
                buffer.get(stripe[disk], start, length);
                parity(row);
                store(disk, row, stripe[disk]);
                store(pIndex(row), row, p);
                if (qIndex(row) >= 0) store(qIndex(row), row, q);
            } else {
                int source = mirrors ? mirror(disk) : disk;
                if (length < SECTOR) load(source, row);
                buffer.get(stripe[source], start, length);
                int copies = level.equals("1") ? count : mirrors ? 2 : 1;
                for (int i = 0; i < copies; i++) store(disk + i, row, stripe[source]);
            }
            offset += length;
        }
    }
}
