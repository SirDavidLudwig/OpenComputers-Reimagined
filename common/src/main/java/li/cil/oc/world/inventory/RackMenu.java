package li.cil.oc.world.inventory;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.world.level.block.entity.RackEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class RackMenu extends AbstractContainerMenu {
    private final RackEntity rack;

    public RackMenu(int id, Inventory inventory, RackEntity rack) {
        super(OCMenuTypes.RACK.get(), id);
        this.rack = rack;
        addDataSlots(stats);
        var parts = rack == null ? new SimpleContainer(RackEntity.BAYS) : rack.inventory();
        for (int i = 0; i < RackEntity.BAYS; i++) {
            addSlot(new Slot(parts, i, 8, 6 + 18 * i, Slot.Section.CONTAINER) {
                @Override public boolean mayPlace(ItemStack stack) { return RackEntity.accepts(stack); }
                @Override public boolean mayPickup(Player player) {
                    return stillValid(player) && !running(getContainerSlot());
                }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 84);
    }

    private final SimpleContainerData stats = new SimpleContainerData(RackEntity.BAYS);
    public boolean running(int i) { return rack == null ? stats.get(i) >= 8 : rack.blade(i) != null && rack.blade(i).powered(); }
    public int route(int i) { return stats.get(i) & 7; }

    @Override public void broadcastChanges() {
        if (rack != null) for (int i = 0; i < RackEntity.BAYS; i++)
            stats.set(i, rack.route(i) + (running(i) ? 8 : 0));
        super.broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (rack == null || !stillValid(player) || id < 0 || id >= 3 * RackEntity.BAYS) return false;
        int index = id % RackEntity.BAYS;
        var blade = rack.blade(index);
        if (id < RackEntity.BAYS) return blade != null && blade.toggle();
        if (id < 2 * RackEntity.BAYS) rack.cycle(index);
        else if (blade != null && player instanceof ServerPlayer server) MenuRegistry.openExtendedMenu(server, blade);
        else return false;
        return true;
    }

    @Override public boolean stillValid(Player player) {
        return rack == null || (player.mayBuild() && !player.isSpectator() && Container.stillValidBlockEntity(rack, player));
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index < RackEntity.BAYS ? moveItemStackTo(stack, RackEntity.BAYS, slots.size(), true)
                        : moveItemStackTo(stack, 0, RackEntity.BAYS, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
