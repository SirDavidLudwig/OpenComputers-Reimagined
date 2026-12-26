package li.cil.oc;

import li.cil.oc.core.runtime.MachineHardware.Cpu;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

final class HardwareItem extends Item {
    enum Type { CPU, RAM, GPU, MODEM, EEPROM, HDD, FLOPPY, INSTALLER }

    final Type type;
    final int model;

    HardwareItem(Properties properties, Type type, int model) {
        super(properties.stacksTo(1));
        this.type = type;
        this.model = model;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                          Consumer<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, lines, flag);
        if (type == Type.CPU) {
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.architecture", "Architecture: %s",
                    Component.literal("Lua 5.3").withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
            lines.accept(Component.translatableWithFallback("tooltip.opencomputers.cpu.components", "Max components: %s",
                    Cpu.values()[model].maxComponents).withStyle(ChatFormatting.GRAY));
        }
    }

    int tier() { return type == Type.RAM ? (model + 1) / 2 : model; }
}
