package li.cil.oc;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

final class RelayMenu extends AbstractContainerMenu {
    private final RelayEntity relay;

    RelayMenu(int id, Inventory inventory, RelayEntity relay) {
        super(OpenComputers.RELAY_MENU.get(), id);
        this.relay = relay;
        addDataSlots(stats);
        var parts = relay == null ? new SimpleContainer(4) : relay.parts;
        for (int i = 0; i < 4; i++) {
            int slot = i;
            addSlot(new Slot(parts, i, 151, 6 + 18 * i, Slot.Section.CONTAINER) {
                @Override public boolean mayPlace(ItemStack stack) { return RelayEntity.accepts(slot, stack); }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 84);
    }

    final SimpleContainerData stats = new SimpleContainerData(4);
    @Override public void broadcastChanges() {
        if (relay != null && relay.relay != null) {
            stats.set(0, relay.relay.delay());
            stats.set(1, relay.relay.batch());
            stats.set(2, relay.relay.queued());
            stats.set(3, relay.relay.capacity());
        }
        super.broadcastChanges();
    }

    @Override public boolean stillValid(Player player) {
        return relay == null || (player.mayBuild() && !player.isSpectator() && Container.stillValidBlockEntity(relay, player));
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index < 4 ? moveItemStackTo(stack, 4, slots.size(), true)
                        : moveItemStackTo(stack, 0, 4, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
