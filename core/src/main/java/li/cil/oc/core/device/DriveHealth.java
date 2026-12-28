package li.cil.oc.core.device;

import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/** SMART state belongs to the physical disk, independently of its controller or partitioning. */
public final class DriveHealth {
    public record Settings(boolean enabled, int durability, double readChance, double writeChance) {
        public static final Settings DEFAULT = new Settings(false, 10_000, 0.001, 0.002);

        public Settings {
            if (durability <= 0 || !(readChance >= 0 && readChance <= 1) || !(writeChance >= 0 && writeChance <= 1))
                throw new IllegalArgumentException("Invalid HDD wear settings");
        }
    }

    private Settings settings = Settings.DEFAULT;
    private final DoubleSupplier random;
    private int maximum, remaining;
    private long reads, writes;

    public DriveHealth() { this(() -> ThreadLocalRandom.current().nextDouble()); }
    DriveHealth(DoubleSupplier random) { this.random = random; }
    public void configure(Settings settings) { this.settings = java.util.Objects.requireNonNull(settings); }

    void requireAvailable() {
        if (failed()) throw new IllegalArgumentException("drive failed");
    }

    // The operation which spends the last point completes. Subsequent requests fail.
    void access(boolean write) {
        if (!settings.enabled() || failed()) return;
        if (maximum == 0) maximum = remaining = settings.durability();
        if (write) writes++;
        else reads++;
        double chance = write ? settings.writeChance() : settings.readChance();
        if (chance > 0 && random.getAsDouble() < chance) remaining--;
    }

    record State(int maximum, int remaining, long reads, long writes) {}

    State state() { return maximum == 0 ? null : new State(maximum, remaining, reads, writes); }

    void restore(State state) {
        if (state == null) return;
        maximum = state.maximum();
        remaining = state.remaining();
        reads = state.reads();
        writes = state.writes();
    }

    boolean enabled() { return settings.enabled(); }
    public boolean failed() { return maximum != 0 && remaining == 0; }
    public double percent() { return maximum == 0 ? 100.0 : 100.0 * remaining / maximum; }
    public Map<String,Object> smart() {
        return Map.of("enabled", settings.enabled(), "reads", reads, "writes", writes,
                "durability", maximum == 0 ? settings.durability() : remaining,
                "maxDurability", maximum == 0 ? settings.durability() : maximum,
                "health", percent(), "failed", failed());
    }
}
