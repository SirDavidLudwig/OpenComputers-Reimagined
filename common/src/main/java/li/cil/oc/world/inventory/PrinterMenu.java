package li.cil.oc.world.inventory;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

// Vanilla's five-slot hopper layout with server-side input filters.
public final class PrinterMenu extends AbstractContainerMenu {
    private final Container printer;

    public PrinterMenu(int id, Inventory inventory, Container printer) {
        super(MenuType.HOPPER,id);
        this.printer = printer;
        for (int i=0; i<5; i++) {
            int slot = i;
            addSlot(new Slot(printer,i,44+i*18,20, Slot.Section.CONTAINER) {
                @Override public boolean mayPlace(ItemStack stack) { return printer.canPlaceItem(slot,stack); }
            });
        }
        addStandardInventorySlots(inventory,8,51);
    }

    @Override public boolean stillValid(Player player) { return printer.stillValid(player) && player.mayBuild() && !player.isSpectator(); }

    @Override public ItemStack quickMoveStack(Player player,int index) {
        if (!stillValid(player) || index<0 || index>=slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        var copy = stack.copy();
        if (index < 5) {
            if (!moveItemStackTo(stack,5,slots.size(),true)) return ItemStack.EMPTY;
        } else if (!moveItemStackTo(stack,0,3,false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player,stack);
        return copy;
    }
}
