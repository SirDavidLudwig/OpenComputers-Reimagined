package li.cil.oc.world.level.block.entity;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;

public final class RackDrive extends DiskDriveEntity {
    private final RackEntity rack;
    public final int bay;
    final ItemStack item;

    RackDrive(RackEntity rack, int bay, ItemStack item) {
        super(rack);
        this.rack = rack;
        this.bay = bay;
        this.item = item;
        address = RackEntity.address(item);
        item.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(slot.getItems());
    }

    @Override public void setChanged() {
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.putString("oc_id", address.toString()));
        item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slot.getItems()));
        rack.setChanged();
    }

    @Override public boolean accessible(Player player) {
        return !isRemoved() && port != null && Container.stillValidBlockEntity(rack, player);
    }

    @Override public Component getDisplayName() { return item.getHoverName(); }
}
