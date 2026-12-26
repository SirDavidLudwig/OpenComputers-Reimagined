package li.cil.oc.core.device;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.CRC32;

import static li.cil.oc.core.device.Drive.SECTOR;

/** OCF1's live index. File payloads stay on the medium, even while rearranging extents. */
final class VolumeStorage {
    private final BlockDevice device;
    private final Block[] slots;
    private int free = 1;
    private final ByteBuffer zero = ByteBuffer.allocate(SECTOR);
    private final ByteBuffer scratch = ByteBuffer.allocate(SECTOR);

    VolumeStorage(BlockDevice device) {
        this.device = device;
        slots = new Block[device.capacity() / SECTOR];
    }

    ByteBuffer read(int offset, int size) {
        var result = ByteBuffer.allocate(size);
        device.read(offset, result);
        return result.flip();
    }

    void write(int offset, ByteBuffer bytes) {
        device.write(offset, bytes);
    }

    int checksum() {
        var crc = new CRC32();
        for (int start = 0; start < device.capacity(); start += SECTOR) {
            device.read(start, scratch.clear());
            crc.update(scratch.flip().position(start == 0 ? 8 : 0));
        }
        return (int) crc.getValue();
    }

    // Skip untouched sectors so clearing a sparse volume does not allocate its holes.
    void clearFrom(int offset, boolean force) {
        for (; offset < device.capacity(); offset += SECTOR) {
            device.read(offset, scratch.clear());
            if (scratch.flip().equals(zero.clear())) continue;
            if (!force) throw new IllegalArgumentException("non-empty range, use force to erase");
            device.write(offset, zero.clear());
        }
    }

    private static final class Block {
        int slot;
        Block(int slot) { this.slot = slot; }
    }

    final class Contents {
        private final ArrayList<Block> blocks = new ArrayList<>();
        private int length;

        Contents(int offset, int size) {
            length = size;
            for (int n = 0; n < size; n += SECTOR) {
                int slot = (offset + n) / SECTOR;
                blocks.add(slots[slot] = new Block(slot));
            }
        }

        int length() { return length; }
        int sector(int position) { return blocks.get(position / SECTOR).slot; }

        void truncate() {
            releaseFrom(0);
            length = 0;
        }

        private void releaseFrom(int count) {
            while (blocks.size() > count) {
                int slot = blocks.removeLast().slot;
                slots[slot] = null;
                free = Math.min(free, slot);
            }
        }

        void transfer(int offset, byte[] bytes, boolean writing) {
            int end = offset + bytes.length;
            if (!writing || end <= length) {
                copy(offset, bytes, writing);
                return;
            }
            int count = blocks.size();
            try {
                while (blocks.size() * SECTOR < end) {
                    int slot = freeSlot();
                    device.write(slot * SECTOR, zero.clear());
                    blocks.add(slots[slot] = new Block(slot));
                }
                // A previous failed append may have written past EOF in the last sector.
                int gap = Math.min(offset, count * SECTOR) - length;
                if (gap > 0) {
                    int tail = blocks.get(count - 1).slot * SECTOR + length % SECTOR;
                    device.write(tail, zero.clear().limit(gap));
                }
                copy(offset, bytes, true);
                length = end;
            } catch (RuntimeException failure) {
                releaseFrom(count);
                throw failure;
            }
        }

        private void copy(int offset, byte[] bytes, boolean writing) {
            int end = offset + bytes.length;
            for (int pos = offset; pos < end;) {
                int within = pos % SECTOR;
                int size = Math.min(end - pos, SECTOR - within);
                int address = blocks.get(pos / SECTOR).slot * SECTOR + within;
                var part = ByteBuffer.wrap(bytes, pos - offset, size);
                if (writing) device.write(address, part);
                else device.read(address, part);
                pos += size;
            }
        }

        void place(int offset) {
            int target = offset / SECTOR;
            for (var block : blocks) {
                if (block.slot != target) {
                    // Use a free metadata slot so a failed move never overwrites live data.
                    if (slots[target] != null) move(slots[target], freeSlot());
                    move(block, target);
                }
                target++;
            }
        }
    }

    private int freeSlot() {
        while (slots[free] != null) free++;
        return free;
    }

    private void move(Block block, int target) {
        device.read(block.slot * SECTOR, scratch.clear());
        device.write(target * SECTOR, scratch.flip());
        slots[block.slot] = null;
        free = Math.min(free, block.slot);
        slots[target] = block;
        block.slot = target;
    }
}
