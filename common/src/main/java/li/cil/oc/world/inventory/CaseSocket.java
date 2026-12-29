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
    FLOPPY(Slot.FLOPPY, Kind.FLOPPY, "floppy", 142, 52),
    CARD4(Slot.CARD4, Kind.CARD, "card", 76, 61),
    HDD3(Slot.DRIVE3, Kind.DRIVE, "hdd", 148, 43),
    HDD4(Slot.DRIVE4, Kind.DRIVE, "hdd", 148, 61),
    RAM3(null, null, "memory", 124, 43),
    RAM4(null, null, "memory", 124, 61),
    BUS1(null, null, "component_bus", 100, 25),
    BUS2(null, null, "component_bus", 100, 43),
    BUS3(null, null, "component_bus", 100, 61);

    public static final int CASE_SLOTS = FLOPPY.ordinal() + 1;

    public final Identifier icon;
    public final String label;
    final int x, y;
    public final Slot slot;
    public final Kind kind;

    CaseSocket(Slot slot, Kind kind, String icon, int x, int y) {
        this.icon = OpenComputers.id("textures/icons/" + icon + ".png");
        this.label = icon.equals("memory") ? "ram" : icon.equals("component_bus") ? "bus" : icon;
        this.x = x;
        this.y = y;
        this.slot = slot;
        this.kind = kind;
    }

    int x(boolean blade) {
        if (!blade) return x;
        return switch (this) {
            case EEPROM -> 26;
            case CPU -> 100;
            case CARD1, CARD2, CARD3 -> 76;
            case RAM1, RAM2 -> 124;
            case HDD1, HDD2 -> 148;
            default -> x;
        };
    }

    int y(boolean blade) {
        if (!blade) return y;
        return switch (this) {
            case CPU, CARD1, RAM1, HDD1 -> 7;
            case CARD2, RAM2, HDD2 -> 25;
            case CARD3 -> 43;
            default -> y;
        };
    }

    public int limit(int tier, boolean blade) {
        if (!blade) return ordinal() >= CASE_SLOTS ? 0 : slot == null ? tier : slot.limit(tier);
        if (slot != null) return slot.serverLimit(tier);
        if ((this == BUS2 || this == RAM3) && tier < 2 || (this == BUS3 || this == RAM4) && tier < 3) return 0;
        if (this == CPU && tier == 4) return 4;
        return tier == 1 ? 2 : 3;
    }

    public boolean accepts(ItemStack stack, int tier) { return accepts(stack, tier, false); }

    public boolean accepts(ItemStack stack, int tier, boolean blade) {
        if (!(stack.getItem() instanceof HardwareItem item) || item.tier() > limit(tier, blade) || stack.getCount() != 1)
            return false;
        return switch (item.type) {
            case CPU, APU -> this == CPU;
            case RAM -> this == RAM1 || this == RAM2 || this == RAM3 || this == RAM4;
            case BUS -> this == BUS1 || this == BUS2 || this == BUS3;
            case SERVER, RACK_DRIVE, TERMINAL_SERVER, REMOTE -> false;
            case GPU, DATA, INTERNET, DEBUG, MODEM, WIRELESS, LINKED, REDSTONE -> kind == Kind.CARD;
            case HDD -> kind == Kind.DRIVE;
            case EEPROM -> this == EEPROM;
            case FLOPPY, INSTALLER -> this == FLOPPY;
        };
    }
}
