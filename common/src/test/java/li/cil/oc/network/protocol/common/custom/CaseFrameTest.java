package li.cil.oc.network.protocol.common.custom;

import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CaseFrameTest {
    @Test void maximumDisplayFitsAndDamagedFramesAreIgnored() {
        var screen = new TextScreen(DisplayTier.THREE);
        var frame = CaseFrame.encode(screen);
        assertTrue(frame.length <= 97000);
        var copy = CaseFrame.decode(frame);
        assertNotNull(copy);
        assertEquals(160, copy.viewportWidth());
        assertEquals(screen.cell(160, 50), copy.cell(160, 50));
        assertNull(CaseFrame.decode(Arrays.copyOf(frame, 15)));
        assertNull(CaseFrame.decode(frame, DisplayTier.ONE));
        assertNull(CaseFrame.decode(Arrays.copyOf(frame, frame.length + 1)));
    }

    @Test void poweredDownCaseCarriesOnlyBoundedDiagnostics() {
        var frame = new CaseFrame(2, "a".repeat(400));
        assertEquals("a".repeat(160), frame.error());
        assertEquals(2, frame.menu());
        assertEquals(0, CaseFrame.encode(null).length);
        assertNull(CaseFrame.decode(new byte[0]));
    }
}
