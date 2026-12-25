package li.cil.oc.core;

public record ComputerConfig(int workerThreads, int maxSignalQueueSize, int yieldTimeoutTicks) {
    public static final int MIN_SIGNAL_QUEUE_SIZE = 256;
    public static final int MIN_THREADS = 1;
    public static final int MAX_THREADS = 64;
    public static final ComputerConfig DEFAULT = new ComputerConfig(4);

    public ComputerConfig(int workerThreads) {
        this(workerThreads, MIN_SIGNAL_QUEUE_SIZE);
    }

    public ComputerConfig(int workerThreads, int maxSignalQueueSize) {
        this(workerThreads, maxSignalQueueSize, 100);
    }

    public ComputerConfig {
        if (yieldTimeoutTicks < 1) throw new IllegalArgumentException("yieldTimeoutTicks must be positive");
        if (maxSignalQueueSize < MIN_SIGNAL_QUEUE_SIZE) {
            throw new IllegalArgumentException("maxSignalQueueSize must be at least " + MIN_SIGNAL_QUEUE_SIZE);
        }
        if (workerThreads < MIN_THREADS || workerThreads > MAX_THREADS) {
            throw new IllegalArgumentException("workerThreads must be between " + MIN_THREADS + " and " + MAX_THREADS);
        }
    }
}
