package li.cil.oc.world.item;

import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.world.level.block.DiskDriveBlock;
import li.cil.oc.world.level.block.entity.DiskDriveEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;

import java.util.UUID;
import java.util.function.Consumer;

public final class HardwareItem extends Item {
    public enum Type { CPU, RAM, GPU, MODEM, WIRELESS, LINKED, REDSTONE, EEPROM, HDD, FLOPPY, INSTALLER }

    public final Type type;
    public final int model;

    public HardwareItem(Properties properties, Type type, int model) {
        super(properties.stacksTo(type == Type.LINKED ? 2 : 1));
        this.type = type;
        this.model = model;
    }

    // Crouching with an item skips the block's interaction and calls the item instead.
    @Override public InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        var stack = context.getItemInHand();
        if (player == null || !context.isSecondaryUseActive() || !DiskDriveEntity.accepts(stack)
                || !player.mayBuild() || player.isSpectator()
                || !(context.getClickedBlockState().getBlock() instanceof DiskDriveBlock)) return InteractionResult.PASS;
        var level = context.getLevel();
        if (!level.isClientSide() && level.getBlockEntity(context.getClickedPos()) instanceof DiskDriveEntity drive
                && (drive.inventory().isEmpty() || drive.eject(0))) {
            // Creative restores the original stack count. Transfer the disk without duplicating its ID.
            player.setItemInHand(context.getHand(), stack.copyWithCount(stack.getCount() - 1));
            drive.inventory().setItem(0, stack.copyWithCount(1));
        }
        return InteractionResult.SUCCESS;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                          Consumer<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, lines, flag);
        if (type == Type.LINKED) {
            lines.accept(Component.translatable("tooltip.opencomputers.channel",
                    channel(stack).toString().substring(0, 8)).withStyle(ChatFormatting.GRAY));
        }
        if (type == Type.CPU) {
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.architecture", "Architecture: %s",
                    Component.literal("Lua 5.3").withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.components", "Max components: %s",
                    Cpu.values()[model].maxComponents).withStyle(ChatFormatting.GRAY));
        }
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        var address = data.copyTag().getStringOr("oc_id", "");
        if (address.length() != 36) return;
        try {
            if (UUID.fromString(address).toString().equalsIgnoreCase(address))
                lines.accept(Component.literal(address.substring(0, 13) + "...").withStyle(ChatFormatting.DARK_GRAY));
        } catch (IllegalArgumentException invalid) {
            // Malformed item data has no usable component address.
        }
    }

    public static UUID channel(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return data.copyTag().read("oc_channel", net.minecraft.core.UUIDUtil.CODEC).orElse(new UUID(0, 0));
    }

    public int tier() { return type == Type.RAM ? (model + 1) / 2 : model; }
}
