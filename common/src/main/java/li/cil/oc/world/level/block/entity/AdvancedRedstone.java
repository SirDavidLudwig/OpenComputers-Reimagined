package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.*;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.level.redstone.Redstone;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.*;

/** One radio per card. Bundled links run directly across touching faces. */
final class AdvancedRedstone implements Component.NodeListener, Component.DeviceInfo {
    static final ComponentType<AdvancedRedstone> TYPE = type();
    private final ComputerCaseEntity owner;
    private final Set<AdvancedRedstone> peers;
    private final Node node;
    private final ItemStack stack;
    private int frequency;
    private boolean transmitting, receiving;
    private byte[] outputs = new byte[96];
    private final byte[] inputs = new byte[96];
    private final byte[] next = new byte[96];

    AdvancedRedstone(ComputerCaseEntity owner, Node node, ItemStack stack) {
        this.owner = owner;
        this.node = node;
        this.stack = stack;
        peers = owner.grid.radios;
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        frequency = tag.getIntOr("oc_frequency",0);
        if (owner.hasCheckpoint() && owner.uptime() == 0) {
            transmitting = tag.getBooleanOr("oc_transmitting",false);
            tag.getByteArray("oc_bundled").filter(bytes -> bytes.length == 96).ifPresent(bytes -> outputs = bytes);
        } else if (tag.contains("oc_bundled") || tag.contains("oc_transmitting")) {
            // A cold start or hot insertion must not carry old outputs into the next checkpoint.
            CustomData.update(DataComponents.CUSTOM_DATA,stack,data -> {
                data.remove("oc_bundled");
                data.remove("oc_transmitting");
            });
            owner.setChanged();
        }
    }

    @Override public void attached() { peers.add(this); }
    @Override public void removed() { peers.remove(this); }

    private void save() {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag -> {
            tag.putInt("oc_frequency",frequency);
            tag.putBoolean("oc_transmitting",transmitting);
            tag.putByteArray("oc_bundled",outputs.clone());
        });
        owner.setChanged();
    }

    private static ComponentType<AdvancedRedstone> type() {
        var methods = new HashMap<String,Callback<AdvancedRedstone>>();
        Redstone.TYPE.methods().forEach((name,method) -> methods.put(name,
                new Callback<>(method.doc(),(d,c,a) -> method.handler().call(d.owner.redstone,c,a))));
        methods.put("getWirelessFrequency",new Callback<>("Radio frequency",(d,c,a) -> new Object[]{d.frequency}));
        methods.put("setWirelessFrequency",new Callback<>("Retune and stop transmitting",(d,c,a) -> {
            int old = d.frequency;
            d.frequency = a.checkInteger(0);
            if (old != d.frequency) {
                d.transmitting = false;
                d.save();
                c.pause(10);
            }
            return new Object[]{old};
        }));
        methods.put("getWirelessInput",new Callback<>("Receive on this frequency",(d,c,a) -> new Object[]{d.receiving}));
        methods.put("getWirelessOutput",new Callback<>("Current transmission",(d,c,a) -> new Object[]{d.transmitting}));
        methods.put("setWirelessOutput",new Callback<>("Change transmission",(d,c,a) -> {
            boolean old = d.transmitting;
            d.transmitting = a.checkBoolean(0);
            if (old != d.transmitting) {
                d.save();
                c.pause(2);
            }
            return new Object[]{old};
        }));
        methods.put("getBundledInput",new Callback<>("Read input channels",(d,c,a) -> read(d.inputs,a,a.count())));
        methods.put("getBundledOutput",new Callback<>("Read output channels",(d,c,a) -> read(d.outputs,a,a.count())));
        methods.put("setBundledOutput",new Callback<>("Set channels on a side",AdvancedRedstone::set));
        return new ComponentType<>("redstone",methods);
    }

    private static int index(Object key,int size) {
        if (key instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= 0 && n.intValue() < size)
            return n.intValue();
        throw new IllegalArgumentException(size == 6 ? "invalid side" : "invalid color");
    }

    private static Map<Integer,Integer> channels(byte[] data, int side) {
        var map = new HashMap<Integer,Integer>();
        for (int i=0;i<16;i++) map.put(i,data[side*16+i]&255);
        return map;
    }

    private static Object[] read(byte[] data,Arguments args,int count) {
        if (count == 0) {
            var map = new HashMap<Integer,Map<Integer,Integer>>();
            for (int i=0;i<6;i++) map.put(i,channels(data,i));
            return new Object[]{map};
        }
        int side = index(args.checkAny(0),6);
        if (count == 1) return new Object[]{channels(data,side)};
        if (count != 2) throw new IllegalArgumentException("expected side and color");
        return new Object[]{data[side*16+index(args.checkAny(1),16)]&255};
    }

    private Object[] set(CallContext caller, Arguments args) {
        var old = read(outputs,args,args.count()-1);
        boolean all = args.count()==1;
        int offset = all ? 0 : index(args.checkAny(0),6)*16;
        byte[] values = outputs.clone();
        if (args.count()==3) {
            values[offset+index(args.checkAny(1),16)] = (byte)Math.clamp(args.checkInteger(2),0,255);
        } else {
            for (var e : args.checkTable(all ? 0 : 1).entrySet()) {
                if (!(e.getValue() instanceof Number n) || !Double.isFinite(n.doubleValue()))
                    throw new IllegalArgumentException("invalid signal");
                values[offset+index(e.getKey(),all ? 96 : 16)] = (byte)Math.clamp(n.intValue(),0,255);
            }
        }
        if (!Arrays.equals(outputs,values)) {
            outputs = values;
            save();
            caller.pause(2);
        }
        return old;
    }

    void sample() {
        Arrays.fill(next,(byte)0);
        boolean wireless = false;
        var pos = owner.getBlockPos();
        for (var peer : peers) {
            if (peer == this || !peer.owner.active) continue;
            wireless |= peer.transmitting && peer.frequency == frequency;
            var other = peer.owner.getBlockPos();
            if (pos.distManhattan(other) != 1) continue;
            for (int side=0;side<6;side++) {
                var dir = owner.direction(side);
                if (!pos.relative(dir).equals(other)) continue;
                for (int from=0;from<6;from++) if (peer.owner.direction(from)==dir.getOpposite()) {
                    for (int i=0;i<16;i++) {
                        int j = side*16+i;
                        next[j] = (byte)Math.max(next[j]&255,peer.outputs[from*16+i]&255);
                    }
                }
            }
        }
        if (wireless != receiving) {
            node.emit("redstone_changed","wireless",receiving ? 15 : 0,wireless ? 15 : 0);
            receiving = wireless;
        }
        for (int i=0;i<96;i++) if (inputs[i] != next[i]) {
            node.emit("redstone_changed",i/16,inputs[i]&255,next[i]&255,i%16);
            inputs[i] = next[i];
        }
    }

    @Override public Map<String,String> deviceInfo() {
        return Map.of("class","communication","description","Advanced redstone controller","width","16","product","Rb800-M");
    }
}
