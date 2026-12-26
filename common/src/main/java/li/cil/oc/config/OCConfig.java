package li.cil.oc.config;

import li.cil.oc.core.ComputerConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class OCConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue COMPUTER_THREADS;

    public static final ModConfigSpec.BooleanValue UNLIMITED_POWER;
    public static final ModConfigSpec.IntValue ENERGY_PER_TICK;
    private static final ModConfigSpec.IntValue MAX_SIGNAL_QUEUE_SIZE;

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
        ENERGY_PER_TICK = builder.comment("Energy supplied per loaded tick to each finite case (500 unit capacity).")
                .gameRestart().defineInRange("energyPerTick", 0, 0, 500);
        builder.pop();
        SPEC = builder.build();
    }

    private OCConfig() {}

    public static ComputerConfig computerConfig() {
        return new ComputerConfig(COMPUTER_THREADS.getAsInt(), MAX_SIGNAL_QUEUE_SIZE.getAsInt());
    }
}
