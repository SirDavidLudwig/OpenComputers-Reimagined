package li.cil.oc.neoforge;

import li.cil.oc.OpenComputers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

import java.util.List;

@EventBusSubscriber(modid = OpenComputers.MOD_ID, value = Dist.CLIENT)
public final class CableColors {
    @SubscribeEvent
    public static void register(RegisterColorHandlersEvent.BlockTintSources event) {
        OpenComputers.CABLES.forEach(cable -> event.register(List.of(state -> cable.get().tint()), cable.get()));
    }
}
