package li.cil.oc.core.device;

/** Operations per unit of CPU/RAM call budget. Latency is measured in simulated ticks. */
public record DrivePerformance(int sectorReads, int sectorWrites, int byteReads, int byteWrites,
                               int fileReads, int fileWrites, int platters, int accessTicks, int seekTicks) {
    // OC debits the default @Callback limit in addition to the device-specific cost.
    static final double CALLBACK_COST = 1.0 / Integer.MAX_VALUE;
    public static final DrivePerformance FLOPPY = new DrivePerformance(20, 10, 64, 32, 1, 1, 1, 0, 2);
    public static final DrivePerformance HDD_ONE = new DrivePerformance(30, 15, 80, 40, 4, 2, 2, 0, 2);
    public static final DrivePerformance HDD_TWO = new DrivePerformance(40, 20, 96, 48, 7, 3, 4, 0, 2);
    public static final DrivePerformance HDD_THREE = new DrivePerformance(50, 25, 112, 56, 10, 4, 8, 0, 2);

    public DrivePerformance {
        if (sectorReads < 1 || sectorWrites < 1 || byteReads < 1 || byteWrites < 1 || fileReads < 1 || fileWrites < 1)
            throw new IllegalArgumentException("invalid drive rate");
        if (platters < 1 || accessTicks < 0 || seekTicks < 0) throw new IllegalArgumentException("invalid drive timing");
    }
}
