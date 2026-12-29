package li.cil.oc.core.runtime;

import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** Complete case or server inventory. Empty sockets are absent. */
public record ComputerCase(int tier, Cpu cpu, List<Ram> memory, Map<Slot, Part> parts,
                           boolean server, List<Integer> buses) {
    public ComputerCase(int tier, Cpu cpu, Ram ram1, Ram ram2, Map<Slot, Part> parts) {
        this(tier, cpu, Stream.of(ram1, ram2).filter(Objects::nonNull).toList(), parts, false, List.of());
    }

    public static ComputerCase server(int tier, Cpu cpu, List<Ram> memory, List<Integer> buses, Map<Slot, Part> parts) {
        return new ComputerCase(tier, cpu, memory, parts, true, buses);
    }

    public int maxComponents() {
        int limit = cpu.maxComponents;
        for (int bus : buses) limit += Cpu.values()[bus].maxComponents;
        return limit;
    }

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
        EEPROM(Kind.EEPROM, 3, 3, 3, 3),
        CARD4(Kind.CARD, 0, 0, 0, 0),
        DRIVE3(Kind.DRIVE, 0, 0, 0, 0),
        DRIVE4(Kind.DRIVE, 0, 0, 0, 0);

        private final Kind kind;
        private final int[] limits;

        Slot(Kind kind, int... limits) {
            this.kind = kind;
            this.limits = limits;
        }

        public int serverLimit(int tier) {
            return switch (this) {
                case CARD1, DRIVE1, DRIVE2 -> tier == 1 ? 2 : 3;
                case CARD2 -> tier < 3 ? 2 : 3;
                case CARD3 -> tier == 1 ? 0 : tier == 4 ? 3 : 2;
                case CARD4 -> tier < 3 ? 0 : tier == 4 ? 3 : 2;
                case DRIVE3 -> tier < 2 ? 0 : 3;
                case DRIVE4 -> tier < 3 ? 0 : 3;
                case EEPROM -> 3;
                case FLOPPY -> 0;
            };
        }

        public int limit(int tier) {
            if (tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid case tier");
            return limits[tier - 1];
        }
    }

    public ComputerCase {
        if (tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid case tier");
        memory = List.copyOf(memory);
        buses = List.copyOf(buses);
        int limit = server && tier < 3 ? tier + 1 : tier;
        if (memory.size() > (server ? Math.min(tier + 1, 4) : 2)) throw new IllegalArgumentException("Too much RAM");
        if (buses.size() > (server ? Math.min(tier, 3) : 0)
                || buses.stream().anyMatch(t -> t < 1 || t > 4 || Math.min(t, 3) > limit))
            throw new IllegalArgumentException("Invalid component buses");
        if (cpu.ordinal() > limit) throw new IllegalArgumentException("CPU exceeds case tier");
        if (memory.stream().anyMatch(r -> r.ordinal() / 2 >= limit))
            throw new IllegalArgumentException("RAM exceeds case tier");
        parts = Map.copyOf(parts);
        var occupied = new HashSet<Node>();
        parts.forEach((slot, part) -> {
            if (slot.kind != part.kind || part.tier > (server ? slot.serverLimit(tier) : slot.limit(tier)))
                throw new IllegalArgumentException("Incompatible part in " + slot);
            if (!occupied.add(part.node)) throw new IllegalArgumentException("Part installed twice");
        });
    }

    MachineHardware hardware() {
        return new MachineHardware(cpu, memory);
    }

    List<Node> nodes() {
        return parts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> e.getValue().node).toList();
    }
}
