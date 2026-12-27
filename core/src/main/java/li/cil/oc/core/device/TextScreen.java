package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.util.Arrays;
import java.util.Map;

/** One-based screen coordinates. Each Unicode code point occupies one cell. */
public final class TextScreen implements Component.PowerConsumer {
    static final int BASIC_CELLS = DisplayTier.ONE.width * DisplayTier.ONE.height;
    public record Cell(int codePoint, int foreground, int background) {}

    public static final ComponentType<TextScreen> TYPE = new ComponentType<>("screen", Map.of(
            "getAspectRatio", new Callback<>("Physical dimensions in panels", (s,c,a) -> s.aspectRatio()),
            "isPrecise", new Callback<>("Sub-cell touch coordinates", (s,c,a) -> new Object[]{s.precise}),
            "setPrecise", new Callback<>("Enable sub-cell coordinates", (s,c,a) -> s.precision(a.checkBoolean(0))),
            "isTouchModeInverted", new Callback<>("Sneak to open terminal", (s,c,a) -> new Object[]{s.inverted}),
            "setTouchModeInverted", new Callback<>("Swap terminal and touch", (s,c,a) -> new Object[]{s.setTouchModeInverted(a.checkBoolean(0))}),
            "getKeyboards", new Callback<>("No attached keyboards", (s,c,a) -> new Object[]{java.util.List.of()}),
            "isOn", new Callback<>("Power state", (s,c,a) -> new Object[]{s.on}),
            "turnOn", new Callback<>("Enable display", (s,c,a) -> new Object[]{s.power(c, true)}),
            "turnOff", new Callback<>("Disable display", (s,c,a) -> new Object[]{s.power(c, false)})
    ));

    final int maxWidth;
    final int maxHeight;
    final int maxDepth;
    ScreenColors colors;
    int width;
    int height;
    private int viewportWidth;
    private int viewportHeight;
    int foreground = 0xffffff;
    int background;
    private Cell[] cells;
    private boolean on = true;
    private boolean powered = true;
    private boolean precise, inverted;
    private ScreenLayout layout = ScreenLayout.SINGLE;
    private double energyPerInterval;
    // VRAM pages stay dirty until uploaded, physical screens until the lit area is measured.
    boolean dirty = true;
    private long revision;
    private long faultRevision = -1;

    private void changed() {
        dirty = true;
        revision++;
    }

    /** Compare on the same screen to skip unchanged frames. Zero denotes a dark panel. */
    public synchronized long revision() { return isOn() ? revision : 0; }

    public TextScreen(DisplayTier tier) {
        this(tier.width, tier.height, tier.depth);
    }

    /** Custom true-color surface for hosts that do not simulate a hardware tier. */
    public TextScreen(int width, int height) {
        this(width, height, 24);
    }

    TextScreen(int width, int height, int depth) {
        if (width < 1 || height < 1 || (long) width * height > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("invalid screen size");
        }
        maxWidth = width;
        maxHeight = height;
        maxDepth = depth;
        colors = new ScreenColors(depth);
        resize(width, height);
    }

    private synchronized Object[] precision(boolean value) {
        if (maxDepth < DisplayTier.THREE.depth) return new Object[]{null, "unsupported operation"};
        boolean previous = precise;
        precise = value;
        if (previous != value) changed();
        return new Object[]{previous};
    }

    public synchronized boolean inverted() { return inverted; }

    public synchronized boolean setTouchModeInverted(boolean value) {
        boolean previous = inverted;
        inverted = value;
        if (previous != value) changed();
        return previous;
    }

    /** Map a point in blocks from the top left, rejecting bezel and letterbox hits. */
    public synchronized Object[] touch(double x, double y) {
        if (maxDepth < DisplayTier.TWO.depth) return null;
        double scale = layout.scale(viewportWidth, viewportHeight);
        double column = (x - layout.width() / 2.0) / scale + viewportWidth / 2.0;
        double row = (y - layout.height() / 2.0) / (2 * scale) + viewportHeight / 2.0;
        if (!(column >= 0 && column < viewportWidth && row >= 0 && row < viewportHeight)) return null;
        return precise ? new Object[]{column, row} : new Object[]{(int) column + 1, (int) row + 1};
    }

    public int width() { return width; }
    public int depth() { return colors.depth; }
    public int height() { return height; }
    public int viewportWidth() { return viewportWidth; }
    public int viewportHeight() { return viewportHeight; }

    /** Rendering needs power as well as the guest-controlled switch. */
    public synchronized boolean isOn() { return on && powered; }

    private synchronized Object[] aspectRatio() {
        return new Object[]{layout.width(), layout.height()};
    }

    /** Hidden panels lose their old contents, but keep their mode and power switch. */
    public synchronized void layout(ScreenLayout tile) {
        layout = tile.origin() ? tile : ScreenLayout.SINGLE;
        dirty = true;
        if (!tile.origin()) {
            foreground = 0xffffff;
            background = 0;
            fill(clip(1, 1, width, height), ' ');
        }
    }

    private double fullyLitCost() {
        return 0.05 * INTERVAL_TICKS * maxWidth * maxHeight / BASIC_CELLS * layout.width() * layout.height();
    }

    @Override
    public synchronized void updatePower(CallContext caller) {
        if (!on) return;
        if (dirty) {
            int lit = 0;
            for (int y = 0; y < viewportHeight; y++) {
                for (int x = 0; x < viewportWidth; x++) {
                    var cell = cells[y * width + x];
                    // A space hides the foreground. A full block hides the background.
                    if ((cell.codePoint != ' ' && colors.rgb(cell.foreground) != 0) ||
                            (cell.codePoint != 0x2588 && colors.rgb(cell.background) != 0)) lit++;
                }
            }
            energyPerInterval = fullyLitCost() * lit / (viewportWidth * viewportHeight);
            dirty = false;
        }
        powered = energyPerInterval == 0 || caller.consumeEnergy(energyPerInterval);
    }

    public synchronized void togglePower(CallContext caller) {
        power(caller, !on);
    }

    private synchronized boolean power(CallContext caller, boolean value) {
        if (on == value) return false;
        on = value;
        if (on) {
            // The original switch drains a partial reserve, unlike periodic billing.
            double cost = fullyLitCost();
            double charge = Math.min(cost, caller.energy());
            powered = charge > 0 && caller.consumeEnergy(charge) && charge == cost;
        }
        return true;
    }

    public Cell cell(int x, int y) {
        var cell = stored(x, y);
        if (cell.foreground >= 0 && cell.background >= 0) return cell;
        return new Cell(cell.codePoint, colors.rgb(cell.foreground), colors.rgb(cell.background));
    }

    Cell stored(int x, int y) {
        if (!inside(x, y)) throw new IllegalArgumentException("position outside screen");
        return cells[index(x, y)];
    }

    public String line(int y) {
        var result = new StringBuilder(width);
        for (int x = 1; x <= width; x++) result.appendCodePoint(cell(x, y).codePoint());
        return result.toString();
    }

    public synchronized boolean showingError() { return faultRevision == revision; }

    synchronized void stopped(int w, int h, int depth, String message) {
        resize(w, h);
        colors = new ScreenColors(depth);
        foreground = 0xffffff;
        background = message != null && depth > 1 ? 0x0000ff : 0;
        if (message != null && depth == 4) colors.setPalette(11, background);
        fill(clip(1, 1, w, h), ' ');
        if (message == null) return;

        int limit = Math.max(1, w - 2);
        var lines = new java.util.ArrayList<String>();
        var line = new StringBuilder();
        for (int i = 0; i < message.length() && lines.size() < h - 2;) {
            int cp = message.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n' || line.codePointCount(0, line.length()) == limit) {
                int split = cp == '\n' ? -1 : line.lastIndexOf(" ");
                if (split <= 0) split = line.length();
                lines.add(line.substring(0, split));
                line.delete(0, Math.min(split + 1, line.length()));
            }
            if (cp != '\n') line.appendCodePoint(Character.isISOControl(cp) ? ' ' : cp);
        }
        if (!line.isEmpty() && lines.size() < h - 2) lines.add(line.toString());
        int row = Math.max(3, (h - lines.size()) / 2 + 1);
        String title = "Unrecoverable Error";
        set(Math.max(1, (w - title.length()) / 2 + 1), row - 2, title, false);
        int longest = lines.stream().mapToInt(s -> s.codePointCount(0, s.length())).max().orElse(0);
        for (var text : lines) set(1 + (w - longest) / 2, row++, text, false);
        faultRevision = revision;
    }

    private int index(int x, int y) { return (y - 1) * width + x - 1; }
    private boolean inside(long x, long y) { return x >= 1 && x <= width && y >= 1 && y <= height; }

    int setDepth(int depth) {
        int previous = depth();
        if (depth == previous) return previous;
        var next = new ScreenColors(depth);
        for (int i = 0; i < cells.length; i++) {
            var old = cells[i];
            cells[i] = new Cell(old.codePoint, next.encode(colors.rgb(old.foreground)),
                    next.encode(colors.rgb(old.background)));
        }
        foreground = colors.rgb(foreground);
        background = colors.rgb(background);
        colors = next;
        changed();
        return previous;
    }

    int setPalette(int index, int rgb) {
        int previous = colors.setPalette(index, rgb);
        changed();
        return previous;
    }

    private Cell paint(int codePoint) {
        return new Cell(codePoint, colors.encode(foreground), colors.encode(background));
    }

    boolean viewport(int w, int h) {
        if (w < 1 || h < 1 || w > width || h > height) throw new IllegalArgumentException("unsupported viewport size");
        if (w == viewportWidth && h == viewportHeight) return false;
        viewportWidth = w;
        viewportHeight = h;
        changed();
        return true;
    }

    boolean resize(int w, int h) {
        if (w < 1 || h < 1 || w > maxWidth || h > (maxDepth == 24 ? maxHeight : Math.max(maxWidth, maxHeight))
                || (long) w * h > (long) maxWidth * maxHeight) throw new IllegalArgumentException("invalid resolution");
        if (w == width && h == height) return viewport(w, h);
        var next = new Cell[w * h];
        Arrays.fill(next, paint(' '));
        for (int y = 0; y < Math.min(height, h); y++) {
            System.arraycopy(cells, y * width, next, y * w, Math.min(w, width));
        }
        width = w;
        height = h;
        cells = next;
        changed();
        viewport(w, h);
        return true;
    }

    void set(long x, long y, String text, boolean vertical) {
        changed();
        int fg = colors.encode(foreground);
        int bg = colors.encode(background);
        for (int i = 0; i < text.length() && x <= width && y <= height;) {
            int cp = text.codePointAt(i);
            if (inside(x, y)) cells[index((int) x, (int) y)] = new Cell(cp, fg, bg);
            i += Character.charCount(cp);
            if (vertical) y++;
            else x++;
        }
    }

    record Area(long left, long top, long right, long bottom, long requestedCells) {
        boolean empty() { return right < left || bottom < top; }
    }

    Area clip(int x, int y, int w, int h) {
        return clip(this, x, y, w, h, 0, 0);
    }

    Area clip(TextScreen source, int x, int y, int w, int h, long dx, long dy) {
        return new Area(Math.max(Math.max(1, x), 1 - dx), Math.max(Math.max(1, y), 1 - dy),
                Math.min(Math.min(source.width, (long) x + w - 1), width - dx),
                Math.min(Math.min(source.height, (long) y + h - 1), height - dy),
                (long) Math.max(0, w) * Math.max(0, h));
    }

    void fill(Area area, int codePoint) {
        changed();
        var cell = paint(codePoint);
        for (long row = area.top; row <= area.bottom; row++) {
            Arrays.fill(cells, index((int) area.left, (int) row), index((int) area.right, (int) row) + 1, cell);
        }
    }

    void copy(TextScreen source, Area area, long dx, long dy) {
        // Walk against the direction of travel so overlapping cells retain their original contents.
        for (long row = area.top; row <= area.bottom; row++) {
            long sy = dy > 0 ? area.bottom - row + area.top : row;
            for (long col = area.left; col <= area.right; col++) {
                long sx = dx > 0 ? area.right - col + area.left : col;
                var cell = source.cells[source.index((int) sx, (int) sy)];
                // Equal-depth copies carry palette indices, even when the palettes differ.
                if (source.depth() != depth()) {
                    cell = new Cell(cell.codePoint, colors.encode(source.colors.rgb(cell.foreground)),
                            colors.encode(source.colors.rgb(cell.background)));
                }
                cells[index((int) (sx + dx), (int) (sy + dy))] = cell;
            }
        }
        changed();
    }

    public synchronized void write(java.io.DataOutputStream out) throws java.io.IOException {
        if (precise || inverted) {
            out.writeInt(-2);
            out.writeBoolean(precise);
            out.writeBoolean(inverted);
        }
        // Older images start with a positive width and always show the whole screen.
        if (viewportWidth != width || viewportHeight != height) {
            out.writeInt(-1);
            out.writeInt(viewportWidth);
            out.writeInt(viewportHeight);
        }
        out.writeInt(width);
        out.writeInt(height);
        out.writeInt(depth());
        // Older readers see both 1 and 2 as an enabled switch.
        out.writeByte(!on ? 0 : powered ? 1 : 2);
        if (depth() == 4 || depth() == 8) for (int i = 0; i < 16; i++) out.writeInt(colors.palette(i));
        out.writeInt(foreground);
        out.writeInt(background);
        for (Cell cell : cells) {
            out.writeInt(cell.codePoint);
            out.writeInt(cell.foreground);
            out.writeInt(cell.background);
        }
    }

    private int readColor(java.io.DataInputStream in) throws java.io.IOException {
        int value = in.readInt();
        return colors.checked(value < 0 ? ~value : value, value < 0);
    }

    public synchronized void read(java.io.DataInputStream in) throws java.io.IOException {
        int w = in.readInt();
        precise = w == -2 && in.readBoolean();
        inverted = w == -2 && in.readBoolean();
        if (w == -2) w = in.readInt();
        if (w == -1) {
            int vw = in.readInt();
            int vh = in.readInt();
            readCells(in, in.readInt(), in.readInt(), vw, vh);
        } else {
            int h = in.readInt();
            readCells(in, w, h, w, h);
        }
    }

    static TextScreen readPage(java.io.DataInputStream in, int remaining, int depth) throws java.io.IOException {
        int w = in.readInt();
        int h = in.readInt();
        if (w < 1 || h < 1 || (long) w * h > remaining) throw new java.io.IOException("Invalid video RAM size");
        var page = new TextScreen(w, h, depth);
        page.readCells(in, w, h, w, h);
        return page;
    }

    private void readCells(java.io.DataInputStream in, int w, int h, int vw, int vh) throws java.io.IOException {
        try {
            int depth = in.readInt();
            if (depth > maxDepth) throw new java.io.IOException("Invalid screen depth");
            int state = in.readUnsignedByte();
            if (state > 2) throw new java.io.IOException("Invalid saved display power state");
            resize(w, h);
            viewport(vw, vh);
            colors = new ScreenColors(depth);
            on = state != 0;
            powered = state != 2;
            changed();
            if (depth == 4 || depth == 8) for (int i = 0; i < 16; i++) colors.setPalette(i, in.readInt());
            foreground = readColor(in);
            background = readColor(in);
            for (int i = 0; i < cells.length; i++) {
                int code = in.readInt();
                if (!Character.isValidCodePoint(code)) throw new java.io.IOException("Invalid screen cell");
                cells[i] = new Cell(code, readColor(in), readColor(in));
            }
        } catch (IllegalArgumentException e) {
            throw new java.io.IOException("Invalid saved display", e);
        }
    }
}
