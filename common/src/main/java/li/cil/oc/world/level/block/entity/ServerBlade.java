package li.cil.oc.world.level.block.entity;

import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.UUID;

/** A case owned and ticked by its rack. Only the rack occupies the world position. */
public final class ServerBlade extends ComputerCaseEntity {
    private final RackEntity rack;
    final ItemStack item;
    public final int bay;
    private boolean running;

    ServerBlade(RackEntity rack, int bay, ItemStack item) {
        super(rack);
        this.rack = rack;
        this.item = item;
        this.bay = bay;
        item.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(parts.getItems());
        var tag = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (tag.contains("oc_id")) {
            try { address = UUID.fromString(tag.getStringOr("oc_id", "")); }
            catch (IllegalArgumentException ignored) { /* Keep the new address. */ }
        }
        CustomData.update(DataComponents.CUSTOM_DATA, item, data -> data.putString("oc_id", address.toString()));
    }

    void mount() {
        setLevel(rack.getLevel());
        clearRemovalFlag();
        grid = rack.grid;
        active = rack.active;
        port = createPort();
        updateStandby();
        sample();
    }

    // Never register this child as a second world block or remove the rack's grid entry.
    @Override void leave() {
        if (grid != null) grid.ticking.remove(this);
        removePort();
        grid = null;
    }

    void pack() {
        item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(parts.getItems()));
    }

    @Override protected void loadAdditional(ValueInput input) {
        running = input.getBooleanOr("running", false);
        super.loadAdditional(input);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean("running", running);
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
        updateStandby();
        setChanged();
        rack.sync();
        return true;
    }
}
