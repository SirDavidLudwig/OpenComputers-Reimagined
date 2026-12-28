package li.cil.oc.core.device;

import li.cil.oc.core.device.ScreenLayout.Point;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

class ScreenLayoutTest {
    private final LinkedHashMap<Point, ScreenLayout> panels = new LinkedHashMap<>();

    private void add(int x, int y) {
        panels.put(new Point(x, y), ScreenLayout.SINGLE);
    }

    @Test void wholeEdgesOnlyWithVerticalPriorityAndExistingGroupsKept() {
        add(0, 0);
        add(1, 0);
        add(0, 1);
        ScreenLayout.merge(panels);
        assertEquals(new ScreenLayout(0, 1, 1, 2), panels.get(new Point(0, 1)));
        assertEquals(ScreenLayout.SINGLE, panels.get(new Point(1, 0)));
        add(1, 1);
        ScreenLayout.merge(panels);
        assertEquals(new ScreenLayout(1, 1, 2, 2), panels.get(new Point(1, 1)));
        add(-1, 0);
        add(-1, 2);
        ScreenLayout.merge(panels);
        assertEquals(ScreenLayout.SINGLE, panels.get(new Point(-1, 0)));
        assertEquals(ScreenLayout.SINGLE, panels.get(new Point(-1, 2)));
        add(-1, 1);
        ScreenLayout.merge(panels);
        assertEquals(new ScreenLayout(0, 2, 1, 3), panels.get(new Point(-1, 2)));
        assertEquals(new ScreenLayout(0, 0, 2, 2), panels.get(new Point(0, 0)));
    }

    @Test void limitsAndNegativeAxes() {
        for (int x = 0; x >= -8; x--)
            for (int y = 0; y >= -6; y--) add(x, y);
        ScreenLayout.merge(panels);
        panels.forEach((point, tile) -> {
            int x = point.x(), y = point.y();
            assertEquals(new ScreenLayout(x == -8 ? 0 : x + 7, y == -6 ? 0 : y + 5,
                    x == -8 ? 1 : 8, y == -6 ? 1 : 6), tile);
        });
        assertThrows(IllegalArgumentException.class, () -> new ScreenLayout(1, 0, 1, 1));
    }

    @Test void brokenRectanglesReleaseTheirMembersWithoutInventingPanels() {
        panels.put(new Point(0, 0), new ScreenLayout(0, 0, 2, 1));
        add(0, 1);
        panels.put(new Point(1, 1), new ScreenLayout(1, 0, 2, 1));
        ScreenLayout.merge(panels);
        assertEquals(3, panels.size());
        assertEquals(new ScreenLayout(0, 0, 1, 2), panels.get(new Point(0, 0)));
        assertEquals(ScreenLayout.SINGLE, panels.get(new Point(1, 1)));
    }

    @Test void placementsJoinInOrderAndCannotReplaceExistingTiles() {
        var corner = new Point(0, 0);
        var side = new Point(1, 0);
        var top = new Point(0, 1);
        ScreenLayout.merge(panels, java.util.List.of(side, corner, top));
        assertEquals(new ScreenLayout(0, 0, 2, 1), panels.get(corner));
        assertEquals(ScreenLayout.SINGLE, panels.get(top));
        assertThrows(IllegalArgumentException.class, () -> ScreenLayout.merge(panels, java.util.List.of(side)));
        assertEquals(new ScreenLayout(1, 0, 2, 1), panels.get(side));
    }
}
