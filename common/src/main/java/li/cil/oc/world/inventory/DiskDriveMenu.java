package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.DiskDriveEntity;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class DiskDriveMenu extends AbstractContainerMenu {
    private final DiskDriveEntity drive;

    public DiskDriveMenu(int id, Inventory inventory, DiskDriveEntity drive) {
        super(OCMenuTypes.DISK_DRIVE.get(), id);
        this.drive = drive;
        addSlot(new Slot(drive == null ? new SimpleContainer(1) : drive.inventory(), 0, 80, 35, Slot.Section.CONTAINER) {
            @Override public boolean mayPlace(ItemStack stack) { return DiskDriveEntity.accepts(stack); }
            @Override public boolean mayPickup(Player player) {
                return drive == null || (stillValid(player) && drive.saveDisk());
            }
            @Override public int getMaxStackSize() { return 1; }
        });
        addStandardInventorySlots(inventory, 8, 84);
    }

    @Override public boolean stillValid(Player player) {
        return drive == null || (player.mayBuild() && !player.isSpectator() && Container.stillValidBlockEntity(drive, player));
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index == 0 ? moveItemStackTo(stack, 1, slots.size(), true)
                        : moveItemStackTo(stack, 0, 1, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
