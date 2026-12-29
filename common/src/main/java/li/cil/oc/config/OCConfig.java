package li.cil.oc.config;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.device.DriveHealth;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class OCConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue COMPUTER_THREADS;
    public static final ModConfigSpec.ConfigValue<String> INTERNET_ORIGINS;

    public static final ModConfigSpec.BooleanValue UNLIMITED_POWER;
    public static final ModConfigSpec.IntValue ENERGY_PER_TICK;
    private static final ModConfigSpec.IntValue MAX_SIGNAL_QUEUE_SIZE;

    public static final ModConfigSpec.BooleanValue DURABILITY_ENABLED;
    public static final ModConfigSpec.IntValue DURABILITY;
    public static final ModConfigSpec.DoubleValue READ_WEAR_CHANCE, WRITE_WEAR_CHANCE;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.push("computer");
        COMPUTER_THREADS = builder
                .comment("Number of worker threads shared by all computers on this server.")
                .gameRestart()
                .defineInRange("threads", ComputerConfig.DEFAULT.workerThreads(),
                        ComputerConfig.MIN_THREADS, ComputerConfig.MAX_THREADS);
        MAX_SIGNAL_QUEUE_SIZE = builder
                .comment("Maximum number of pending signals per computer.")
                .gameRestart()
                .defineInRange("maxSignalQueueSize", ComputerConfig.DEFAULT.maxSignalQueueSize(),
                        ComputerConfig.MIN_SIGNAL_QUEUE_SIZE, Integer.MAX_VALUE);
        UNLIMITED_POWER = builder.comment("Ignore energy costs. Creative cases always have unlimited power.")
                .gameRestart().define("unlimitedPower", true);
        ENERGY_PER_TICK = builder.comment("Energy supplied per loaded tick to each finite case (500 capacity) or robot (20000 capacity).")
                .gameRestart().defineInRange("energyPerTick", 0, 0, 500);
        builder.pop();
        builder.push("internet");
        INTERNET_ORIGINS = builder.comment("Comma-separated trusted origins, e.g. https://example.org,tcp://example.org:1234. Empty disables internet cards. All guests can use these endpoints.")
                .gameRestart().define("allowedOrigins", "");
        builder.pop();
        var wear = DriveHealth.Settings.DEFAULT;
        builder.push("hardDrives");
        DURABILITY_ENABLED = builder.comment("Track HDD reads and writes and allow permanent failure at zero durability.")
                .gameRestart().define("durabilityEnabled", wear.enabled());
        DURABILITY = builder.comment("Initial durability for drives without existing wear history.")
                .gameRestart().defineInRange("durability", wear.durability(), 1, Integer.MAX_VALUE);
        READ_WEAR_CHANCE = builder.comment("Probability of losing one point on a read.")
                .gameRestart().defineInRange("readWearChance", wear.readChance(), 0.0, 1.0);
        WRITE_WEAR_CHANCE = builder.comment("Probability of losing one point on a write.")
                .gameRestart().defineInRange("writeWearChance", wear.writeChance(), 0.0, 1.0);
        builder.pop();
        SPEC = builder.build();
    }

    private OCConfig() {}

    public static DriveHealth.Settings driveHealth() {
        return new DriveHealth.Settings(DURABILITY_ENABLED.get(), DURABILITY.getAsInt(),
                READ_WEAR_CHANCE.get(), WRITE_WEAR_CHANCE.get());
    }

    public static ComputerConfig computerConfig() {
        return new ComputerConfig(COMPUTER_THREADS.getAsInt(), MAX_SIGNAL_QUEUE_SIZE.getAsInt());
    }
}
