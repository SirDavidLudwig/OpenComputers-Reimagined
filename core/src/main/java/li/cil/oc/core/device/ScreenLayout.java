package li.cil.oc.core.device;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;

/** One panel's offset from the bottom left of its rectangular display. */
public record ScreenLayout(int x, int y, int width, int height) {
    public static final ScreenLayout SINGLE = new ScreenLayout(0, 0, 1, 1);
    public record Point(int x, int y) {}

    public ScreenLayout {
        if (x < 0 || x >= width || y < 0 || y >= height || width > 8 || height > 6)
            throw new IllegalArgumentException("Invalid screen layout");
    }

    /** Blocks per character, using the original 2.25 pixel bezel and 1:2 glyphs. */
    public double scale(int columns, int rows) {
        return Math.min((width - 4.5 / 16) / columns, (height - 4.5 / 16) / (2.0 * rows));
    }

    public boolean origin() { return x == 0 && y == 0; }

    private boolean intact(Point point, Map<Point, ScreenLayout> panels) {
        if (equals(SINGLE)) return true;
        for (int dx = 0; dx < width; dx++) {
            for (int dy = 0; dy < height; dy++) {
                var other = panels.get(new Point(point.x - x + dx, point.y - y + dy));
                if (other == null || other.x != dx || other.y != dy
                        || other.width != width || other.height != height) return false;
            }
        }
        return true;
    }

    public static void merge(SequencedMap<Point, ScreenLayout> panels) {
        merge(panels, List.of());
    }

    /** Restore intact groups first, then let each placement join its already assembled neighbors. */
    public static void merge(SequencedMap<Point, ScreenLayout> panels, List<Point> placements) {
        panels.replaceAll((point, tile) -> tile.intact(point, panels) ? tile : SINGLE);
        var pending = new LinkedHashSet<>(panels.keySet());
        var additions = placements.iterator();
        while (!pending.isEmpty() || additions.hasNext()) {
            if (pending.isEmpty()) {
                var next = additions.next();
                if (panels.putIfAbsent(next, SINGLE) != null)
                    throw new IllegalArgumentException("Duplicate panel");
                pending.add(next);
            }
            var point = pending.getFirst();
            var tile = panels.get(point);
            int left = point.x - tile.x, bottom = point.y - tile.y;
            int w = tile.width, h = tile.height;
            // Original priority is up, down, right, left. Only whole edges can join.
            while (true) {
                var up = panels.get(new Point(left, bottom + h));
                var down = panels.get(new Point(left, bottom - 1));
                var right = panels.get(new Point(left + w, bottom));
                var leftward = panels.get(new Point(left - 1, bottom));
                if (up != null && up.x == 0 && up.width == w && h + up.height <= 6) {
                    h += up.height;
                } else if (down != null && down.x == 0 && down.width == w && h + down.height <= 6) {
                    bottom -= down.height;
                    h += down.height;
                } else if (right != null && right.y == 0 && right.height == h && w + right.width <= 8) {
                    w += right.width;
                } else if (leftward != null && leftward.y == 0 && leftward.height == h && w + leftward.width <= 8) {
                    left -= leftward.width;
                    w += leftward.width;
                } else break;
            }
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    var member = new Point(left + x, bottom + y);
                    pending.remove(member);
                    panels.put(member, new ScreenLayout(x, y, w, h));
                }
            }
        }
    }
}
