package li.cil.oc.world.item;

import dev.architectury.registry.CreativeTabRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.world.level.block.entity.PrintModel;
import li.cil.oc.world.level.block.entity.WorkshopEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCCreativeModeTabs {
    private OCCreativeModeTabs() {}

    public static void register() {
        var tabs = DeferredRegister.create(MOD_ID, Registries.CREATIVE_MODE_TAB);
        tabs.register("main", () -> CreativeTabRegistry.create(builder -> builder
                .title(Component.translatable("itemGroup.opencomputers"))
                .icon(() -> OCBlocks.CASES.getFirst().get().asItem().getDefaultInstance())
                .displayItems((parameters, output) -> OCItems.ITEMS.forEach(item -> {
                    if (item.get() == OCBlocks.PRINT.get().asItem()) output.accept(PrintModel.sample());
                    else if (item.get() == OCBlocks.MICROCONTROLLER.get().asItem()) output.accept(WorkshopEntity.sampleController());
                    else if (item.get() instanceof PortableItem portable) output.accept(WorkshopEntity.samplePortable(portable.drone));
                    else output.accept(item.get());
                }))));
        tabs.register();
        CreativeTabRegistry.appendStack(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                Identifier.withDefaultNamespace("redstone_blocks")), () -> OCBlocks.CASES.getFirst().get().asItem().getDefaultInstance());
    }
}
