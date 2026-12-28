package li.cil.oc.world.level.redstone;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.util.LinkedHashMap;
import java.util.Map;

public final class Redstone implements Component.DeviceInfo {
    public interface Host {
        int input(int side);
        int comparator(int side);
        void event(int side, int old, int value);
        void changed();
        void wake();
    }

    public static final ComponentType<Redstone> TYPE = new ComponentType<>("redstone", Map.of(
            "getInput", new Callback<>("Read one side or all inputs", (d,c,a) -> read(d.inputs, a)),
            "getOutput", new Callback<>("Read one side or all outputs", (d,c,a) -> read(d.outputs, a)),
            "setOutput", new Callback<>("Write one side or a table of outputs", Redstone::set),
            "getComparatorInput", new Callback<>("Read comparator", (d,c,a) -> new Object[]{d.host.comparator(side(a.checkAny(0)))}),
            "getWakeThreshold", new Callback<>("Rising-edge threshold", (d,c,a) -> new Object[]{d.threshold}),
            "setWakeThreshold", new Callback<>("Set rising-edge threshold", (d,c,a) -> {
                int old = d.threshold;
                d.threshold = a.checkInteger(0);
                if (d.threshold != old) d.host.changed();
                return new Object[]{old};
            })
    ));

    private final Host host;
    // Each vanilla redstone level fits in four bits.
    private int inputs, outputs, threshold;
    private boolean sampled;

    public Redstone(Host host) { this.host = host; }

    public void sample() {
        int next = 0;
        for (int i = 0; i < 6; i++) next = put(next,i,host.input(i));
        int old = inputs;
        inputs = next;
        if (!sampled) { sampled = true; return; }
        boolean wake = false;
        for (int i = 0; i < 6; i++) {
            int before = level(old,i), after = level(next,i);
            if (before == after) continue;
            host.event(i,before,after);
            wake |= before < threshold && after >= threshold;
        }
        if (wake) host.wake();
    }

    public int outputs() { return outputs; }
    public int output(int side) { return level(outputs,side); }
    public int threshold() { return threshold; }
    public void restore(int values, int threshold) {
        outputs = values & 0xffffff;
        this.threshold = threshold;
        sampled = false;
    }
    public void clear() {
        if (outputs == 0) return;
        outputs = 0;
        host.changed();
    }

    private static int side(Object value) {
        if (value instanceof Number n && n.intValue() >= 0 && n.intValue() < 6 && n.doubleValue() == n.intValue())
            return n.intValue();
        throw new IllegalArgumentException("invalid side");
    }

    private static int level(int bits, int side) { return bits >>> (side * 4) & 15; }

    private static int put(int bits, int side, int value) {
        int shift = side * 4;
        return (bits & ~(15 << shift)) | (Math.clamp(value,0,15) << shift);
    }

    private static Object[] read(int bits, Arguments args) {
        if (args.count() != 0) return new Object[]{level(bits,side(args.checkAny(0)))};
        var all = new LinkedHashMap<Integer,Integer>();
        for (int i = 0; i < 6; i++) all.put(i,level(bits,i));
        return new Object[]{all};
    }

    private Object[] set(CallContext caller, Arguments args) {
        int next = outputs;
        Object[] old;
        if (args.count() == 2) {
            int side = side(args.checkAny(0));
            old = new Object[]{output(side)};
            next = put(next,side,args.checkInteger(1));
        } else if (args.count() == 1) {
            old = read(outputs,new Arguments());
            for (var e : args.checkTable(0).entrySet()) {
                if (!(e.getValue() instanceof Number n) || !Double.isFinite(n.doubleValue()))
                    throw new IllegalArgumentException("invalid signal");
                next = put(next,side(e.getKey()),n.intValue());
            }
        } else throw new IllegalArgumentException("expected side and value or table");
        if (outputs != next) {
            outputs = next;
            host.changed();
            caller.pause(2);
        }
        return old;
    }

    @Override public Map<String,String> deviceInfo() {
        return Map.of("class","communication","description","Redstone controller","product","Rs100-V",
                "vendor","MightyPirates GmbH & Co. KG","capacity","16","width","1");
    }
}
