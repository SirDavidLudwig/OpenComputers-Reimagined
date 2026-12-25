package li.cil.oc.config;

import li.cil.oc.core.ComputerConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class OCConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue COMPUTER_THREADS;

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
        builder.pop();
        SPEC = builder.build();
    }

    private OCConfig() {}

    public static ComputerConfig computerConfig() {
        return new ComputerConfig(COMPUTER_THREADS.getAsInt(), MAX_SIGNAL_QUEUE_SIZE.getAsInt());
    }
}
