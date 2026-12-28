package li.cil.oc.world.level.redstone;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.world.level.storage.CaseMedia;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RedstoneTest implements Redstone.Host, CallContext {
    int pauses, notifications, wakes;
    int[] signals = new int[6];
    final ArrayList<String> events = new ArrayList<>();
    final Redstone rs = new Redstone(this);
    final Component<Redstone> card = new Component<>(Redstone.TYPE,rs);

    public boolean signal(String name,Object... args) { return true; }
    public void pause(int ticks) { pauses += ticks; }
    public int input(int side) { return signals[side]; }
    public int comparator(int side) { return side + 1; }
    public void changed() { notifications++; }
    public void event(int side,int old,int value) { events.add(side + "/" + old + "/" + value); }
    public void wake() { wakes++; }

    @Test void onlyMinecraftInstallersIncludeRedstoneTools() throws Exception {
        var base = li.cil.oc.core.lua.OpenOS.installer();
        var minecraft = CaseMedia.installer();
        for (String path : java.util.List.of("bin/redstone.lua", "usr/man/redstone", "boot/96_redstone.lua")) {
            assertEquals(false, base.invoke("exists",this,path)[0], path);
            assertEquals(true, minecraft.invoke("exists",this,path)[0], path);
        }
        assertEquals(true, minecraft.invoke("isReadOnly",this)[0]);
    }

    @Test void readsEverySideAndWakesOnlyOnRisingThresholdCrossing() throws Exception {
        signals[3] = 4;
        rs.sample();
        assertTrue(events.isEmpty());
        assertEquals(4,card.invoke("getInput",this,3)[0]);
        assertEquals(4,((Map<?,?>)card.invoke("getInput",this)[0]).get(3));
        assertEquals(6,card.invoke("getComparatorInput",this,5)[0]);
        assertEquals(0,card.invoke("setWakeThreshold",this,5)[0]);
        for(int n : new int[]{4,5,6,2,7}) { signals[3]=n; rs.sample(); }
        assertEquals(java.util.List.of("3/4/5","3/5/6","3/6/2","3/2/7"),events);
        assertEquals(2,wakes);
    }

    @Test void validatesBatchBeforePublishingAndDelaysOnlyActualChanges() throws Exception {
        assertEquals(0,card.invoke("setOutput",this,2,16)[0]);
        assertEquals(15,card.invoke("setOutput",this,2,15)[0]);
        assertEquals(2,pauses);
        assertEquals(1,notifications);
        var old=(Map<?,?>)card.invoke("setOutput",this,Map.of(1L,7,2.0,-1))[0];
        assertEquals(15,old.get(2));
        assertEquals(0,rs.output(2));
        assertEquals(7,rs.output(1));
        assertEquals(4,pauses);
        assertThrows(IllegalArgumentException.class,()->card.invoke("setOutput",this,Map.of(1,8,6,1)));
        assertEquals(7,rs.output(1));
        assertThrows(IllegalArgumentException.class,()->card.invoke("getInput",this,-1));
        card.invoke("setWakeThreshold",this,8);
        var copy = new Redstone(this);
        copy.restore(rs.outputs(),rs.threshold());
        assertEquals(7,copy.output(1));
        assertEquals(8,copy.threshold());
        copy.clear();
        assertEquals(0,copy.output(1));
    }
}
