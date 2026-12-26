package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.util.Arrays;
import java.util.Map;

/** One-based screen coordinates. Each Unicode code point occupies one cell. */
public final class TextScreen {
    public record Cell(int codePoint, int foreground, int background) {}

    public static final ComponentType<TextScreen> TYPE = new ComponentType<>("screen", Map.of(
            "getAspectRatio", new Callback<>("Single panel", (s,c,a) -> new Object[]{1, 1}),
            "getKeyboards", new Callback<>("No attached keyboards", (s,c,a) -> new Object[]{java.util.List.of()}),
            "isOn", new Callback<>("Power state", (s,c,a) -> new Object[]{s.on}),
            "turnOn", new Callback<>("Enable display", (s,c,a) -> new Object[]{s.power(true)}),
            "turnOff", new Callback<>("Disable display", (s,c,a) -> new Object[]{s.power(false)})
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
    boolean dirty = true;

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

    public int width() { return width; }
    public int depth() { return colors.depth; }
    public int height() { return height; }
    public int viewportWidth() { return viewportWidth; }
    public int viewportHeight() { return viewportHeight; }
    public boolean isOn() { return on; }

    private boolean power(boolean value) {
        boolean changed = value != on;
        on = value;
        return changed;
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
        dirty = true;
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
        viewport(w, h);
        return true;
    }

    void set(long x, long y, String text, boolean vertical) {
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

    void fill(int x, int y, int w, int h, String text) {
        if (text.codePointCount(0, text.length()) != 1) throw new IllegalArgumentException("expected one character");
        var cell = paint(text.codePointAt(0));
        for (int row = Math.max(1, y); row <= height && row < (long) y + h; row++) {
            for (int col = Math.max(1, x); col <= width && col < (long) x + w; col++) {
                cells[index(col, row)] = cell;
            }
        }
    }

    boolean copy(TextScreen source, int x, int y, int w, int h, long dx, long dy) {
        long left = Math.max(Math.max(1, x), 1 - dx);
        long top = Math.max(Math.max(1, y), 1 - dy);
        long right = Math.min(Math.min(source.width, (long) x + w - 1), width - dx);
        long bottom = Math.min(Math.min(source.height, (long) y + h - 1), height - dy);
        if (right < left || bottom < top) return false;
        // Walk against the direction of travel so overlapping cells retain their original contents.
        for (long row = top; row <= bottom; row++) {
            long sy = dy > 0 ? bottom - row + top : row;
            for (long col = left; col <= right; col++) {
                long sx = dx > 0 ? right - col + left : col;
                var cell = source.cells[source.index((int) sx, (int) sy)];
                // Equal-depth copies carry palette indices, even when the palettes differ.
                if (source.depth() != depth()) {
                    cell = new Cell(cell.codePoint, colors.encode(source.colors.rgb(cell.foreground)),
                            colors.encode(source.colors.rgb(cell.background)));
                }
                cells[index((int) (sx + dx), (int) (sy + dy))] = cell;
            }
        }
        dirty = true;
        return true;
    }

    public void write(java.io.DataOutputStream out) throws java.io.IOException {
        // Older images start with a positive width and always show the whole screen.
        if (viewportWidth != width || viewportHeight != height) {
            out.writeInt(-1);
            out.writeInt(viewportWidth);
            out.writeInt(viewportHeight);
        }
        out.writeInt(width);
        out.writeInt(height);
        out.writeInt(depth());
        out.writeBoolean(on);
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

    public void read(java.io.DataInputStream in) throws java.io.IOException {
        try {
            int w = in.readInt();
            if (w == -1) {
                int vw = in.readInt();
                int vh = in.readInt();
                resize(in.readInt(), in.readInt());
                viewport(vw, vh);
            } else resize(w, in.readInt());
            readCells(in);
        } catch (IllegalArgumentException e) {
            throw new java.io.IOException("Invalid saved display", e);
        }
    }

    static TextScreen readPage(java.io.DataInputStream in, int remaining, int depth) throws java.io.IOException {
        int w = in.readInt();
        int h = in.readInt();
        if (w < 1 || h < 1 || (long) w * h > remaining) throw new java.io.IOException("Invalid video RAM size");
        var page = new TextScreen(w, h, depth);
        page.readCells(in);
        return page;
    }

    private void readCells(java.io.DataInputStream in) throws java.io.IOException {
        try {
            int depth = in.readInt();
            if (depth > maxDepth) throw new java.io.IOException("Invalid screen depth");
            colors = new ScreenColors(depth);
            on = in.readBoolean();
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
