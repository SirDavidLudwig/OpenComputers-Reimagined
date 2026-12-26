package li.cil.oc;

import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CaseFrameTest {
    @Test void maximumDisplayFitsAndDamagedFramesAreIgnored() {
        var screen = new TextScreen(DisplayTier.THREE);
        var frame = CaseFrame.capture(7, "", screen);
        assertEquals(7, frame.menu());
        assertTrue(frame.data().length <= 97000);
        var copy = frame.screen();
        assertNotNull(copy);
        assertEquals(160, copy.viewportWidth());
        assertEquals(screen.cell(160, 50), copy.cell(160, 50));
        assertNull(new CaseFrame(7, "", Arrays.copyOf(frame.data(), 15)).screen());
    }

    @Test void poweredDownCaseCarriesOnlyBoundedDiagnostics() {
        var frame = CaseFrame.capture(2, "a".repeat(400), null);
        assertEquals("a".repeat(160), frame.error());
        assertEquals(0, frame.data().length);
        assertNull(frame.screen());
    }
}
