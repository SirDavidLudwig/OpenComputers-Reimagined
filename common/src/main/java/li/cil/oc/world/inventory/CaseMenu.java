package li.cil.oc.world.inventory;

import dev.architectury.networking.NetworkManager;
import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.world.level.block.entity.ComputerCaseEntity;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

public final class CaseMenu extends AbstractContainerMenu {
    // Four tiers each for cases, installed servers and unpowered handheld servers.
    public static final int RACK = 4, HAND = 8;
    public record HeldServer(ItemStack stack, int tier) implements ExtendedMenuDataProvider<Integer> {
        @Override public Component getDisplayName() { return stack.getHoverName(); }
        @Override public Integer getExtraData(ServerPlayer player) { return HAND + tier; }
        @Override public StreamCodec<? super RegistryFriendlyByteBuf, Integer> getExtraDataCodec() {
            return ByteBufCodecs.VAR_INT;
        }
        @Override public CaseMenu createMenu(int id, Inventory inventory, Player player) {
            return new CaseMenu(id, inventory, HAND + tier, null, stack);
        }
    }

    private final int partCount;
    private final ItemStack held;
    public final boolean portable;
    public final boolean blade;
    private final ComputerCaseEntity computer;
    private final Player viewer;
    private CaseFrame last;
    private int ticks;
    public final int tier;
    private String error = "";
    private final DataSlot power = DataSlot.standalone();

    public CaseMenu(int id, Inventory inventory, int tier, ComputerCaseEntity computer) {
        this(id, inventory, tier, computer, null);
    }

    private CaseMenu(int id, Inventory inventory, int layout, ComputerCaseEntity computer, ItemStack held) {
        super(OCMenuTypes.COMPUTER_CASE.get(), id);
        this.computer = computer;
        this.held = held;
        portable = layout > HAND;
        blade = layout > RACK;
        tier = layout - (portable ? HAND : blade ? RACK : 0);
        partCount = blade ? CaseSocket.values().length : CaseSocket.CASE_SLOTS;
        viewer = inventory.player;
        var parts = computer == null ? new SimpleContainer(partCount) {
            @Override public void setChanged() {
                super.setChanged();
                if (held != null) held.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(getItems()));
            }
        } : computer.inventory();
        if (held != null) {
            held.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(parts.getItems());
        }
        addDataSlot(power);
        for (var socket : CaseSocket.values()) {
            if (socket.ordinal() >= partCount) break;
            addSlot(new Slot(parts, socket.ordinal(), socket.x(blade), socket.y(blade), Slot.Section.CONTAINER) {
                @Override public boolean isActive() { return socket.limit(CaseMenu.this.tier, blade) > 0; }
                @Override public boolean mayPlace(ItemStack stack) { return editable() && socket.accepts(stack, CaseMenu.this.tier, blade); }
                @Override public boolean mayPickup(Player player) {
                    return editable() && stillValid(player) &&
                            (computer == null || socket != CaseSocket.EEPROM || computer.prepareChip());
                }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addStandardInventorySlots(inventory, 8, 84);
    }

    public boolean edits(ComputerCaseEntity target) { return computer == target; }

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

    @Override public void clicked(int index, int button, ContainerInput input, Player player) {
        if (portable) {
            int selected = player.getInventory().getSelectedSlot();
            if (!stillValid(player) || input == ContainerInput.SWAP && button == selected
                    || index >= partCount && index < slots.size() && getSlot(index).getContainerSlot() == selected) return;
        }
        super.clicked(index, button, input, player);
    }

    @Override public boolean stillValid(Player player) {
        if (held != null) return player == viewer && player.mayBuild() && !player.isSpectator()
                && !held.isEmpty() && player.getMainHandItem() == held;
        return computer == null || (player.mayBuild() && !player.isSpectator()
                && computer.accessible(player));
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
        if (!(index < partCount ? moveItemStackTo(stack, partCount, slots.size(), true)
                            : moveItemStackTo(stack, 0, partCount, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }
}
