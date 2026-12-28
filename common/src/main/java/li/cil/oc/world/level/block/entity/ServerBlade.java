package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.device.Modem;
import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.level.block.entity.RackEntity.Bus;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.HashSet;
import java.util.Set;

/** A case owned and ticked by its rack. Only the rack occupies the world position. */
public final class ServerBlade extends ComputerCaseEntity {
    private final RackEntity rack;
    final ItemStack item;
    public final int bay;
    private boolean running;
    volatile boolean traffic;
    private int networkTicks;
    final Set<ServerPlayer> editors = new HashSet<>();

    // Coalesce packets from every card on this blade into one six-tick activity window.
    boolean tickNetworkLight() {
        if (traffic) {
            traffic = false;
            networkTicks = 6;
        } else if (networkTicks > 0) networkTicks--;
        return running && networkTicks > 0;
    }

    boolean editing() {
        if (editors.isEmpty()) return false;
        editors.removeIf(player -> player.isRemoved() || !(player.containerMenu instanceof CaseMenu menu)
                || !menu.edits(this) || !menu.stillValid(player));
        return !editors.isEmpty();
    }

    public static final int PATCHES = 3;
    private final Bus[] patches = {Bus.NONE, Bus.NONE, Bus.NONE};

    // Number only cards with a wired interface, in socket order.
    private int patchIndex(ItemStack card) {
        int index = 0;
        for (var socket : CaseSocket.values()) {
            var stack = parts.getItem(socket.ordinal());
            if (stack.getItem() instanceof HardwareItem item && (item.type == HardwareItem.Type.MODEM
                    || item.type == HardwareItem.Type.WIRELESS && item.model == 2)) {
                if (stack == card) break;
                index++;
            }
        }
        return Math.min(index, PATCHES);
    }

    public int patch(int index) {
        return index < patchIndex(ItemStack.EMPTY) ? patches[index].ordinal() : -1;
    }

    void patch(Modem modem, ItemStack card) {
        int index = patchIndex(card);
        modem.patch(grid.network, index < PATCHES ? rack.bus(patches[index]) : null);
    }

    public boolean cyclePatch(int index) {
        int route = patch(index);
        if (route < 0) return false;
        var buses = Bus.values();
        patches[index] = buses[(route + 1) % buses.length];
        if (session() != null) session().patchCards(this);
        else updateStandby();
        setChanged();
        return true;
    }

    ServerBlade(RackEntity rack, int bay, ItemStack item) {
        super(rack);
        this.rack = rack;
        this.item = item;
        this.bay = bay;
        item.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(parts.getItems());
        address = RackEntity.address(item);
    }

    // Never register this child as a second world block or remove the rack's grid entry.
    @Override void leave() {
        editors.clear();
        if (grid != null) grid.ticking.remove(this);
        removePort();
        grid = null;
    }

    void pack() {
        item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(parts.getItems()));
    }

    @Override protected void loadAdditional(ValueInput input) {
        running = input.getBooleanOr("running", false);
        var buses = Bus.values();
        for (int i = 0; i < PATCHES; i++)
            patches[i] = buses[Math.clamp(input.getIntOr("patch" + i, Bus.NONE.ordinal()), 0, buses.length - 1)];
        super.loadAdditional(input);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean("running", running);
        for (int i = 0; i < PATCHES; i++) output.putInt("patch" + i, patches[i].ordinal());
        pack();
    }

    @Override public void setChanged() {
        rack.setChanged();
        if (!running) pack();
    }

    @Override public boolean accessible(Player player) {
        return !isRemoved() && port != null && Container.stillValidBlockEntity(rack, player);
    }

    @Override int tier() { return ((HardwareItem) item.getItem()).model; }
    @Override int menuLayout() { return tier() + CaseMenu.RACK; }
    @Override public Component getDisplayName() { return item.getHoverName(); }
    @Override public boolean powered() { return running; }

    @Override public boolean toggle() {
        if (port == null || isRemoved()) return false;
        running = !running;
        if (!running) powerOff();
        traffic = false;
        networkTicks = 0;
        updateStandby();
        setChanged();
        rack.sync();
        return true;
    }
}
