package li.cil.oc;

import net.minecraft.world.item.Item;

final class HardwareItem extends Item {
    enum Type { CPU, RAM, GPU, MODEM, EEPROM, HDD, FLOPPY, INSTALLER }

    final Type type;
    final int model;

    HardwareItem(Properties properties, Type type, int model) {
        super(properties.stacksTo(1));
        this.type = type;
        this.model = model;
    }

    int tier() { return type == Type.RAM ? (model + 1) / 2 : model; }
}
