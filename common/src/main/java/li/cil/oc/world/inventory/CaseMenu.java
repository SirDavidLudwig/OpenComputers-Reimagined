package li.cil.oc.world.inventory;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.world.level.block.entity.ComputerCaseEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class CaseMenu extends AbstractContainerMenu {
    private static final int PARTS = CaseSocket.values().length;
    private final ComputerCaseEntity computer;
    private final Player viewer;
    private CaseFrame last;
    private int ticks;
    public final int tier;
    private String error = "";
    private final DataSlot power = DataSlot.standalone();

    public CaseMenu(int id, Inventory inventory, int tier, ComputerCaseEntity computer) {
        super(OCMenuTypes.COMPUTER_CASE.get(), id);
        this.computer = computer;
        this.tier = tier;
        viewer = inventory.player;
        var parts = computer == null ? new SimpleContainer(PARTS) : computer.inventory();
        addDataSlot(power);
        for (var socket : CaseSocket.values()) {
            addSlot(new Slot(parts, socket.ordinal(), socket.x, socket.y, Slot.Section.CONTAINER) {
                @Override public boolean isActive() { return socket.limit(tier) > 0; }
                @Override public boolean mayPlace(ItemStack stack) { return editable() && socket.accepts(stack, tier); }
                @Override public boolean mayPickup(Player player) {
                    return editable() && stillValid(player) &&
                            (computer == null || socket != CaseSocket.EEPROM || computer.prepareChip());
                }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 84);
    }

    private boolean editable() { return computer == null || computer.editable(); }

    public String error() { return error; }
    public void setError(String error) { this.error = error; }

    public boolean powered() { return computer == null ? power.get() != 0 : computer.powered(); }

    @Override public void broadcastChanges() {
        if (computer != null) power.set(powered() ? 1 : 0);
        super.broadcastChanges();
        if (computer == null || !(viewer instanceof ServerPlayer player) || player.containerMenu != this
                || !stillValid(player) || ++ticks % 4 != 0) return;
        var frame = new CaseFrame(containerId, computer.error());
        if (frame.equals(last)) return;
        NetworkManager.sendToPlayer(player, frame);
        last = frame;
    }

    @Override public boolean stillValid(Player player) {
        return computer == null || (player.mayBuild() && !player.isSpectator()
                && Container.stillValidBlockEntity(computer, player));
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        return id == 0 && computer != null && stillValid(player) && computer.toggle();
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || !editable() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = getSlot(index);
        var stack = slot.getItem();
        if (stack.isEmpty() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var copy = stack.copy();
        if (!(index < PARTS ? moveItemStackTo(stack, PARTS, slots.size(), true)
                            : moveItemStackTo(stack, 0, PARTS, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
