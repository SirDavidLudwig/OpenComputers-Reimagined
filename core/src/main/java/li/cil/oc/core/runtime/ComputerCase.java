package li.cil.oc.core.runtime;

import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** A complete case configuration. Empty memory sockets are null, empty device slots are absent. */
public record ComputerCase(int tier, Cpu cpu, Ram ram1, Ram ram2, Map<Slot, Part> parts) {
    public enum Kind { CARD, DRIVE, FLOPPY, EEPROM }

    /** The host owns the device and its persistent node, including while it is on the shelf. */
    public record Part(Kind kind, int tier, Node node) {
        public Part {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(node);
            if (tier < 1 || tier > 3) throw new IllegalArgumentException("Invalid part tier");
        }
    }

    public enum Slot {
        CARD1(Kind.CARD, 1, 2, 3, 3),
        CARD2(Kind.CARD, 1, 1, 2, 3),
        CARD3(Kind.CARD, 0, 0, 2, 3),
        DRIVE1(Kind.DRIVE, 1, 2, 3, 3),
        DRIVE2(Kind.DRIVE, 0, 1, 2, 3),
        FLOPPY(Kind.FLOPPY, 0, 0, 1, 1),
        EEPROM(Kind.EEPROM, 3, 3, 3, 3);

        private final Kind kind;
        private final int[] limits;

        Slot(Kind kind, int... limits) {
            this.kind = kind;
            this.limits = limits;
        }

        public int limit(int tier) {
            if (tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid case tier");
            return limits[tier - 1];
        }
    }

    public ComputerCase {
        if (tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid case tier");
        if (cpu.ordinal() > tier) throw new IllegalArgumentException("CPU exceeds case tier");
        if (Stream.of(ram1, ram2).anyMatch(r -> r != null && r.ordinal() / 2 >= tier))
            throw new IllegalArgumentException("RAM exceeds case tier");
        parts = Map.copyOf(parts);
        var occupied = new HashSet<Node>();
        parts.forEach((slot, part) -> {
            if (slot.kind != part.kind || part.tier > slot.limit(tier))
                throw new IllegalArgumentException("Incompatible part in " + slot);
            if (!occupied.add(part.node)) throw new IllegalArgumentException("Part installed twice");
        });
    }

    MachineHardware hardware() {
        return new MachineHardware(cpu, Stream.of(ram1, ram2).filter(Objects::nonNull).toList());
    }

    List<Node> nodes() {
        return parts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> e.getValue().node).toList();
    }
}
