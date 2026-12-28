package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.RackEntity;
import li.cil.oc.world.level.block.entity.ServerBlade;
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
                    int bay = getContainerSlot();
                    return stillValid(player) && !running(bay)
                            && (rack == null || rack.drive(bay) == null || rack.drive(bay).saveDisk());
                }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 104);
    }

    public static final int RELAY = 3 * RackEntity.BAYS;
    public static final int PATCH = RELAY + 1;
    private final SimpleContainerData stats = new SimpleContainerData(RackEntity.BAYS + 1);
    public boolean relaying() { return stats.get(RackEntity.BAYS) != 0; }
    public int patch(int bay, int index) { return ((stats.get(bay) >> (4 + 3 * index)) & 7) - 1; }
    public boolean running(int i) { return rack == null ? (stats.get(i) & 8) != 0 : rack.blade(i) != null && rack.blade(i).powered(); }
    public int route(int i) { return stats.get(i) & 7; }

    @Override public void broadcastChanges() {
        if (rack != null) {
            stats.set(RackEntity.BAYS, rack.relaying() ? 1 : 0);
            for (int i = 0; i < RackEntity.BAYS; i++) {
                var blade = rack.blade(i);
                int packed = rack.route(i) + (running(i) ? 8 : 0);
                if (blade != null) for (int j = 0; j < ServerBlade.PATCHES; j++)
                    packed |= (blade.patch(j) + 1) << (4 + 3 * j);
                stats.set(i, packed);
            }
        }
        super.broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (rack == null || !stillValid(player) || id < 0 || id >= PATCH + ServerBlade.PATCHES * RackEntity.BAYS) return false;
        if (id == RELAY) {
            rack.toggleRelay();
            return true;
        }
        if (id >= PATCH) {
            var server = rack.blade((id - PATCH) / ServerBlade.PATCHES);
            return server != null && server.cyclePatch((id - PATCH) % ServerBlade.PATCHES);
        }
        int index = id % RackEntity.BAYS;
        var blade = rack.blade(index);
        if (id < RackEntity.BAYS) return blade != null && blade.toggle();
        if (id < 2 * RackEntity.BAYS) rack.cycle(index);
        else return player instanceof ServerPlayer server && rack.open(index,server);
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
