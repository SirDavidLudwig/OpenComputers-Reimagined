package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.RobotComputer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class RobotMenu extends TerminalMenu {
    public final int cargoSize, maxScroll;
    private static final CaseSocket[] SOCKETS = {CaseSocket.CARD2, CaseSocket.CARD3, CaseSocket.FLOPPY};
    private final int playerStart;
    private final SimpleContainerData stats = new SimpleContainerData(10);
    private final RobotComputer computer;
    private final Container cargo;

    public RobotMenu(int id, Inventory inventory, RobotComputer computer, int size) {
        super(OCMenuTypes.ROBOT.get(), id, computer == null ? null : computer.terminal, inventory.player);
        this.computer = computer;
        cargoSize = Math.clamp(size, RobotComputer.CARGO_SIZE, RobotComputer.MAX_CARGO);
        maxScroll = Math.ceilDiv(cargoSize, 4) - 4;
        playerStart = cargoSize + 1 + SOCKETS.length;
        addDataSlots(stats);
        cargo = computer == null ? new SimpleContainer(cargoSize + 1) : computer.cargo();
        for (int i = 0; i < cargoSize; i++) addSlot(cargoSlot(i, 0));
        addSlot(new Slot(cargo, cargoSize, 170, 232, Slot.Section.CONTAINER) {
            @Override public int getMaxStackSize() { return 1; }
        });
        var parts = computer == null ? new SimpleContainer(CaseSocket.CASE_SLOTS) : computer.inventory();
        for (int i = 0; i < SOCKETS.length; i++) {
            var socket = SOCKETS[i];
            int bay=i;
            boolean custom=computer!=null && computer.bayCode(i)!=0;
            addSlot(new Slot(custom ? computer.bays : parts, custom ? i : socket.ordinal(), 188 + i * 18, 232, Slot.Section.CONTAINER) {
                @Override public int getMaxStackSize() { return 1; }
                @Override public boolean mayPlace(ItemStack stack) {
                    if (bayCode(bay)==0) return editable() && socket.accepts(stack,computer==null ? Math.max(1,stats.get(4)) : computer.tier());
                    return computer==null ? !powered() && li.cil.oc.world.item.RobotContainer.accepts(bayCode(bay),stack)
                            : editable() && !computer.powered() && computer.fits(bay,stack);
                }
                @Override public boolean mayPickup(Player player) {
                    return editable() && stillValid(player) && (bayCode(bay)==0 ||
                            (computer==null ? !powered() : computer.removable(bay)));
                }
            });
        }
        addStandardInventorySlots(inventory, 6, 174);
    }

    public int bayCode(int index) { return computer==null ? stats.get(7+index) : computer.bayCode(index); }

    @Override public boolean stillValid(Player player) {
        return super.stillValid(player) && (computer==null || computer.cargoSize()==cargoSize);
    }

    private boolean editable() { return computer == null || computer.editable(); }

    private Slot cargoSlot(int index, int offset) {
        int row = index / 4 - offset;
        return new Slot(cargo, index, 170 + index % 4 * 18, 156 + row * 18, Slot.Section.CONTAINER) {
            @Override public boolean isActive() { return row >= 0 && row < 4; }
        };
    }

    // Only the client coordinates change. Every slot keeps its original network index.
    public void scroll(int offset) {
        for (int i = 0; i < cargoSize; i++) {
            var slot = cargoSlot(i, offset);
            slot.index = i;
            slots.set(i, slot);
        }
    }

    public boolean powered() { return stats.get(0) != 0; }
    public int selected() { return stats.get(1); }
    public int energy() { return (stats.get(2) & 0xffff) | stats.get(5) << 16; }
    public int capacity() { return (stats.get(3) & 0xffff) | stats.get(6) << 16; }

    @Override public void broadcastChanges() {
        if (computer != null) {
            for (int i=0;i<3;i++) stats.set(7+i,computer.bayCode(i));
            stats.set(4, computer.tier());
            stats.set(0, computer.powered() ? 1 : 0);
            stats.set(1, computer.selectedSlot());
            int energy = (int)computer.power().stored(), capacity = (int)computer.power().capacity();
            stats.set(2, energy & 0xffff);
            stats.set(3, capacity & 0xffff);
            stats.set(5, energy >>> 16);
            stats.set(6, capacity >>> 16);
        }
        super.broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (computer == null || !stillValid(player)) return false;
        return id == 0 ? computer.toggle() : computer.powered() && super.clickMenuButton(player, id);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index < playerStart ? moveItemStackTo(stack, playerStart, slots.size(), true)
                : moveItemStackTo(stack, 0, cargoSize, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
