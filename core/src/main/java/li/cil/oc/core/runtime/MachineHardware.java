package li.cil.oc.core.runtime;

import java.util.List;
import java.util.Objects;

/** Installed hardware for one machine. Memory sizes are guest-visible, independent of host word size. */
public record MachineHardware(Cpu cpu, List<Ram> memory) {
    public static final MachineHardware DEFAULT = new MachineHardware(Cpu.TWO, Ram.K512, Ram.K512);

    public enum Cpu {
        NONE(0, 0), ONE(8, 0.5), TWO(12, 1), THREE(16, 1.5), CREATIVE(1024, 1.5);

        public final int maxComponents;
        public final double speed;

        public int instructionsPerSecond() { return (int) (1_000_000 * speed); }
        public int instructionsPerTick() { return instructionsPerSecond() / 20; }

        Cpu(int maxComponents, double speed) {
            this.maxComponents = maxComponents;
            this.speed = speed;
        }
    }

    public enum Ram {
        K192(192, 0.5), K256(256, 0.5), K384(384, 1), K512(512, 1), K768(768, 1.5), K1024(1024, 1.5);

        private final int kib;
        private final double speed;

        Ram(int kib, double speed) {
            this.kib = kib;
            this.speed = speed;
        }
    }

    public MachineHardware {
        Objects.requireNonNull(cpu);
        memory = List.copyOf(memory);
    }

    public MachineHardware(Cpu cpu, Ram... memory) { this(cpu, List.of(memory)); }

    public int memoryBytes() {
        return (int) Math.min(64 * 1024, memory.stream().mapToLong(module -> module.kib).sum()) * 1024;
    }

    public double callBudget() {
        double sum = cpu.speed;
        for (var module : memory) sum += module.speed;
        return sum / (1L + memory.size());
    }
}
