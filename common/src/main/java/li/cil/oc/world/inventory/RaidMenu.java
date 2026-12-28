package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.RaidEntity;
import li.cil.oc.core.device.RaidArray;
import java.io.IOException;
import java.util.List;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class RaidMenu extends AbstractContainerMenu {
    private final RaidEntity raid;

    public RaidMenu(int id, Inventory inventory, RaidEntity raid) {
        super(OCMenuTypes.RAID.get(), id);
        this.raid = raid;
        addDataSlots(stats);
        var parts = raid == null ? new SimpleContainer(RaidArray.BAYS) : raid.inventory();
        for (int i = 0; i < RaidArray.BAYS; i++) {
            addSlot(new Slot(parts, i, 35 + 18 * i, 22, Slot.Section.CONTAINER) {
                @Override public boolean mayPlace(ItemStack stack) { return RaidEntity.accepts(stack); }
                @Override public boolean mayPickup(Player player) { return raid == null || raid.saveDisks(); }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 84);
    }

    public static final List<String> LEVELS = List.of("jbod","0","1","5","6","10");
    private static final List<String> STATES = List.of("unconfigured","online","degraded","offline",
            "rebuilding","scrubbing","inconsistent","error");
    public static final int SCRUB = 6, REBUILD = 7;
    private final SimpleContainerData stats = new SimpleContainerData(3);

    public String status() { return STATES.get(stats.get(0)); }
    public int level() { return stats.get(1) - 1; }
    public int progress() { return stats.get(2); }

    @Override public void broadcastChanges() {
        var device = raid == null ? null : raid.controller();
        if (device != null) {
            stats.set(0, STATES.indexOf(raid.hasError() ? "error" : device.status()));
            stats.set(1, LEVELS.indexOf(device.level()) + 1);
            stats.set(2, (int)(device.progress() * 100));
        }
        super.broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (raid == null || !stillValid(player) || raid.controller() == null || raid.hasError()) return false;
        var device = raid.controller();
        try {
            if (id >= 0 && id < LEVELS.size()) {
                var slots = device.disks().stream().map(d -> (Integer)d.get("slot")).toList();
                device.create(LEVELS.get(id), slots);
            } else if (id == SCRUB) device.scrub();
            else if (id >= REBUILD && id < REBUILD + RaidArray.BAYS) device.rebuild(id - REBUILD + 1, 0);
            else return false;
            raid.setChanged();
            return true;
        } catch (IllegalArgumentException | IOException failure) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(failure.getMessage()));
            return false;
        }
    }

    @Override public boolean stillValid(Player player) {
        return raid == null || (player.mayBuild() && !player.isSpectator() && Container.stillValidBlockEntity(raid, player));
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index < RaidArray.BAYS ? moveItemStackTo(stack, RaidArray.BAYS, slots.size(), true)
                        : moveItemStackTo(stack, 0, RaidArray.BAYS, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
