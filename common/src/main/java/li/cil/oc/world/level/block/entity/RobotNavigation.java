package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

record RobotNavigation(ComputerCaseEntity owner, ItemStack upgrade) {
    static final ComponentType<RobotNavigation> TYPE = new ComponentType<>("navigation", Map.of(
            "getPosition", new Callback<>("Position relative to the map center", (d,c,a) -> d.position()),
            "getRange", new Callback<>("Half the width of the map", (d,c,a) -> new Object[]{d.range()}),
            "getFacing", new Callback<>("Absolute facing", (d,c,a) -> new Object[]{d.owner.front().ordinal()}),
            "findWaypoints", new Callback<>("Nearby waypoints and banner markers", (d,c,a) -> {
                double radius = Math.clamp(a.checkDouble(0),0,d.range());
                if (!Double.isFinite(radius)) throw new IllegalArgumentException("invalid range");
                if (!d.owner.power().consume(radius * 0.25)) return new Object[]{null,"not enough energy"};
                var points = new ArrayList<Map<String,Object>>();
                for (var block : d.owner.grid.blocks.values()) {
                    if (!(block instanceof SurveyEntity point) || !point.active || point.port == null
                            || !point.getBlockState().is(OCBlocks.WAYPOINT.get())) continue;
                    var pos = point.getBlockPos();
                    var delta = pos.relative(point.getBlockState().getValue(DirectionalBlock.FACING))
                            .subtract(d.owner.getBlockPos());
                    if (delta.distSqr(BlockPos.ZERO) <= radius * radius)
                        points.add(Map.of("position", List.of(delta.getX(),delta.getY(),delta.getZ()), "label", point.label,
                                "redstone", point.getLevel().getBestNeighborSignal(pos), "address", point.port.address().toString()));
                }
                var map = d.map();
                if (map != null && map.dimension.equals(d.owner.getLevel().dimension())) {
                    for (var banner : map.getBanners()) {
                        var delta = banner.pos().subtract(d.owner.getBlockPos());
                        if (delta.distSqr(BlockPos.ZERO) > radius * radius) continue;
                        points.add(Map.of("position",List.of(delta.getX(),delta.getY(),delta.getZ()),
                                "label",banner.name().map(net.minecraft.network.chat.Component::getString).orElse(""),
                                "redstone",0,"address",banner.getId()));
                    }
                }
                c.pause(10);
                return new Object[]{points};
            })));

    RobotNavigation {
        if (!upgrade.has(DataComponents.MAP_ID)) {
            var tag = upgrade.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
            if (!tag.contains("oc_origin"))
                CustomData.update(DataComponents.CUSTOM_DATA,upgrade,t -> t.putLong("oc_origin",owner.getBlockPos().asLong()));
        }
    }

    private MapItemSavedData map() {
        return upgrade.has(DataComponents.MAP_ID) ? MapItem.getSavedData(upgrade,owner.getLevel()) : null;
    }

    private int range() {
        var map = map();
        return map == null ? 64 : 64 << map.scale;
    }

    private Object[] position() {
        var pos = owner.getBlockPos();
        var map = map();
        if (upgrade.has(DataComponents.MAP_ID) && (map == null || !map.dimension.equals(owner.getLevel().dimension())))
            return new Object[]{null,"out of range"};
        var center = map == null ? BlockPos.of(upgrade.get(DataComponents.CUSTOM_DATA).copyTag().getLongOr("oc_origin",0))
                : new BlockPos(map.centerX,0,map.centerZ);
        int x = pos.getX() - center.getX(), z = pos.getZ() - center.getZ();
        if (Math.abs(x) > range() || Math.abs(z) > range()) return new Object[]{null,"out of range"};
        return new Object[]{x,pos.getY(),z};
    }
}
