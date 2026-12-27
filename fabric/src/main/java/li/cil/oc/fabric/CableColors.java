package li.cil.oc.fabric;

import li.cil.oc.OpenComputers;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;

import java.util.List;

public final class CableColors implements ClientModInitializer {
    @Override public void onInitializeClient() {
        OpenComputers.CABLES.forEach(cable -> BlockColorRegistry.register(
                List.of(state -> cable.get().tint()), cable.get()));
    }
}
