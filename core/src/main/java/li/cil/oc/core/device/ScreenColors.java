package li.cil.oc.core.device;

/** Store fixed colors as RGB and palette references as complemented indices. */
final class ScreenColors {
    final int depth;
    private final int[] palette;

    ScreenColors(int depth) {
        this.depth = depth;
        palette = switch (depth) {
            case 1, 24 -> new int[0];
            case 4 -> new int[]{
                    0xffffff, 0xffcc33, 0xcc66cc, 0x6699ff, 0xffff33, 0x33cc33, 0xff6699, 0x333333,
                    0xcccccc, 0x336699, 0x9933cc, 0x333399, 0x663300, 0x336600, 0xff3333, 0x000000};
            case 8 -> {
                var grays = new int[16];
                for (int i = 0; i < 16; i++) grays[i] = (i + 1) * 0x0f0f0f;
                yield grays;
            }
            default -> throw new IllegalArgumentException("unsupported depth");
        };
    }

    int palette(int index) {
        if (index < 0 || index >= palette.length) throw new IllegalArgumentException("invalid palette index");
        return palette[index];
    }

    int setPalette(int index, int rgb) {
        int old = palette(index);
        palette[index] = checked(rgb, false);
        return old;
    }

    int checked(int value, boolean indexed) {
        if (indexed) {
            palette(value);
            return ~value;
        }
        if (value < 0 || value > 0xffffff) throw new IllegalArgumentException("invalid RGB");
        return value;
    }

    int rgb(int value) { return value < 0 ? palette[~value] : value; }

    int encode(int value) {
        if (value < 0 || depth == 24) return value;
        if (depth == 1) return value == 0 ? 0 : 0xffffff;
        int nearest = 0;
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < palette.length; i++) {
            int distance = distance(value, palette[i]);
            if (distance < best) {
                best = distance;
                nearest = ~i;
            }
        }
        if (depth == 8) {
            // 6 red levels, 8 green and 5 blue give 240 fixed colors alongside the palette.
            int fixed = level(value >> 16, 5) << 16 | level(value >> 8, 7) << 8 | level(value, 4);
            if (distance(value, fixed) < best) return fixed;
        }
        return nearest;
    }

    private static int level(int channel, int steps) {
        int index = ((channel & 255) * steps + 127) / 255;
        return (index * 255 + steps / 2) / steps;
    }

    private static int distance(int a, int b) {
        int r = (a >> 16) - (b >> 16);
        int g = ((a >> 8) & 255) - ((b >> 8) & 255);
        int blue = (a & 255) - (b & 255);
        return 2126 * r * r + 7152 * g * g + 722 * blue * blue;
    }
}
