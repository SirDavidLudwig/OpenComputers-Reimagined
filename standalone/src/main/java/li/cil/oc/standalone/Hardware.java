package li.cil.oc.standalone;

import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.core.runtime.MachineHardware.Ram;

import java.util.List;
import java.util.stream.IntStream;

/** The standalone parts shelf has two chips and one hard disk of each tier. Zero means empty. */
record Hardware(int tier, Cpu cpu, Ram first, Ram second, int gpu, String network, int chip, int bay1, int bay2) {
    Hardware {
        cards(network);
        if (gpu < 0 || gpu > 3 || chip < 0 || chip > 2 ||
                bay1 < 0 || bay1 > 3 || bay2 < 0 || bay2 > 3 || bay1 != 0 && bay1 == bay2)
            throw new IllegalArgumentException("Invalid hardware selection");
    }

    // 0, 1 and 2 are the original wired-card counts stored in existing profiles.
    static List<String> cards(String network) {
        return switch (network) {
            case "0" -> List.of();
            case "1" -> List.of("modem");
            case "2" -> List.of("modem", "modem-2");
            case "radio1", "radio2", "linked" -> List.of(network);
            case "wired+radio1" -> List.of("modem", "radio1");
            case "wired+radio2" -> List.of("modem", "radio2");
            case "radio1+radio1" -> List.of("radio1", "radio1-2");
            case "radio1+radio2" -> List.of("radio1", "radio2");
            case "radio2+radio2" -> List.of("radio2", "radio2-2");
            default -> throw new IllegalArgumentException("Invalid modem selection");
        };
    }

    List<String> cards() { return cards(network); }

    static Hardware stock(int gpu) {
        return new Hardware(3, Cpu.TWO, Ram.K512, Ram.K512, gpu, "1", 1, 1, 0);
    }

    Hardware graphics(int level) {
        return new Hardware(tier, cpu, first, second, level, network, chip, bay1, bay2);
    }

    int[] disks() { return IntStream.of(bay1, bay2).filter(i -> i != 0).toArray(); }

    private static Ram ram(String value) { return value.equals("-") ? null : Ram.valueOf(value); }

    static Hardware parse(String text) {
        String[] p = text.split(" ", -1);
        if (p.length != 9) throw new IllegalArgumentException("Invalid case configuration");
        return new Hardware(Integer.parseInt(p[0]), Cpu.valueOf(p[1]), ram(p[2]), ram(p[3]),
                Integer.parseInt(p[4]), p[5], Integer.parseInt(p[6]),
                Integer.parseInt(p[7]), Integer.parseInt(p[8]));
    }

    String encode() {
        return tier + " " + cpu + " " + (first == null ? "-" : first) + " " + (second == null ? "-" : second)
                + " " + gpu + " " + network + " " + chip + " " + bay1 + " " + bay2;
    }
}
