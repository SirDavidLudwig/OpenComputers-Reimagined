package li.cil.oc.world.item;

import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.world.inventory.CaseMenu;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import li.cil.oc.world.level.block.RackBlock;
import li.cil.oc.world.level.block.entity.RackEntity;
import li.cil.oc.world.level.block.entity.TerminalServer;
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
    public enum Type { CPU, APU, RAM, GPU, DATA, INTERNET, DEBUG, MODEM, WIRELESS, LINKED, REDSTONE, EEPROM, HDD, FLOPPY, INSTALLER, SERVER, BUS, RACK_DRIVE, TERMINAL_SERVER, REMOTE }

    public final Type type;
    public final int model;

    public HardwareItem(Properties properties, Type type, int model) {
        super(properties.stacksTo(type == Type.LINKED ? 2 : 1));
        this.type = type;
        this.model = model;
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (type == Type.REMOTE && hand == InteractionHand.MAIN_HAND && !player.isShiftKeyDown()
                && player.mayBuild() && !player.isSpectator()) {
            if (player instanceof ServerPlayer server) TerminalServer.open(server);
            return InteractionResult.SUCCESS;
        }
        if (type != Type.SERVER || hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown()
                || !player.mayBuild() || player.isSpectator()) return super.use(level, player, hand);
        if (player instanceof ServerPlayer server)
            MenuRegistry.openExtendedMenu(server, new CaseMenu.HeldServer(player.getMainHandItem(), model));
        return InteractionResult.SUCCESS;
    }

    // Crouching with an item skips the block's interaction and calls the item instead.
    @Override public InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        var stack = context.getItemInHand();
        if (player == null || !context.isSecondaryUseActive() || !DiskDriveEntity.accepts(stack)
                || !player.mayBuild() || player.isSpectator()) return InteractionResult.PASS;
        var level = context.getLevel();
        var entity = level.getBlockEntity(context.getClickedPos());
        DiskDriveEntity drive;
        if (entity instanceof DiskDriveEntity external) drive = external;
        else if (entity instanceof RackEntity rack) {
            int bay = RackBlock.bay(context.getClickedBlockState(), context.getClickedPos(), context.getClickedFace(), context.getClickLocation());
            if (bay < 0 || (rack.lights() & (RackEntity.DRIVE << bay)) == 0) return InteractionResult.PASS;
            drive = rack.drive(bay);
        } else return InteractionResult.PASS;
        if (!level.isClientSide() && drive != null && (drive.inventory().isEmpty() || drive.eject(0))) {
            // Creative restores the original stack count. Transfer the disk without duplicating its ID.
            player.setItemInHand(context.getHand(), stack.copyWithCount(stack.getCount() - 1));
            drive.inventory().setItem(0, stack.copyWithCount(1));
        }
        return InteractionResult.SUCCESS;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                          Consumer<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, lines, flag);
        if (processor()) {
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.architecture", "Architecture: %s",
                    Component.literal("Lua 5.3").withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
        }
        if (processor() || type == Type.BUS) {
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.components", "Max components: %s",
                    Cpu.values()[type == Type.BUS ? model : tier()].maxComponents).withStyle(ChatFormatting.GRAY));
        }
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        var tag = data.copyTag();
        var address = tag.getStringOr("oc_id", "");
        if (ADDRESS.matcher(address).matches())
            lines.accept(Component.literal(abbreviate(address)).withStyle(ChatFormatting.DARK_GRAY));
        if (type == Type.LINKED) tag.read("oc_channel", net.minecraft.core.UUIDUtil.CODEC).ifPresent(id ->
                lines.accept(Component.translatable("tooltip.opencomputers.channel", abbreviate(id.toString()))
                        .withStyle(ChatFormatting.GRAY)));
    }

    private static final java.util.regex.Pattern ADDRESS = java.util.regex.Pattern.compile(
            "(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private static String abbreviate(String address) { return address.substring(0, 13) + "..."; }

    public static UUID channel(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return data.copyTag().read("oc_channel", net.minecraft.core.UUIDUtil.CODEC).orElse(new UUID(0, 0));
    }

    public boolean processor() { return type == Type.CPU || type == Type.APU; }

    public int tier() {
        return switch (type) {
            case APU -> Math.min(3, model + 1);
            case RAM -> (model + 1) / 2;
            case BUS -> Math.min(3, model);
            default -> model;
        };
    }
}
