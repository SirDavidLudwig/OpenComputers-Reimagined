package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

record Geolyzer(WiredEntity host) {
    private static final ComponentType<Geolyzer> TYPE = new ComponentType<>("geolyzer",Map.of(
            "scan", new Callback<>("Scan x,z[,y,width,depth,height][,ignoreReplaceable]", (d,c,a) -> d.scan(a)),
            "analyze", new Callback<>("Inspect the adjacent block on a side", (d,c,a) -> d.inspect(a,false)),
            "store", new Callback<>("Store an adjacent block in a database", (d,c,a) -> d.inspect(a,true)),
            "canSeeSky", new Callback<>("Check for open sky", (d,c,a) -> new Object[]{d.sky()}),
            "isSunVisible", new Callback<>("Check for direct sunlight", (d,c,a) -> new Object[]{
                    d.sky() && d.host.getLevel().isBrightOutside() && !d.host.getLevel().isRainingAt(d.host.getBlockPos().above())})
    ));

    static Component<Geolyzer> component(WiredEntity host) { return new Component<>(TYPE,new Geolyzer(host)); }

    private boolean sky() {
        var level = host.getLevel();
        var above = host.getBlockPos().above();
        return level.dimension() != Level.NETHER && level.getBlockState(above).propagatesSkylightDown()
                && level.canSeeSky(above);
    }

    private boolean pay() { return (host instanceof RobotComputer r ? r.power() : host.battery()).consume(10); }

    private static boolean ignoreReplaceable(Arguments a, int i) {
        if (!a.isDefined(i)) return false;
        if (a.checkAny(i) instanceof Boolean flag) return flag;
        for (var entry : a.checkTable(i).entrySet()) {
            var key = entry.getKey() instanceof byte[] bytes ? new String(bytes,StandardCharsets.UTF_8) : entry.getKey();
            if ("includeReplaceable".equals(key)) return Boolean.FALSE.equals(entry.getValue());
        }
        return false;
    }

    private static void range(int offset, int size) {
        if (offset < -32 || offset > 32 || size < 1 || size > 64 || offset + size > 33)
            throw new IllegalArgumentException("location out of bounds");
    }

    private Object[] scan(Arguments args) {
        int x = args.checkInteger(0), z = args.checkInteger(1);
        boolean box = args.isDefined(2) && args.checkAny(2) instanceof Number;
        int y = box ? args.checkInteger(2) : -32;
        int w = box ? args.checkInteger(3) : 1, d = box ? args.checkInteger(4) : 1, h = box ? args.checkInteger(5) : 64;
        range(x,w);
        range(z,d);
        range(y,h);
        if (w*d*h > 64) throw new IllegalArgumentException("volume too large (maximum is 64)");
        boolean ignore = ignoreReplaceable(args,box ? 6 : 2);
        if (!pay()) return new Object[]{null,"not enough energy"};
        var level = host.getLevel();
        var origin = host.getBlockPos();
        var values = new Double[64];
        Arrays.fill(values,0.0);
        int i = 0;
        for (int dy = y; dy < y+h; dy++) for (int dz = z; dz < z+d; dz++) for (int dx = x; dx < x+w; dx++, i++) {
            var pos = origin.offset(dx,dy,dz);
            if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.isAir() || ignore && state.canBeReplaced() && !state.liquid()) continue;
            double distance = Math.sqrt(dx*dx + dy*dy + dz*dz);
            values[i] = state.getDestroySpeed(level,pos) + (level.getRandom().nextDouble()*2-1) * distance * 2/33;
        }
        return new Object[]{Arrays.asList(values)};
    }

    private Object[] inspect(Arguments args, boolean store) {
        int side = args.checkInteger(0);
        if (side < 0 || side >= 6) throw new IllegalArgumentException("invalid side");
        Direction face = Direction.values()[side];
        if (host instanceof RobotComputer robot) face = switch (side) {
            case 2 -> robot.front().getOpposite();
            case 3 -> robot.front();
            case 4 -> robot.front().getClockWise();
            case 5 -> robot.front().getCounterClockWise();
            default -> face;
        };
        var level = host.getLevel();
        var pos = host.getBlockPos().relative(face);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) return new Object[]{null,"unloaded"};
        if (!pay()) return new Object[]{null,"not enough energy"};
        var state = level.getBlockState(pos);
        if (store) {
            if (!(host instanceof RobotComputer robot)) return new Object[]{null,"no database"};
            var stack = state.getBlock().asItem().getDefaultInstance();
            if (stack.isEmpty()) return new Object[]{null,"no item"};
            return new Object[]{robot.upgrades.database(args.checkString(1)).inspect(stack,args,2,true)};
        }
        var properties = new HashMap<String,Object>();
        for (var key : state.getProperties()) {
            var value = state.getValue(key);
            properties.put(key.getName(),value instanceof Number || value instanceof Boolean ? value : value.toString());
        }
        return new Object[]{Map.of("name",BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
                "hardness",state.getDestroySpeed(level,pos), "properties",properties,
                "metadata",0, "color",state.getMapColor(level,pos).col)};
    }
}
