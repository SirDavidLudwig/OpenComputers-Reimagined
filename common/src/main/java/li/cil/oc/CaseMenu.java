package li.cil.oc;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.core.device.TextScreen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

final class CaseMenu extends AbstractContainerMenu {
    private static final int PARTS = CaseSocket.values().length;
    private final ComputerCaseEntity computer;
    private final Player viewer;
    private CaseFrame last;
    private boolean watching;
    private int ticks;
    final int tier;
    TextScreen display;
    String error = "";
    private final DataSlot power = DataSlot.standalone();

    CaseMenu(int id, Inventory inventory, int tier, ComputerCaseEntity computer) {
        super(OpenComputers.CASE_MENU.get(), id);
        this.computer = computer;
        this.tier = tier;
        viewer = inventory.player;
        var parts = computer == null ? new SimpleContainer(PARTS) : computer.parts;
        addDataSlot(power);
        for (var socket : CaseSocket.values()) {
            int i = socket.ordinal();
            addSlot(new Slot(parts, i, 21 + i % 5 * 38, 29 + i / 5 * 32, Slot.Section.CONTAINER) {
                @Override public boolean isActive() { return socket.limit(tier) > 0; }
                @Override public boolean mayPlace(ItemStack stack) { return !powered() && socket.accepts(stack, tier); }
                @Override public boolean mayPickup(Player player) { return !powered() && stillValid(player); }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 24, 120);
    }

    boolean powered() { return computer == null ? power.get() != 0 : computer.powered(); }

    @Override public void broadcastChanges() {
        if (computer != null) power.set(powered() ? 1 : 0);
        super.broadcastChanges();
        if (computer == null || !(viewer instanceof ServerPlayer player) || player.containerMenu != this
                || !stillValid(player) || ++ticks % 4 != 0) return;
        var frame = CaseFrame.capture(containerId, computer.error(), watching ? computer.screen() : null);
        if (last != null && frame.error().equals(last.error()) && Arrays.equals(frame.data(), last.data())) return;
        NetworkManager.sendToPlayer(player, frame);
        last = frame;
    }

    void receive(CaseFrame frame) {
        display = frame.screen();
        error = frame.error();
    }

    @Override public boolean stillValid(Player player) {
        return computer == null || (player.mayBuild() && !player.isSpectator()
                && Container.stillValidBlockEntity(computer, player));
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (computer == null || !stillValid(player)) return false;
        if (id == 0) return computer.toggle();
        if (id == 1 || id == 2) {
            watching = id == 1;
            return true;
        }
        return computer.key(id);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || powered() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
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
