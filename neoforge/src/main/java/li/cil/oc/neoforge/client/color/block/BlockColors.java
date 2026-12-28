package li.cil.oc.neoforge.client.color.block;

import li.cil.oc.OpenComputers;
import li.cil.oc.client.color.block.OCBlockColors;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

@EventBusSubscriber(modid = OpenComputers.MOD_ID, value = Dist.CLIENT)
public final class BlockColors {
    @SubscribeEvent
    public static void register(RegisterColorHandlersEvent.BlockTintSources event) {
        OCBlockColors.register(event::register);
    }
}
