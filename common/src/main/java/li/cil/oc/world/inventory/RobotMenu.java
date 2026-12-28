package li.cil.oc.world.inventory;

import li.cil.oc.world.level.block.entity.RobotComputer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import static li.cil.oc.world.level.block.entity.RobotComputer.CARGO_SIZE;

public final class RobotMenu extends TerminalMenu {
    public static final int MAX_SCROLL = Math.ceilDiv(CARGO_SIZE, 4) - 4;
    private static final CaseSocket[] SOCKETS = {CaseSocket.CARD2, CaseSocket.CARD3, CaseSocket.FLOPPY};
    private static final int PLAYER = CARGO_SIZE + 1 + SOCKETS.length;
    private final SimpleContainerData stats = new SimpleContainerData(4);
    private final RobotComputer computer;
    private final Container cargo;

    public RobotMenu(int id, Inventory inventory, RobotComputer computer) {
        super(OCMenuTypes.ROBOT.get(), id, computer == null ? null : computer.terminal, inventory.player);
        this.computer = computer;
        addDataSlots(stats);
        cargo = computer == null ? new SimpleContainer(CARGO_SIZE + 1) : computer.cargo();
        for (int i = 0; i < CARGO_SIZE; i++) addSlot(cargoSlot(i, 0));
        addSlot(new Slot(cargo, CARGO_SIZE, 170, 232, Slot.Section.CONTAINER) {
            @Override public int getMaxStackSize() { return 1; }
        });
        var parts = computer == null ? new SimpleContainer(CaseSocket.CASE_SLOTS) : computer.inventory();
        for (int i = 0; i < SOCKETS.length; i++) {
            var socket = SOCKETS[i];
            addSlot(new Slot(parts, socket.ordinal(), 188 + i * 18, 232, Slot.Section.CONTAINER) {
                @Override public int getMaxStackSize() { return 1; }
                @Override public boolean mayPlace(ItemStack stack) { return editable() && socket.accepts(stack, 3); }
                @Override public boolean mayPickup(Player player) { return editable() && stillValid(player); }
            });
        }
        addStandardInventorySlots(inventory, 6, 174);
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
        for (int i = 0; i < CARGO_SIZE; i++) {
            var slot = cargoSlot(i, offset);
            slot.index = i;
            slots.set(i, slot);
        }
    }

    public boolean powered() { return stats.get(0) != 0; }
    public int selected() { return stats.get(1); }
    public int energy() { return stats.get(2); }
    public int capacity() { return stats.get(3); }

    @Override public void broadcastChanges() {
        if (computer != null) {
            stats.set(0, computer.powered() ? 1 : 0);
            stats.set(1, computer.selectedSlot());
            stats.set(2, (int)computer.power().stored());
            stats.set(3, (int)computer.power().capacity());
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
        if (!(index < PLAYER ? moveItemStackTo(stack, PLAYER, slots.size(), true)
                : moveItemStackTo(stack, 0, CARGO_SIZE, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
