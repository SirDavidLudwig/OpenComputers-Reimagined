package li.cil.oc;

import li.cil.oc.core.runtime.ComputerCase.Kind;
import li.cil.oc.core.runtime.ComputerCase.Slot;
import net.minecraft.world.item.ItemStack;

enum CaseSocket {
    CPU(null, null), RAM1(null, null), RAM2(null, null),
    CARD1(Slot.CARD1, Kind.CARD), CARD2(Slot.CARD2, Kind.CARD), CARD3(Slot.CARD3, Kind.CARD),
    HDD1(Slot.DRIVE1, Kind.DRIVE), HDD2(Slot.DRIVE2, Kind.DRIVE),
    EEPROM(Slot.EEPROM, Kind.EEPROM), FLOPPY(Slot.FLOPPY, Kind.FLOPPY);

    final Slot slot;
    final Kind kind;

    CaseSocket(Slot slot, Kind kind) {
        this.slot = slot;
        this.kind = kind;
    }

    int limit(int tier) { return slot == null ? tier : slot.limit(tier); }

    boolean accepts(ItemStack stack, int tier) {
        if (!(stack.getItem() instanceof HardwareItem item) || item.tier() > limit(tier) || stack.getCount() != 1)
            return false;
        return switch (item.type) {
            case CPU -> this == CPU;
            case RAM -> this == RAM1 || this == RAM2;
            case GPU, MODEM -> kind == Kind.CARD;
            case HDD -> kind == Kind.DRIVE;
            case EEPROM -> this == EEPROM;
            case FLOPPY, INSTALLER -> this == FLOPPY;
        };
    }
}
