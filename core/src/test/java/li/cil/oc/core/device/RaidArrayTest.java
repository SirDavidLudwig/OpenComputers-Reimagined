package li.cil.oc.core.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static li.cil.oc.core.device.Drive.SECTOR;

class RaidArrayTest {
    private static RaidArray.Disk disk(int rows) {
        return new RaidArray.Disk(UUID.randomUUID(), ByteBuffer.allocate((rows + 1) * SECTOR));
    }

    private static List<RaidArray.Disk> disks(int count) {
        var disks = new ArrayList<RaidArray.Disk>();
        while (disks.size() < count) disks.add(disk(17));
        return disks;
    }

    static byte[] fill(RaidArray array) {
        byte[] data = new byte[array.capacity()];
        new Random(42).nextBytes(data);
        array.write(0, ByteBuffer.wrap(data));
        array.checkpoint();
        return data;
    }

    static void check(RaidArray array, byte[] data) {
        var copy = ByteBuffer.allocate(array.capacity());
        array.read(0, copy);
        assertArrayEquals(data, copy.array());
    }

    @ParameterizedTest @ValueSource(strings={"jbod","0","1","5","6","10"})
    void layoutsSurviveShuffledAssemblyAndEveryPermittedPairOfFailures(String level) {
        var disks = disks(6);
        var array = RaidArray.create(level, disks);
        int columns = switch (level) {case "1" -> 1; case "10" -> 3; case "5" -> 5; case "6" -> 4; default -> 6;};
        assertEquals(columns * 17 * SECTOR, array.capacity());
        var data = fill(array);
        for (int a = 0; a < 6; a++) for (int b = a; b < 6; b++) {
            var left = new ArrayList<>(disks);
            left.remove(disks.get(a));
            left.remove(disks.get(b));
            Collections.reverse(left);
            var loaded = RaidArray.assemble(left);
            boolean ok = switch (level) {
                case "5" -> a == b;
                case "1", "6" -> true;
                case "10" -> a == b || a / 2 != b / 2;
                default -> false;
            };
            assertEquals(ok, loaded.online());
            if (ok) check(loaded, data);
            else assertThrows(IllegalStateException.class, () -> loaded.read(0, ByteBuffer.allocate(1)));
        }
        check(RaidArray.assemble(disks.reversed()), data);
        assertThrows(IndexOutOfBoundsException.class, () -> array.write(array.capacity()-1, ByteBuffer.allocate(2)));
        check(array, data);
    }

    @ParameterizedTest @ValueSource(strings={"1","5","6","10"})
    void degradedWritesRebuildAcrossRestartAndRejectStaleMedia(String level) {
        var disks = disks(4);
        var data = fill(RaidArray.create(level, disks));
        var old = disks.removeFirst();
        var degraded = RaidArray.assemble(disks);
        Arrays.fill(data, 7, 807, (byte)79);
        degraded.write(7, ByteBuffer.wrap(data, 7, 800));
        degraded.checkpoint();
        disks.add(old);
        degraded = RaidArray.assemble(disks);
        assertEquals("degraded", degraded.status());
        check(degraded,data);
        disks.removeLast();
        disks.add(disk(22));
        degraded.rebuild(disks.getLast(), 0);
        degraded.step(6);
        degraded.checkpoint();
        var resumed = RaidArray.assemble(disks);
        assertEquals(6, resumed.cursor());
        assertEquals("rebuilding", resumed.status());
        data[3] = 88;
        resumed.write(3, ByteBuffer.wrap(new byte[]{88}));
        resumed.step(99);
        resumed.checkpoint();
        assertEquals("online", resumed.status());
        disks.removeFirst();
        check(RaidArray.assemble(disks), data);
    }

    @Test void parityReallyLivesOnMembersAndScrubDetectsDamage() {
        var disks = disks(3);
        var array = RaidArray.create("5", disks);
        var data = fill(array);
        for(int i=0;i<SECTOR;i++) assertEquals((byte)(data[i]^data[i+SECTOR]),disks.get(2).data().get(SECTOR+i));
        array.scrub();
        array.step(100);
        assertEquals(0,array.errors());
        disks.getFirst().data().put(SECTOR,(byte)~data[0]);
        array.scrub();
        array.step(100);
        assertEquals(1,array.errors());
    }

    @Test void creationAndReplacementNeverOverwriteOccupiedOrInvalidMedia() {
        var disks = disks(3);
        disks.getLast().data().put(600,(byte)4);
        assertThrows(IllegalArgumentException.class, () -> RaidArray.create("5", disks));
        assertEquals(0,disks.getFirst().data().getInt(0));
        var occupied = disks.removeLast();
        assertThrows(IllegalArgumentException.class, () -> RaidArray.create("6", disks));
        assertThrows(IllegalArgumentException.class, () -> RaidArray.create("1",List.of(disks.getFirst(),disks.getFirst())));
        fill(RaidArray.create("1", disks));
        disks.removeLast();
        var a = RaidArray.assemble(disks);
        assertThrows(IllegalArgumentException.class, () -> a.rebuild(occupied,1));
        assertThrows(IllegalArgumentException.class, () -> a.rebuild(disk(4),1));
        assertEquals(4,occupied.data().get(600));
        // This byte belongs to the random array UUID. A constant can leave it unchanged.
        var header = disks.getFirst().data();
        header.put(25, (byte) ~header.get(25));
        assertThrows(IllegalArgumentException.class, () -> RaidArray.assemble(disks));
    }
}
