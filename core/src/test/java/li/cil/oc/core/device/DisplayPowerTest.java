package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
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

    private Object[] call(String name, Object... args) throws Exception {
        return gpu.invoke(name, caller, args);
    }

    private void draw(double expected, String method, Object... args) throws Exception {
        double before = spent;
        assertArrayEquals(new Object[]{true}, call(method, args));
        assertEquals(expected, spent - before, 1e-12, method);
    }

    @Test
    void chargesOnlyCellsAddressedOnTheScreenAfterClipping() throws Exception {
        draw(2.0 * 2 / 800, "set", 0, 1, "X😀Z");
        draw(2.0 / 800, "set", 1, 25, "XY", true);
        draw(6.0 / 800, "fill", 78, 24, Integer.MAX_VALUE, Integer.MAX_VALUE, "X");
        draw(0.1 * 4 / 800, "fill", 0, 0, 3, 3, " ");
        draw(0.25 * 2 / 800, "copy", 0, 1, Integer.MAX_VALUE, 2, 79, 0);
        draw(0, "copy", 1, 1, -1, 2, 0, 0);
        draw(0, "fill", Integer.MIN_VALUE, 1, Integer.MAX_VALUE, 2, "X");
        draw(0, "set", 0, 1, "X", true);
        assertThrows(IllegalArgumentException.class, () -> call("fill", 1, 1, 1, 1, "XY"));
        assertEquals((6 + 6 + 0.4 + 0.5) / 800, spent, 1e-12);
    }

    @Test
    void failedDrawsLeaveContentsAndUploadBudgetUntouched() throws Exception {
        call("set", 1, 1, "XY");
        powered = false;
        var denied = new Object[]{null, "not enough energy"};
        assertArrayEquals(denied, call("set", 1, 1, "Z"));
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
        draw(0.25 * 2 / 15 / 800, "bitblt", 0, 79, 25, 80, 25);
        assertEquals("BB", screen.line(25).substring(78));
        assertEquals(0.001, gpu.device().directCost("bitblt", new Arguments(), 0));
    }

    private void tick(double expected) {
        double before = spent;
        assertInstanceOf(Component.PowerConsumer.class, screen).updatePower(caller);
        assertEquals(expected, spent - before, 1e-12);
    }

    @Test
    void litFractionTracksViewportPaletteAndBlitsAtThePhysicalTier() throws Exception {
        tick(0);
        call("setViewport", 4, 1);
        call("setForeground", 0);
        call("setBackground", 0, true);
        call("set", 1, 1, " █X");
        call("set", 5, 1, "X");
        tick(0.125 * 2 / 4);
        tick(0.125 * 2 / 4);
        call("setPaletteColor", 0, 0);
        tick(0);
        call("allocateBuffer", 1, 1);
        call("setActiveBuffer", 1);
        call("set", 1, 1, "X");
        call("setActiveBuffer", 0);
        call("setPaletteColor", 0, 0xffffff);
        tick(0.125 * 2 / 4);
        call("bitblt", 0, 4, 1, 1, 1, 1);
        tick(0.125 * 3 / 4);
        call("setViewport", 5, 1);
        tick(0.125 * 4 / 5);
    }

    @Test
    void costFollowsChangesToVisibleCellsEvenWhenDrivenByALowerTierCard() throws Exception {
        var card = new Component<>(GraphicsCard.TYPE, new GraphicsCard(DisplayTier.ONE));
        card.invoke("bind", caller, id.toString());
        card.invoke("setResolution", caller, 2, 1);
        tick(0);
        card.invoke("set", caller, 1, 1, "X");
        tick(0.125 / 2);
        card.invoke("copy", caller, 1, 1, 1, 1, 1, 0);
        tick(0.125);
        card.invoke("fill", caller, 1, 1, 2, 1, " ");
        tick(0);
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
        tick(0);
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
        tick(0.125);
        powered = false;
        tick(0);
        assertFalse(screen.isOn());
        assertEquals(true, monitor.invoke("isOn", caller)[0], "The guest switch remains on during an outage");
        assertEquals('X', screen.cell(1, 1).codePoint());
        powered = true;
        tick(0.125);
        assertTrue(screen.isOn());
        monitor.invoke("turnOff", caller);
        tick(0);
        assertFalse(screen.isOn());
        var image = savedScreen();
        monitor.invoke("turnOn", caller);
        call("fill", 1, 1, 1, 1, " ");
        tick(0);
        restore(image);
        tick(0);
        assertFalse(screen.isOn());
        monitor.invoke("turnOn", caller);
        tick(0.125);
        assertTrue(screen.isOn());
    }
}
