package li.cil.oc.standalone;

import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;

import java.util.stream.IntStream;

/** The standalone parts shelf has two chips and one hard disk of each tier. Zero means empty. */
record Hardware(int tier, Cpu cpu, Ram first, Ram second, int gpu, int modems, int chip, int bay1, int bay2) {
    Hardware {
        if (gpu < 0 || gpu > 3 || modems < 0 || modems > 2 || chip < 0 || chip > 2 ||
                bay1 < 0 || bay1 > 3 || bay2 < 0 || bay2 > 3 || bay1 != 0 && bay1 == bay2)
            throw new IllegalArgumentException("Invalid hardware selection");
    }

    static Hardware stock(int gpu) {
        return new Hardware(3, Cpu.TWO, Ram.K512, Ram.K512, gpu, 1, 1, 1, 0);
    }

    Hardware graphics(int level) {
        return new Hardware(tier, cpu, first, second, level, modems, chip, bay1, bay2);
    }

    int[] disks() { return IntStream.of(bay1, bay2).filter(i -> i != 0).toArray(); }

    private static Ram ram(String value) { return value.equals("-") ? null : Ram.valueOf(value); }

    static Hardware parse(String text) {
        String[] p = text.split(" ", -1);
        if (p.length != 9) throw new IllegalArgumentException("Invalid case configuration");
        return new Hardware(Integer.parseInt(p[0]), Cpu.valueOf(p[1]), ram(p[2]), ram(p[3]),
                Integer.parseInt(p[4]), Integer.parseInt(p[5]), Integer.parseInt(p[6]),
                Integer.parseInt(p[7]), Integer.parseInt(p[8]));
    }

    String encode() {
        return tier + " " + cpu + " " + (first == null ? "-" : first) + " " + (second == null ? "-" : second)
                + " " + gpu + " " + modems + " " + chip + " " + bay1 + " " + bay2;
    }
}
