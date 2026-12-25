package li.cil.oc.core;

public record ComputerConfig(int workerThreads) {
    public static final int MIN_THREADS = 1;
    public static final int MAX_THREADS = 64;
    public static final ComputerConfig DEFAULT = new ComputerConfig(4);

    public ComputerConfig {
        if (workerThreads < MIN_THREADS || workerThreads > MAX_THREADS) {
            throw new IllegalArgumentException("workerThreads must be between " + MIN_THREADS + " and " + MAX_THREADS);
        }
    }
}
