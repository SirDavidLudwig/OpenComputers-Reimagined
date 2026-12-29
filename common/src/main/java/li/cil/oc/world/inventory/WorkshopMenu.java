package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.WorkshopEntity;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import static li.cil.oc.world.level.block.entity.WorkshopEntity.*;

public final class WorkshopMenu extends AbstractContainerMenu {
    private final WorkshopEntity machine;
    public final boolean reverse;
    private final DataSlot duration = DataSlot.standalone();
    private final DataSlot progress = DataSlot.standalone();

    public WorkshopMenu(int id, Inventory inventory, boolean reverse, WorkshopEntity machine) {
        super(OCMenuTypes.WORKSHOP.get(), id);
        this.machine = machine;
        this.reverse = reverse;
        addDataSlot(progress);
        addDataSlot(duration);
        var parts = machine == null ? new SimpleContainer(SLOTS) : machine.slots;
        if (reverse) addSlot(new Slot(parts, DEVICE, 80, 35, Slot.Section.CONTAINER) {
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean mayPlace(ItemStack stack) {
                return !running() && accepts(DEVICE, stack, ItemStack.EMPTY)
                        && (machine == null || machine.canDisassemble(stack));
            }
            @Override public boolean mayPickup(Player player) { return !running() && stillValid(player); }
            @Override public void setByPlayer(ItemStack stack, ItemStack previous) {
                super.setByPlayer(stack, previous);
                if (!stack.isEmpty() && machine != null && inventory.player.isCreative() && stillValid(inventory.player))
                    machine.command(0, true);
            }
        });
        else for (int i = 0; i < SLOTS; i++) {
            int index = i;
            int x = i > DEVICE ? 8 + (i - DEVICE - 1) * 18 : i == DEVICE ? 138 : i < CASE ? 31 + i / 3 * 18 : 8;
            int y = i > DEVICE ? 73 : i == DEVICE ? 19 : 17 + (i < CASE ? i % 3 : i - CASE) * 18;
            addSlot(new Slot(parts, i, x, y, Slot.Section.CONTAINER) {
                @Override public int getMaxStackSize() { return 1; }
                @Override public boolean mayPlace(ItemStack stack) {
                    return !running() && index != DEVICE && accepts(index, stack, parts.getItem(CASE));
                }
                @Override public boolean mayPickup(Player player) { return !running() && stillValid(player); }
            });
        }
        addStandardInventorySlots(inventory, 8, reverse ? 84 : 104);
    }

    public int duration() { return duration.get(); }
    public int progress() { return progress.get(); }
    private boolean running() { return machine == null ? progress() != 0 : machine.running(); }

    @Override public void broadcastChanges() {
        if (machine != null) {
            progress.set(machine.stalled() ? -machine.progress() : machine.progress());
            if (!machine.running()) duration.set(machine.duration());
        }
        super.broadcastChanges();
    }

    @Override public boolean stillValid(Player player) {
        return machine == null || player.mayBuild() && !player.isSpectator() && Container.stillValidBlockEntity(machine, player);
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        return !reverse && machine != null && stillValid(player) && machine.command(id, player.isCreative());
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (running() || !stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        var copy = stack.copy();
        int inputs = reverse ? 1 : SLOTS;
        if (index < inputs) {
            if (!moveItemStackTo(stack, inputs, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            int target = 0;
            while (target < inputs && (getSlot(target).hasItem() || !getSlot(target).mayPlace(stack))) target++;
            if (target >= inputs) return ItemStack.EMPTY;
            getSlot(target).setByPlayer(stack.split(1));
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
