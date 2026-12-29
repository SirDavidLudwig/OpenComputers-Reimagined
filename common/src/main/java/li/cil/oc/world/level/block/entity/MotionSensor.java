package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork.Node;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class MotionSensor implements Component.NodeListener {
    static final ComponentType<MotionSensor> TYPE = new ComponentType<>("motion_sensor",Map.of(
            "getSensitivity",new Callback<>("Read movement threshold",(d,c,a) -> new Object[]{d.sensitivity}),
            "setSensitivity",new Callback<>("Set threshold and return previous value",(d,c,a) -> {
                double previous = d.sensitivity;
                d.setSensitivity(a.checkDouble(0));
                d.host.setChanged();
                return new Object[]{previous};
            })));

    private final WiredEntity host;
    private Map<UUID,Vec3> tracked = Map.of();
    private Node node;
    private int ticks;
    double sensitivity = 0.4;

    MotionSensor(WiredEntity host) { this.host = host; }

    void setSensitivity(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("invalid sensitivity");
        sensitivity = Math.max(0.2,value);
    }

    void connect(Node node, li.cil.oc.core.network.Visibility visibility) {
        this.node = node;
        node.attach(new Component<>(TYPE,this),visibility);
    }

    @Override public void attached() { ticks = 0; }

    @Override public void removed() {
        tracked = Map.of();
        node = null;
    }

    void tick() {
        if (node == null || ++ticks < 10) return;
        ticks = 0;
        var origin = Vec3.atCenterOf(host.getBlockPos());
        var visible = new HashMap<UUID,Vec3>();
        for (var entity : host.getLevel().getEntitiesOfClass(LivingEntity.class,new AABB(host.getBlockPos()).inflate(8))) {
            if (!entity.isAlive() || entity.isInvisible() || entity.isSpectator() || entity.distanceToSqr(origin) > 64
                    || !clear(origin,entity.position()) && !clear(origin,entity.getEyePosition())) continue;
            var previous = tracked.get(entity.getUUID());
            visible.put(entity.getUUID(),entity.position());
            if (previous != null && previous.distanceToSqr(entity.position()) <= 2*sensitivity*sensitivity) continue;
            var offset = entity.position().subtract(origin);
            node.emit("motion",offset.x,offset.y,offset.z,entity.getName().getString());
        }
        tracked = visible;
    }

    private boolean clear(Vec3 origin, Vec3 target) {
        // Start just outside the sensor's own collision box.
        var delta = target.subtract(origin);
        double edge = Math.max(Math.abs(delta.x),Math.max(Math.abs(delta.y),Math.abs(delta.z)));
        if (edge <= 0.5) return true;
        var start = origin.add(delta.scale(0.50001/edge));
        return host.getLevel().clip(new ClipContext(start,target,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }
}
