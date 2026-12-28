package li.cil.oc.neoforge.client.color.block;

import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.OCBlocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

import java.util.List;

@EventBusSubscriber(modid = OpenComputers.MOD_ID, value = Dist.CLIENT)
public final class CableColors {
    @SubscribeEvent
    public static void register(RegisterColorHandlersEvent.BlockTintSources event) {
        OCBlocks.CABLES.forEach(cable -> event.register(List.of(state -> cable.get().tint()), cable.get()));
    }
}
