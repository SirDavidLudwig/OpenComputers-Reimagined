package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.runtime.EnergyBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DisplayPowerTest {
    private final UUID id = UUID.randomUUID();
    private final TextScreen screen = new TextScreen(DisplayTier.TWO);
    private final Component<TextScreen> monitor = new Component<>(TextScreen.TYPE, screen);
    private final Component<GraphicsCard> gpu = new Component<>(GraphicsCard.TYPE, new GraphicsCard(DisplayTier.TWO));
    private double spent;
    private boolean powered = true;
    private final CallContext caller = new CallContext() {
        public Object device(UUID address) { return id.equals(address) ? screen : null; }
        public boolean signal(String name, Object... args) { return false; }

        @Override
        public boolean consumeEnergy(double amount) {
            assertTrue(Double.isFinite(amount) && amount > 0);
            if (!powered) return false;
            spent += amount;
            return true;
        }
    };

    @BeforeEach
    void bind() throws Exception {
        assertEquals(true, call("bind", id.toString())[0]);
    }

    @Test void restoredBindingWaitsForItsOwnScreenWithoutGrantingAccess() throws Exception {
        var card = gpu.device();
        var hidden = UUID.randomUUID();
        card.restoreBinding(hidden);
        assertNull(call("getScreen")[0]);
        assertNull(call("set", 1, 1, "hidden")[0]);
        assertEquals(hidden, card.binding());
        card.restoreBinding(id);
        assertEquals(id.toString(), call("getScreen")[0]);
        assertEquals(true, call("set", 1, 1, "visible")[0]);
        assertTrue(screen.line(1).startsWith("visible"));
    }

    @Test void aScreenCopyCannotMixTwoIncarnationsOfAReloadedPanel() throws Exception {
        call("set", 1, 1, "A");
        var reloading = new CallContext() {
            int lookups;
            public Object device(UUID address) {
                return lookups++ == 0 ? screen : new TextScreen(DisplayTier.TWO);
            }
            public boolean signal(String name, Object... args) { return false; }
        };
        assertEquals(true, gpu.invoke("bitblt", reloading, 0, 2, 1, 1, 1, 0, 1, 1)[0]);
        assertEquals("AA", screen.line(1).strip());
    }

    @Test void sharingAPanelSerializesDrawingAndTheEnergyDecisionWithFrameSnapshots() throws Exception {
        var worker = new CallContext() {
            public Object device(UUID address) { return screen; }
            public boolean signal(String name, Object... args) { return false; }
            public boolean consumeEnergy(double amount) {
                assertTrue(Thread.holdsLock(screen), "A second GPU could resize the screen during a draw");
                return true;
            }
        };
        gpu.invoke("set", worker, 1, 1, "shared");
        assertEquals("shared", screen.line(1).strip());
    }

    private Object[] call(String name, Object... args) throws Exception {
        return gpu.invoke(name, caller, args);
    }

    private void draw(double expected, String method, Object... args) throws Exception {
        double before = spent;
        assertArrayEquals(new Object[]{true}, call(method, args));
        assertEquals(expected, spent - before, 1e-12, method);
    }

    @Test
    void billsTheRequestedCodePointsAndAreaEvenWhenTheDrawIsClipped() throws Exception {
        draw(2.0 * 3 / 800, "set", 0, 1, "X😀Z");
        assertEquals("😀Z", screen.line(1).substring(0, 3));
        draw(2.0 * 2 / 800, "set", 1, 25, "XY", true);
        assertEquals('X', screen.cell(1, 25).codePoint());
        draw(4.0 * 3 / 800, "fill", 78, 24, 4, 3, "X");
        assertEquals(" XXX", screen.line(25).substring(76));
        draw(0.1 * 9 / 800, "fill", 0, 0, 3, 3, " ");
        draw(0.25 * 6 / 800, "copy", 0, 1, 3, 2, 79, 0);
        draw(0, "copy", 1, 1, -1, 2, 0, 0);
        draw(0, "fill", 1, 1, -1, -2, "X");
        draw(0, "bitblt", 0, 1, 1, -1, 2);
        draw(2.0 / 800, "set", 0, 1, "X", true);
        assertThrows(IllegalArgumentException.class, () -> call("fill", 1, 1, 1, 1, "XY"));
        assertEquals((6 + 4 + 12 + 0.9 + 1.5 + 2) / 800, spent, 1e-12);
    }

    @Test
    void oversizedRequestsCannotOverflowIntoFreeOrNegativeCharges() throws Exception {
        int max = Integer.MAX_VALUE;
        draw(1.0 * max * max / 800, "fill", 78, 24, max, max, "X");
        assertEquals(" XXX", screen.line(25).substring(76));
        spent = 0;
        draw(0.25 * max * 2 / 800, "copy", 0, 1, max, 2, 79, 0);
        spent = 0;
        draw(1.0 * max * 2 / 800, "fill", Integer.MIN_VALUE, 1, max, 2, "X");
        assertTrue(screen.line(1).isBlank());
    }

    @Test
    void failedDrawsLeaveContentsAndUploadBudgetUntouched() throws Exception {
        call("set", 1, 1, "XY");
        powered = false;
        var denied = new Object[]{null, "not enough energy"};
        assertArrayEquals(denied, call("set", 1, 1, "Z"));
        assertArrayEquals(denied, call("set", 81, 1, "Z"));
        assertArrayEquals(denied, call("fill", 1, 1, 2, 1, " "));
        assertArrayEquals(denied, call("copy", 1, 1, 1, 1, 1, 0));
        call("allocateBuffer", 40, 25);
        call("setActiveBuffer", 1);
        draw(0, "fill", 1, 1, 2, 1, "A");
        draw(0, "set", 1, 1, "B");
        draw(0, "copy", 1, 1, 1, 1, 1, 0);
        draw(0, "bitblt", 1, 1, 2, 2, 1, 0);
        assertArrayEquals(denied, call("bitblt"));
        assertEquals("XY", screen.line(1).substring(0, 2));
        assertEquals(0.5, gpu.device().directCost("bitblt", new Arguments(), 0));
        powered = true;
        draw(0.25 * 80 * 25 / 15 / 800, "bitblt", 0, 79, 25, 80, 25);
        draw(0.25 * 80 * 25 / 15 / 800, "bitblt");
        assertEquals("BB", screen.line(25).substring(78));
        assertEquals(0.001, gpu.device().directCost("bitblt", new Arguments(), 0));
    }

    @Test void mergedPanelsShareOneResolutionAndBillTheirFullArea() throws Exception {
        call("setViewport", 2, 1);
        call("set", 1, 1, "X");
        sample(1.25 / 2);
        screen.layout(new ScreenLayout(0, 0, 3, 2));
        assertArrayEquals(new Object[]{3, 2}, monitor.invoke("getAspectRatio", caller));
        assertEquals(80, screen.width());
        assertEquals(2, screen.viewportWidth());
        sample(1.25 * 6 / 2);
        screen.togglePower(caller);
        sample(0);
        screen.togglePower(caller);
        sample(1.25 * 6 / 2);
        screen.layout(new ScreenLayout(1, 0, 3, 2));
        assertTrue(screen.line(1).isBlank());
        assertArrayEquals(new Object[]{1, 1}, monitor.invoke("getAspectRatio", caller));
        screen.layout(ScreenLayout.SINGLE);
        sample(0);
        call("set", 1, 1, "X");
        sample(1.25 / 2);
    }

    @Test void touchUsesTheWholeGlassAndCurrentViewport() throws Exception {
        screen.layout(new ScreenLayout(0, 0, 2, 1));
        assertArrayEquals(new Object[]{41, 13}, screen.touch(1, 0.5));
        assertNull(screen.touch(0.15, 0.5)); // black bar beside the centered image
        assertNull(screen.touch(1, 0.1));
        assertNull(screen.touch(Double.NaN, 0));
        assertArrayEquals(new Object[]{null, "unsupported operation"}, monitor.invoke("setPrecise", caller, true));
        call("setViewport", 40, 20);
        assertArrayEquals(new Object[]{21, 11}, screen.touch(1, 0.5));
        assertNull(new TextScreen(DisplayTier.ONE).touch(0.5, 0.5));
        var high = new TextScreen(DisplayTier.THREE);
        var panel = new Component<>(TextScreen.TYPE, high);
        assertEquals(false, panel.invoke("setPrecise", caller, true)[0]);
        assertEquals(false, panel.invoke("setTouchModeInverted", caller, true)[0]);
        var saved = new ByteArrayOutputStream();
        high.write(new DataOutputStream(saved));
        var copy = new TextScreen(DisplayTier.THREE);
        copy.read(new DataInputStream(new ByteArrayInputStream(saved.toByteArray())));
        var restored = new Component<>(TextScreen.TYPE, copy);
        assertEquals(true, restored.invoke("isPrecise", caller)[0]);
        assertEquals(true, restored.invoke("isTouchModeInverted", caller)[0]);
        assertArrayEquals(new Object[]{80.0, 25.0}, copy.touch(0.5, 0.5));
    }

    private void sample(double expected) {
        double before = spent;
        assertInstanceOf(Component.PowerConsumer.class, screen).updatePower(caller);
        assertEquals(expected, spent - before, 1e-12);
    }

    @Test
    void litFractionTracksViewportPaletteAndBlitsAtThePhysicalTier() throws Exception {
        sample(0);
        call("setViewport", 4, 1);
        call("setForeground", 0);
        call("setBackground", 0, true);
        call("set", 1, 1, " █X");
        call("set", 5, 1, "X");
        sample(1.25 * 2 / 4);
        sample(1.25 * 2 / 4);
        call("setPaletteColor", 0, 0);
        sample(0);
        call("allocateBuffer", 1, 1);
        call("setActiveBuffer", 1);
        call("set", 1, 1, "X");
        call("setActiveBuffer", 0);
        call("setPaletteColor", 0, 0xffffff);
        sample(1.25 * 2 / 4);
        call("bitblt", 0, 4, 1, 1, 1, 1);
        sample(1.25 * 3 / 4);
        call("setViewport", 5, 1);
        sample(1.25 * 4 / 5);
    }

    @Test
    void costFollowsChangesToVisibleCellsEvenWhenDrivenByALowerTierCard() throws Exception {
        var card = new Component<>(GraphicsCard.TYPE, new GraphicsCard(DisplayTier.ONE));
        card.invoke("bind", caller, id.toString());
        card.invoke("setResolution", caller, 2, 1);
        sample(0);
        card.invoke("set", caller, 1, 1, "X");
        sample(1.25 / 2);
        card.invoke("copy", caller, 1, 1, 1, 1, 1, 0);
        sample(1.25);
        card.invoke("fill", caller, 1, 1, 2, 1, " ");
        sample(0);
    }

    @Test
    void switchingOnSpendsOneFullTenTickIntervalEvenForABlankDisplay() throws Exception {
        double[] expected = {0.5, 1.25, 5};
        for (var tier : DisplayTier.values()) {
            var display = new Component<>(TextScreen.TYPE, new TextScreen(tier));
            spent = 0;
            assertEquals(false, display.invoke("turnOn", caller)[0]);
            assertEquals(true, display.invoke("turnOff", caller)[0]);
            assertEquals(0, spent);
            assertEquals(true, display.invoke("turnOn", caller)[0]);
            assertEquals(expected[tier.ordinal()], spent);
            assertTrue(display.device().isOn());
            assertEquals(false, display.invoke("turnOn", caller)[0]);
            display.device().updatePower(caller);
            assertEquals(expected[tier.ordinal()], spent);
        }
    }

    @Test
    void lowPowerTurnOnDrainsTheReserveButSubsequentSamplesAreAllOrNothing() throws Exception {
        var battery = new EnergyBuffer();
        battery.configure(2, 0.75, false);
        var finite = new CallContext() {
            public boolean signal(String name, Object... args) { return false; }
            public double energy() { return battery.stored(); }
            public boolean consumeEnergy(double amount) { return battery.consume(amount); }
        };
        call("setResolution", 1, 1);
        call("set", 1, 1, "X");
        monitor.invoke("turnOff", finite);
        monitor.invoke("turnOn", finite);
        assertEquals(0, battery.stored());
        assertFalse(screen.isOn());
        assertEquals(true, monitor.invoke("isOn", finite)[0]);
        battery.charge(1);
        screen.updatePower(finite);
        assertEquals(1, battery.stored());
        assertFalse(screen.isOn());
        battery.charge(0.25);
        screen.updatePower(finite);
        assertEquals(0, battery.stored());
        assertTrue(screen.isOn());
        assertEquals('X', screen.cell(1, 1).codePoint());
    }

    private byte[] savedScreen() throws Exception {
        var image = new ByteArrayOutputStream();
        screen.write(new DataOutputStream(image));
        return image.toByteArray();
    }

    private void restore(byte[] image) throws java.io.IOException {
        screen.read(new DataInputStream(new ByteArrayInputStream(image)));
    }

    @Test
    void savedDisplayRetainsBlackoutUntilItsFirstPoweredTick() throws Exception {
        call("set", 1, 1, "X");
        var lit = savedScreen();
        powered = false;
        sample(0);
        var outage = savedScreen();
        restore(lit);
        assertTrue(screen.isOn());
        restore(outage);
        assertFalse(screen.isOn());
        assertEquals(true, monitor.invoke("isOn", caller)[0]);
        screen.updatePower((event, args) -> false);
        assertTrue(screen.isOn());
        assertEquals('X', screen.cell(1, 1).codePoint());
    }

    @Test
    void rejectsAnUnknownSavedDisplayStateBeforeChangingTheScreen() throws Exception {
        var invalid = savedScreen();
        invalid[3 * Integer.BYTES] = 3; // Power follows width, height and depth in uncropped images.
        call("setResolution", 5, 2);
        call("setViewport", 2, 1);
        call("setPaletteColor", 0, 0x123456);
        call("set", 1, 1, "X");
        var before = savedScreen();
        assertThrows(java.io.IOException.class, () -> restore(invalid));
        assertArrayEquals(before, savedScreen());
    }

    @Test
    void outagesPreserveScreenContentsAndDoNotOverrideExplicitPowerOff() throws Exception {
        call("setResolution", 1, 1);
        call("set", 1, 1, "X");
        sample(1.25);
        powered = false;
        sample(0);
        assertFalse(screen.isOn());
        assertEquals(true, monitor.invoke("isOn", caller)[0], "The guest switch remains on during an outage");
        assertEquals('X', screen.cell(1, 1).codePoint());
        powered = true;
        sample(1.25);
        assertTrue(screen.isOn());
        monitor.invoke("turnOff", caller);
        sample(0);
        assertFalse(screen.isOn());
        var image = savedScreen();
        monitor.invoke("turnOn", caller);
        call("fill", 1, 1, 1, 1, " ");
        sample(0);
        restore(image);
        sample(0);
        assertFalse(screen.isOn());
        monitor.invoke("turnOn", caller);
        sample(1.25);
        assertTrue(screen.isOn());
    }
}
