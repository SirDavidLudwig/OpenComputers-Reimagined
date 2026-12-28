package li.cil.oc.world.inventory;

import li.cil.oc.OpenComputers;
import li.cil.oc.core.runtime.ComputerCase.Kind;
import li.cil.oc.core.runtime.ComputerCase.Slot;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public enum CaseSocket {
    // Slot order is also the on-disk inventory format.
    CPU(null, null, "cpu", 120, 16),
    RAM1(null, null, "memory", 120, 34),
    RAM2(null, null, "memory", 120, 52),
    CARD1(Slot.CARD1, Kind.CARD, "card", 98, 16),
    CARD2(Slot.CARD2, Kind.CARD, "card", 98, 34),
    CARD3(Slot.CARD3, Kind.CARD, "card", 98, 52),
    HDD1(Slot.DRIVE1, Kind.DRIVE, "hdd", 142, 16),
    HDD2(Slot.DRIVE2, Kind.DRIVE, "hdd", 142, 34),
    EEPROM(Slot.EEPROM, Kind.EEPROM, "eeprom", 48, 34),
    FLOPPY(Slot.FLOPPY, Kind.FLOPPY, "floppy", 142, 52);

    public final Identifier icon;
    public final String label;
    final int x, y;
    public final Slot slot;
    public final Kind kind;

    CaseSocket(Slot slot, Kind kind, String icon, int x, int y) {
        this.icon = OpenComputers.id("textures/icons/" + icon + ".png");
        this.label = icon.equals("memory") ? "ram" : icon;
        this.x = x;
        this.y = y;
        this.slot = slot;
        this.kind = kind;
    }

    public int limit(int tier) { return slot == null ? tier : slot.limit(tier); }

    public boolean accepts(ItemStack stack, int tier) {
        if (!(stack.getItem() instanceof HardwareItem item) || item.tier() > limit(tier) || stack.getCount() != 1)
            return false;
        return switch (item.type) {
            case CPU -> this == CPU;
            case RAM -> this == RAM1 || this == RAM2;
            case GPU, MODEM, WIRELESS, LINKED, REDSTONE -> kind == Kind.CARD;
            case HDD -> kind == Kind.DRIVE;
            case EEPROM -> this == EEPROM;
            case FLOPPY, INSTALLER -> this == FLOPPY;
        };
    }
}
