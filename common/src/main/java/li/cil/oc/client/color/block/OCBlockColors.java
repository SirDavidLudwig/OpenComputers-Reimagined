package li.cil.oc.client.color.block;

import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;

import java.util.List;
import java.util.function.BiConsumer;

public final class OCBlockColors {
    private OCBlockColors() {}

    public static void register(BiConsumer<List<BlockTintSource>, Block> register) {
        OCBlocks.CABLES.forEach(cable -> register.accept(List.of(state -> cable.get().tint()), cable.get()));
        OCBlocks.SCREENS.forEach(screen -> register.accept(List.of(state -> tint(screen.get().color)), screen.get()));
        OCBlocks.CASES.forEach(chassis -> {
            var color = OCBlocks.tierColor(chassis.get().tier);
            register.accept(List.of(state -> tint(color)), chassis.get());
        });
    }

    public static int tint(DyeColor color) {
        return 0xff000000 | switch (color) {
            case BLACK -> 0x444444;
            case RED -> 0xb3312c;
            case GREEN -> 0x339911;
            case BROWN -> 0x51301a;
            case BLUE -> 0x6666ff;
            case PURPLE -> 0x7b2fbe;
            case CYAN -> 0x66ffff;
            case LIGHT_GRAY -> 0xababab;
            case GRAY -> 0x666666;
            case PINK -> 0xd88198;
            case LIME -> 0x66ff66;
            case YELLOW -> 0xffff66;
            case LIGHT_BLUE -> 0xaaaaff;
            case MAGENTA -> 0xc354cd;
            case ORANGE -> 0xeb8844;
            case WHITE -> 0xf0f0f0;
        };
    }
}
