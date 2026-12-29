package li.cil.oc.core.device;

import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HologramTest {
    private Component<Hologram> display;

    private void install(int tier) {
        display = new Component<>(Hologram.TYPE, new Hologram(tier));
    }

    private Object[] call(String method, Object... args) throws Exception {
        return display.invoke(method, (n,a) -> false, args);
    }

    @Test void paletteAndColumnBoundaries() throws Exception {
        install(1);
        assertArrayEquals(new Object[]{48,32,48}, call("getDimensions"));
        assertEquals(1, call("maxDepth")[0]);
        assertEquals(0x00ff00, call("setPaletteColor",1,0x123456)[0]);
        assertEquals(0x123456, call("getPaletteColor",1)[0]);
        call("fill",1,48,32,true);
        call("fill",1,48,2,31,false);
        assertThrows(IllegalArgumentException.class, () -> call("set",1,1,48,2));
        assertThrows(IllegalArgumentException.class, () -> call("set",0,1,1,0));
        assertThrows(IllegalArgumentException.class, () -> call("get",1,33,1));
        assertThrows(IllegalArgumentException.class, () -> call("get",1,1,49));
        assertEquals(1,call("get",1,1,48)[0]);
        assertEquals(0,call("get",1,31,48)[0]);
        assertEquals(1,call("get",1,32,48)[0]);
        call("setScale",100);
        assertEquals(3.0,call("getScale")[0]);
        assertThrows(IllegalArgumentException.class, () -> call("setScale",Double.NaN));
        call("clear");
        assertEquals(0,call("get",1,32,48)[0]);
    }

    @Test void tricolorCopyAndRawOrder() throws Exception {
        install(2);
        assertEquals(2,call("maxDepth")[0]);
        call("set",1,2,1,2);
        call("set",2,2,1,3);
        call("copy",1,1,2,1,1,0);
        assertEquals(2,call("get",2,2,1)[0]);
        assertEquals(3,call("get",3,2,1)[0]);
        var raw = new byte[48*48*32];
        raw[(2*48+5)*32+31] = 3;
        raw[raw.length-1] = 2;
        call("setRaw",raw);
        assertEquals(0,call("get",3,2,1)[0]);
        assertEquals(3,call("get",3,32,6)[0]);
        assertEquals(2,call("get",48,32,48)[0]);
        call("setTranslation",1,-1,-1);
        assertArrayEquals(new Object[]{0.5,0.0,-0.5},call("getTranslation"));
        assertEquals(true,call("setRotation",45,0,1,0)[0]);
        assertEquals(true,call("setRotationSpeed",10,0,1,0)[0]);
        var h = display.device();
        var restored = Hologram.restore(2,h.snapshot());
        assertEquals(3,restored.get(2,31,5));
        assertEquals(2,restored.get(47,31,47));
        assertEquals(45,restored.rotation().degrees());
        assertEquals(10,restored.speed().degrees());
        assertTrue(h.cost() > 0);
        call("clear");
        assertEquals(0,h.cost());
        assertEquals(0,Hologram.restore(1,restored.snapshot()).cost());
    }
}
