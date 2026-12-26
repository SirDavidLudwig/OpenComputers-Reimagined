package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static li.cil.oc.core.device.DisplayTier.*;
import static org.junit.jupiter.api.Assertions.*;

class DisplayTierTest {
    private final UUID id = UUID.randomUUID();
    private TextScreen screen;
    private Component<GraphicsCard> gpu;
    private final CallContext caller = new CallContext() {
        public Object device(UUID address) { return id.equals(address) ? screen : null; }
        public boolean signal(String name, Object... args) { return false; }
    };

    private Object[] call(String name, Object... args) throws Exception {
        return gpu.invoke(name, caller, args);
    }

    private void bind(DisplayTier monitor, DisplayTier card) throws Exception {
        screen = new TextScreen(monitor);
        gpu = new Component<>(GraphicsCard.TYPE, new GraphicsCard(card));
        assertEquals(true, call("bind", id.toString())[0]);
    }

    @Test
    void fastQueriesDoNotRemoveTheColorDepthChangeLimit() {
        var methods = GraphicsCard.TYPE.methods();
        assertEquals(Integer.MAX_VALUE, methods.get("getDepth").directLimit());
        assertEquals(16, methods.get("setDepth").directLimit());
    }

    @Test
    void allNinePairsUseTheLowerTierAndRejectUnsupportedModesAtomically() throws Exception {
        for (var monitor : DisplayTier.values()) {
            for (var card : DisplayTier.values()) {
                bind(monitor, card);
                int tier = Math.min(monitor.ordinal(), card.ordinal());
                int w = new int[]{50, 80, 160}[tier];
                int h = new int[]{16, 25, 50}[tier];
                int bits = new int[]{1, 4, 8}[tier];
                assertArrayEquals(new Object[]{w, h}, call("maxResolution"));
                assertEquals(bits, call("maxDepth")[0]);
                assertThrows(IllegalArgumentException.class, () -> call("setResolution", w + 1, h));
                assertThrows(IllegalArgumentException.class, () -> call("setResolution", w, h + 1));
                assertThrows(IllegalArgumentException.class, () -> call("setDepth", bits == 1 ? 4 : bits * 2));
                assertThrows(IllegalArgumentException.class, () -> call("setDepth", 2));
                assertArrayEquals(new Object[]{w, h}, call("getResolution"));
                assertEquals(bits, call("getDepth")[0]);
                assertEquals(bits, screen.depth());
                call("set", w, h, "Z");
                assertEquals('Z', screen.cell(w, h).codePoint());
            }
        }
    }

    @Test
    void preservesCompatibleModesOnlyWhenResetIsDisabled() throws Exception {
        bind(THREE, TWO);
        call("setResolution", 42, 12);
        assertEquals(4, call("setDepth", 1)[0]);
        call("bind", id.toString(), false);
        assertArrayEquals(new Object[]{42, 12}, call("getResolution"));
        assertEquals(1, call("getDepth")[0]);
        call("bind", id.toString());
        assertArrayEquals(new Object[]{80, 25}, call("getResolution"));
        assertEquals(4, call("getDepth")[0]);
        gpu = new Component<>(GraphicsCard.TYPE, new GraphicsCard(ONE));
        call("bind", id.toString(), false);
        assertArrayEquals(new Object[]{50, 16}, call("getResolution"));
        assertEquals(1, call("getDepth")[0]);
    }

    @Test
    void monochromeMapsAnyNonzeroRgbToWhiteAndRejectsPalettes() throws Exception {
        bind(ONE, THREE);
        call("setForeground", 1);
        call("setBackground", 0);
        call("set", 1, 1, "A");
        assertEquals(new TextScreen.Cell('A', 0xffffff, 0), screen.cell(1, 1));
        assertThrows(IllegalArgumentException.class, () -> call("setForeground", 1, true));
        assertThrows(IllegalArgumentException.class, () -> call("getPaletteColor", 0));
        call("setBackground", 0x008000);
        call("setForeground", 0);
        call("fill", 2, 2, 1, 1, "B");
        assertEquals(new TextScreen.Cell('B', 0, 0xffffff), screen.cell(2, 2));
    }

    @Test
    void fourBitCellsKeepPaletteReferencesThroughCopyAndResize() throws Exception {
        bind(THREE, TWO);
        call("setForeground", 0xfe3333);
        call("setBackground", 6, true);
        assertArrayEquals(new Object[]{6, true}, call("getBackground"));
        call("set", 1, 1, "A");
        assertArrayEquals(new Object[]{"A", 0xff3333, 0xff6699, 14, 6}, call("get", 1, 1));
        call("copy", 1, 1, 1, 1, 1, 0);
        call("setResolution", 40, 10);
        assertEquals(0xff3333, call("setPaletteColor", 14, 0x112233)[0]);
        assertEquals(0x112233, screen.cell(2, 1).foreground());
        assertThrows(IllegalArgumentException.class, () -> call("setPaletteColor", 16, 123));
        assertThrows(IllegalArgumentException.class, () -> call("setPaletteColor", 14, -1));
        assertEquals(0x112233, call("getPaletteColor", 14)[0]);
    }

    @Test
    void eightBitUsesTheColorCubeAndSixteenCustomColors() throws Exception {
        bind(THREE, THREE);
        assertEquals(0x0f0f0f, call("getPaletteColor", 0)[0]);
        call("setForeground", 0x00ff01);
        call("setBackground", 0x0f0f0f);
        call("set", 2, 1, "B");
        assertArrayEquals(new Object[]{"B", 0x00ff00, 0x0f0f0f, null, 0}, call("get", 2, 1));
        call("setPaletteColor", 0, 0x123456);
        assertEquals(0x123456, screen.cell(2, 1).background());
        call("setDepth", 1);
        assertEquals(new TextScreen.Cell('B', 0xffffff, 0xffffff), screen.cell(2, 1));
        call("setDepth", 8);
        assertEquals(0x0f0f0f, call("getPaletteColor", 0)[0]);
    }

    @Test
    void aSecondCardCannotGiveAMonochromeCardAccessToTheHighResolutionBuffer() throws Exception {
        bind(THREE, ONE);
        var other = new Component<>(GraphicsCard.TYPE, new GraphicsCard(THREE));
        other.invoke("bind", caller, id.toString());
        assertNull(call("set", 120, 1, "A")[0]);
        assertNull(call("setPaletteColor", 0, 0)[0]);
        assertEquals(' ', screen.cell(120, 1).codePoint());
        assertEquals(0x0f0f0f, other.invoke("getPaletteColor", caller, 0)[0]);
        call("bind", id.toString());
        assertEquals(true, call("set", 1, 1, "B")[0]);
        assertEquals(1, screen.depth());
    }

    @Test
    void vramIsBoundedPerCardAndIndependentOfTheMonitor() throws Exception {
        for (var tier : DisplayTier.values()) {
            gpu = new Component<>(GraphicsCard.TYPE, new GraphicsCard(tier));
            int total = new int[]{800, 4000, 24000}[tier.ordinal()];
            assertEquals(total, call("totalMemory")[0]);
            assertEquals(0, call("getActiveBuffer")[0]);
            assertArrayEquals(new Object[]{null, "no screen"}, call("getBufferSize"));
            assertNull(call("allocateBuffer", 0, 1)[0]);
            assertNull(call("allocateBuffer", 1, -2)[0]);
            assertNull(call("allocateBuffer", Integer.MAX_VALUE, Integer.MAX_VALUE)[0]);
            assertEquals(total, call("freeMemory")[0]);
            for (int i=1; i<=tier.ordinal()+1; i++) assertEquals(i, call("allocateBuffer")[0]);
            assertEquals(0, call("freeMemory")[0]);
            assertArrayEquals(new Object[]{null, "not enough video memory"}, call("allocateBuffer",1,1));
            assertEquals(0, call("setActiveBuffer", 1)[0]);
            assertArrayEquals(new Object[]{tier.width, tier.height}, call("getBufferSize"));
            assertNull(call("setActiveBuffer", -1)[0]);
            assertEquals(1, call("getActiveBuffer")[0]);
            assertNull(call("freeBuffer", 0)[0]);
            assertEquals(true, call("freeBuffer")[0]);
            assertEquals(0, call("getActiveBuffer")[0]);
            assertNull(call("getBufferSize",1)[0]);
            assertEquals(1, call("allocateBuffer",1,1)[0]);
            assertEquals(tier.width*tier.height-1, call("freeMemory")[0]);
            assertEquals(tier.ordinal()+1, call("freeAllBuffers")[0]);
            assertEquals(total, call("freeMemory")[0]);
            assertEquals(0, call("freeAllBuffers")[0]);
        }
    }

    @Test
    void drawingTargetsTheSelectedPageWithItsOwnPaletteAndFixedDimensions() throws Exception {
        bind(ONE, THREE);
        call("allocateBuffer", 4, 2);
        call("allocateBuffer", 3, 2);
        call("setActiveBuffer", 1);
        assertEquals(8, call("getDepth")[0]);
        assertArrayEquals(new Object[]{4,2}, call("maxResolution"));
        assertArrayEquals(new Object[]{4,2}, call("getViewport"));
        assertEquals(false, call("setResolution",2,1)[0]);
        assertArrayEquals(new Object[]{4,2}, call("getResolution"));
        call("setPaletteColor", 0, 0x123456);
        call("setForeground", 0, true);
        call("fill",1,1,4,2,".");
        call("set",1,1,"abc");
        call("copy",1,1,3,1,1,0);
        assertEquals(1, call("setActiveBuffer",2)[0]);
        assertEquals(0x0f0f0f,call("getPaletteColor",0)[0]);
        assertEquals(" ",call("get",1,1)[0]);
        assertEquals(id.toString(),call("getScreen")[0]);
        assertEquals(' ', screen.cell(1,1).codePoint());
        assertArrayEquals(new Object[]{50,16},call("getBufferSize",0));
        assertEquals(java.util.List.of(1,2),call("buffers")[0]);
        screen = null;
        assertNull(call("getScreen")[0]);
        call("setActiveBuffer",1);
        assertArrayEquals(new Object[]{"c", 0x123456, 0, 0, null}, call("get",4,1));
        assertEquals(".", call("get",4,2)[0]);
        assertEquals(2,call("freeAllBuffers")[0]);
        assertEquals(0,call("getActiveBuffer")[0]);
    }

    @Test
    void bitbltClipsBothEndsSupportsOverlapsAndNeverSwitchesTheDrawingTarget() throws Exception {
        bind(THREE, THREE);
        call("allocateBuffer", 6, 2);
        call("allocateBuffer", 6, 2);
        call("setActiveBuffer",1);
        call("set",1,1,"A😀CDEF");
        call("set",1,2,"abcdef");
        assertEquals(true, call("bitblt",2,0,0,6,2)[0]);
        call("setActiveBuffer",2);
        assertEquals("b",call("get",1,1)[0]);
        assertEquals("f",call("get",5,1)[0]);
        assertEquals(" ",call("get",6,1)[0]);
        call("bitblt", 2,1,1,6,2,1,0,0);
        assertEquals("A",call("get",2,2)[0]);
        assertEquals("😀",call("get",3,2)[0]);
        call("bitblt", 2,2,1,Integer.MAX_VALUE,1);
        call("bitblt", 0,1,1,6,1,2);
        assertEquals("bbcdef",screen.line(1).substring(0,6));
        call("bitblt",2,Integer.MAX_VALUE,1,Integer.MAX_VALUE,1,2,Integer.MIN_VALUE,1);
        assertEquals(2,call("getActiveBuffer")[0]);
        call("bitblt",0,2,1,4,1,0,3,1);
        assertEquals("bcdeff",screen.line(1).substring(0,6));
        call("bitblt",1,1,1,6,1,0);
        call("setActiveBuffer",1);
        assertEquals("c",call("get",2,1)[0]);
        assertNull(call("bitblt",0,1,1,6,2,99)[0]);
        assertNull(call("bitblt",99)[0]);
        screen = null;
        assertNull(call("bitblt")[0]);
        assertNull(call("bitblt",1,1,1,1,1,0)[0]);
        assertEquals(true,call("bitblt",2)[0]);
    }

    @Test
    void blitsKeepIndicesAtEqualDepthAndConvertRgbAcrossDepths() throws Exception {
        bind(THREE,THREE);
        call("setPaletteColor",2,0x112233);
        call("allocateBuffer",2,1);
        call("setActiveBuffer",1);
        call("setPaletteColor",2,0xff3333);
        call("setForeground",2,true);
        call("setBackground",0);
        call("set",1,1,"AB");
        call("bitblt");
        assertEquals(new TextScreen.Cell('A',0x112233,0),screen.cell(1,1));
        call("setActiveBuffer",0);
        call("setDepth",4);
        call("bitblt",0,1,1,2,1,1);
        assertArrayEquals(new Object[]{"A",0xff3333,0,14,15},call("get",1,1));
        call("setDepth",1);
        call("bitblt",0,1,1,2,1,1);
        assertEquals(new TextScreen.Cell('B',0xffffff,0),screen.cell(2,1));
    }

    @Test
    void viewportCropsWithoutErasingAndResolutionOrResetRestoresFullSize() throws Exception {
        bind(TWO,TWO);
        call("set",80,25,"Z");
        assertEquals(true,call("setViewport",20,10)[0]);
        assertEquals(false,call("setViewport",20,10)[0]);
        call("bind",id.toString(),false);
        assertArrayEquals(new Object[]{80,25},call("getResolution"));
        assertThrows(IllegalArgumentException.class,()->call("setViewport",0,2));
        assertThrows(IllegalArgumentException.class,()->call("setViewport",80,26));
        assertArrayEquals(new Object[]{20,10},call("getViewport"));
        assertEquals("Z",call("get",80,25)[0]);
        assertEquals(true,call("setResolution",80,25)[0]);
        assertArrayEquals(new Object[]{80,25},call("getViewport"));
        assertEquals(false,call("setResolution",80,25)[0]);
        call("setViewport",30,10);
        call("bind",id.toString());
        assertArrayEquals(new Object[]{80,25},call("getViewport"));
        call("allocateBuffer",20,10);
        call("setActiveBuffer",1);
        assertEquals(false,call("setViewport",5,3)[0]);
        assertArrayEquals(new Object[]{20,10},call("getViewport"));
    }

    @Test
    void tieredPortraitResolutionsRespectTheCellAndLongestSideLimits() throws Exception {
        bind(THREE,ONE);
        assertEquals(true,call("setResolution",16,50)[0]);
        call("bind",id.toString(),false);
        assertArrayEquals(new Object[]{16,50},call("getViewport"));
        assertThrows(IllegalArgumentException.class,()->call("setResolution",17,50));
        assertThrows(IllegalArgumentException.class,()->call("setResolution",1,51));
        assertEquals(true,call("set",16,50,"!")[0]);
        assertEquals('!',screen.cell(16,50).codePoint());
    }

    @Test
    void offscreenDimensionsAreLimitedByMemoryRatherThanScreenShape() throws Exception {
        bind(ONE,ONE);
        assertEquals(1, call("allocateBuffer",1,800)[0]);
        call("setActiveBuffer",1);
        call("set",1,800,"Z");
        call("bitblt",0,1,1,1,1,1,1,800);
        assertEquals('Z', screen.cell(1,1).codePoint());
    }

    @Test
    void invalidPageImagesLeaveTheExistingVideoRamIntact() throws Exception {
        bind(ONE,ONE);
        call("allocateBuffer",3,1);
        call("setActiveBuffer",1);
        call("set",1,1,"xyz");
        for (int[] data : new int[][]{{1,0}, {0,-1}, {0,801}, {0,1,0}, {0,1,801},
                {1,1,1,Integer.MAX_VALUE,Integer.MAX_VALUE}, {1,1,1,1,1,8}, {1,1,1,1,1,1}}) {
            var bytes = java.nio.ByteBuffer.allocate(4 * data.length + (data.length > 3 ? 1 : 0));
            for (int i=0; i<data.length; i++) {
                if (i == 3) bytes.put((byte) 1);
                bytes.putInt(data[i]);
            }
            var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.array()));
            assertThrows(java.io.IOException.class, () -> gpu.device().readPages(caller, in));
            assertEquals(1,call("getActiveBuffer")[0]);
            assertEquals(797,call("freeMemory")[0]);
            assertEquals("z",call("get",3,1)[0]);
        }
    }

    @Test
    void restoredSelectionKeepsUploadCostUntilTheScreenResets() throws Exception {
        bind(TWO, TWO);
        call("allocateBuffer", 40, 25);
        call("setActiveBuffer", 1);
        call("set", 1, 1, "x");
        var args = new li.cil.oc.core.component.Arguments();
        assertEquals(0.5, gpu.device().directCost("bitblt", args, 0));
        call("bitblt", 0, 81, 1);
        assertEquals(0.5, gpu.device().directCost("bitblt", args, 0), "Fully clipped transfer");
        call("bitblt");
        var bytes = new java.io.ByteArrayOutputStream();
        gpu.device().writePages(new java.io.DataOutputStream(bytes));
        call("freeAllBuffers");
        gpu.device().readPages(caller, new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(1, call("getActiveBuffer")[0]);
        assertEquals("x", call("get", 1, 1)[0]);
        assertEquals(0.001, gpu.device().directCost("bitblt", args, 0));
        call("bind", id.toString(), false);
        assertEquals(0.001, gpu.device().directCost("bitblt", args, 0));
        call("bind", id.toString());
        assertEquals(0.5, gpu.device().directCost("bitblt", args, 0), "Reset discards uploaded pages");
    }
}
