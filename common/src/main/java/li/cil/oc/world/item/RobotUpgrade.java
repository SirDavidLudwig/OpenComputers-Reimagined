package li.cil.oc.world.item;

import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class RobotUpgrade extends Item {
    public enum Type {
        GEOLYZER(1), MOTION_SENSOR(2), INVENTORY(1), INVENTORY_CONTROLLER(2), CRAFTING(1), TRACTOR_BEAM(3), EXPERIENCE(2),
        GENERATOR(1), SOLAR_GENERATOR(3), BATTERY_1(1), BATTERY_2(2), BATTERY_3(3),
        ANGEL(2), CHUNKLOADER(3), DATABASE_1(1), DATABASE_2(2), DATABASE_3(3), HOVER_1(1), HOVER_2(2),
        NAVIGATION(2), PISTON(1), STICKY_PISTON(1), SIGN(1), TANK(1), TANK_CONTROLLER(2), TRADING(2), LEASH(1);

        public final int tier;
        Type(int tier) { this.tier = tier; }

        String id() {
            var name = name().toLowerCase(java.util.Locale.ROOT);
            return name.endsWith("_" + tier) ? name.substring(0, name.length() - 2) + "_upgrade_" + tier
                    : name + "_upgrade";
        }

        public boolean repeatable() {
            return this == INVENTORY || this == TANK || name().startsWith("BATTERY_") || name().startsWith("DATABASE_");
        }
    }

    public static Type typeOf(ItemStack stack) {
        if (stack.getItem() instanceof RobotUpgrade upgrade) return upgrade.type;
        if (stack.is(OCBlocks.MOTION_SENSOR.get().asItem())) return Type.MOTION_SENSOR;
        return stack.is(OCBlocks.GEOLYZER.get().asItem()) ? Type.GEOLYZER : null;
    }

    public final Type type;

    RobotUpgrade(Properties properties, Type type) {
        super(properties.stacksTo(1));
        this.type = type;
    }
}
