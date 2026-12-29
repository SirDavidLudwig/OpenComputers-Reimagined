package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.util.Arrays;
import java.util.Map;

import static java.util.Map.entry;
import static li.cil.oc.core.component.Callback.Access.METHOD;

/** Two bit planes per vertical column. Lua coordinates and palette indices start at one. */
public final class Hologram implements Component.Shared {
    @Override public void detach(CallContext caller) {}
    public static final int WIDTH = 48, HEIGHT = 32;
    private static final int COLUMNS = WIDTH * WIDTH;
    private final int[] planes = new int[2 * COLUMNS];
    private final int[] palette;
    private final int tier;
    private int lit, version;
    private double scale = 1, x, y, z;
    public record Rotation(double degrees, double x, double y, double z) {}
    private Rotation rotation = new Rotation(0,0,1,0), speed = rotation;

    public Hologram(int tier) {
        if (tier != 1 && tier != 2) throw new IllegalArgumentException("invalid tier");
        this.tier = tier;
        palette = tier == 1 ? new int[]{0x00ff00} : new int[]{0xff0000,0x00ff00,0x0000ff};
    }

    public static final ComponentType<Hologram> TYPE = new ComponentType<>("hologram", Map.ofEntries(
            entry("getDimensions", new Callback<>("Voxel dimensions", (d,c,a) -> new Object[]{WIDTH,HEIGHT,WIDTH})),
            entry("maxDepth", new Callback<>("Bits per voxel", (d,c,a) -> new Object[]{d.tier})),
            entry("get", new Callback<>("Read voxel at x,y,z", 256, METHOD, (d,c,a) -> new Object[]{
                    d.get(index(a,0,WIDTH), index(a,1,HEIGHT), index(a,2,WIDTH))})),
            entry("set", new Callback<>("Set voxel at x,y,z", 256, METHOD, (d,c,a) -> {
                d.write(column(a,2), 1 << index(a,1,HEIGHT), d.color(a,3));
                return null;
            })),
            entry("fill", new Callback<>("Fill x,z,[minY,]maxY,color", 128, METHOD, (d,c,a) -> {
                int end = a.count() >= 5 ? 3 : 2;
                int min = end == 3 ? Math.clamp(a.checkInteger(2),1,HEIGHT) : 1;
                int max = Math.clamp(a.checkInteger(end),1,HEIGHT);
                if (min > max) throw new IllegalArgumentException("interval is empty");
                d.write(column(a,1), (-1 << (min - 1)) & (-1 >>> (HEIGHT - max)), d.color(a,end + 1));
                return null;
            })),
            entry("clear", new Callback<>("Clear all voxels", (d,c,a) -> {
                Arrays.fill(d.planes,0);
                d.lit = 0;
                d.version++;
                return null;
            })),
            entry("setRaw", new Callback<>("One byte per voxel in x,z,y order", (d,c,a) -> {
                d.raw(a.checkByteArray(0));
                c.pause(4);
                return null;
            })),
            entry("copy", new Callback<>("Translate a rectangle of columns", (d,c,a) -> {
                d.copy(a);
                return null;
            })),
            entry("getPaletteColor", new Callback<>("Read palette RGB", (d,c,a) ->
                    new Object[]{d.palette[index(a,0,d.palette.length)]})),
            entry("setPaletteColor", new Callback<>("Replace palette RGB", (d,c,a) -> {
                int i = index(a,0,d.palette.length), old = d.palette[i];
                d.palette[i] = a.checkInteger(1) & 0xffffff;
                d.version++;
                return new Object[]{old};
            })),
            entry("getScale", new Callback<>("Read projection scale", (d,c,a) -> new Object[]{d.scale})),
            entry("setScale", new Callback<>("Scale projection", (d,c,a) -> {
                d.scale = Math.clamp(finite(a,0),1.0/3,2 + d.tier);
                d.version++;
                return null;
            })),
            entry("getTranslation", new Callback<>("Read projection offset", (d,c,a) -> new Object[]{d.x,d.y,d.z})),
            entry("setTranslation", new Callback<>("Offset in projection sizes", (d,c,a) -> {
                d.translate(finite(a,0),finite(a,1),finite(a,2));
                return null;
            })),
            entry("setRotation", new Callback<>("Rotate in degrees about an axis", (d,c,a) -> d.rotate(a,false))),
            entry("setRotationSpeed", new Callback<>("Spin in degrees per second", (d,c,a) -> d.rotate(a,true)))
    ));

    private static int index(Arguments args, int i, int max) {
        int value = args.checkInteger(i);
        if (value < 1 || value > max) throw new IllegalArgumentException("index out of bounds");
        return value - 1;
    }

    private static int column(Arguments args, int z) { return index(args,0,WIDTH)*WIDTH + index(args,z,WIDTH); }

    private int color(Arguments args, int i) {
        if (args.checkAny(i) instanceof Boolean b) return b ? 1 : 0;
        int value = args.checkInteger(i);
        if (value < 0 || value > palette.length) throw new IllegalArgumentException("invalid color");
        return value;
    }

    private static double finite(Arguments args, int i) {
        double value = args.checkDouble(i);
        if (!Double.isFinite(value)) throw new IllegalArgumentException("expected finite value");
        return value;
    }

    private void translate(double x, double y, double z) {
        double max = tier * 0.25;
        this.x = Math.clamp(x,-max,max);
        this.y = Math.clamp(y,0,2 * max);
        this.z = Math.clamp(z,-max,max);
        version++;
    }

    private Object[] rotate(Arguments a, boolean spin) {
        if (tier == 1) return new Object[]{null,"not supported"};
        double angle = finite(a,0);
        double x = finite(a,1), y = finite(a,2), z = finite(a,3);
        double length = Math.hypot(x,Math.hypot(y,z));
        if (length == 0 || !Double.isFinite(length)) throw new IllegalArgumentException("invalid axis");
        var value = new Rotation(spin ? Math.clamp(angle,-1440,1440) : angle % 360,x/length,y/length,z/length);
        if (spin) speed = value;
        else rotation = value;
        version++;
        return new Object[]{true};
    }

    public synchronized int get(int x, int y, int z) {
        int col = x * WIDTH + z;
        return ((planes[col] >>> y) & 1) | (((planes[col + COLUMNS] >>> y) & 1) << 1);
    }

    private synchronized void write(int col, int mask, int color) {
        update(col, (color & 1) == 0 ? planes[col] & ~mask : planes[col] | mask,
                (color & 2) == 0 ? planes[col + COLUMNS] & ~mask : planes[col + COLUMNS] | mask);
    }

    private void update(int col, int low, int high) {
        if (planes[col] == low && planes[col + COLUMNS] == high) return;
        if ((planes[col] | planes[col + COLUMNS]) == 0) lit++;
        if ((low | high) == 0) lit--;
        planes[col] = low;
        planes[col + COLUMNS] = high;
        version++;
    }

    private void raw(byte[] bytes) {
        for (int i = 0; i < Math.min(COLUMNS,bytes.length / HEIGHT); i++) {
            int low = 0, high = 0;
            for (int y = 0; y < HEIGHT; y++) {
                int color = bytes[i * HEIGHT + y] & palette.length;
                low |= (color & 1) << y;
                high |= (color >> 1) << y;
            }
            update(i,low,high);
        }
    }

    private void copy(Arguments args) {
        int x = index(args,0,WIDTH), z = index(args,1,WIDTH);
        int w = Math.min(WIDTH - x,args.checkInteger(2)), d = Math.min(WIDTH - z,args.checkInteger(3));
        int dx = args.checkInteger(4), dz = args.checkInteger(5);
        if (dx <= -WIDTH || dx >= WIDTH || dz <= -WIDTH || dz >= WIDTH || w <= 0 || d <= 0) return;
        int[] before = planes.clone();
        for (int i = x; i < x + w; i++) for (int j = z; j < z + d; j++) {
            if (i + dx < 0 || i + dx >= WIDTH || j + dz < 0 || j + dz >= WIDTH) continue;
            int source = i * WIDTH + j;
            update(source + dx * WIDTH + dz,before[source],before[source + COLUMNS]);
        }
    }

    public synchronized int version() { return version; }
    public synchronized double cost() { return 0.2 * lit / COLUMNS * scale; }
    public int rgb(int color) { return palette[color - 1]; }
    public double scale() { return scale; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public Rotation rotation() { return rotation; }
    public Rotation speed() { return speed; }

    // One compact image for chunk saves and client snapshots.
    public synchronized int[] snapshot() {
        int[] image = Arrays.copyOf(planes,planes.length + palette.length + 12);
        System.arraycopy(palette,0,image,planes.length,palette.length);
        int i = planes.length + palette.length;
        for (double value : new double[]{scale,x,y,z,rotation.degrees,rotation.x,rotation.y,rotation.z,
                speed.degrees,speed.x,speed.y,speed.z}) image[i++] = Float.floatToIntBits((float)value);
        return image;
    }

    public static Hologram restore(int tier, int[] image) {
        var h = new Hologram(tier);
        int end = h.planes.length + h.palette.length;
        if (image.length != end + 12) return h;
        float[] t = new float[12];
        for (int i = 0; i < t.length; i++) {
            t[i] = Float.intBitsToFloat(image[end+i]);
            if (!Float.isFinite(t[i])) return h;
        }
        h.scale = Math.clamp(t[0],1.0/3,tier + 2);
        h.translate(t[1],t[2],t[3]);
        if (tier == 2) {
            h.rotation = new Rotation(t[4] % 360,t[5],t[6],t[7]);
            h.speed = new Rotation(Math.clamp(t[8],-1440,1440),t[9],t[10],t[11]);
        }
        for (int i = 0; i < h.palette.length; i++) h.palette[i] = image[h.planes.length+i] & 0xffffff;
        for (int i = 0; i < COLUMNS; i++) h.update(i,image[i],tier == 2 ? image[i+COLUMNS] : 0);
        return h;
    }
}
