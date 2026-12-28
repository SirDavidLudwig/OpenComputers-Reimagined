package li.cil.oc.fabric.client.color.block;

import li.cil.oc.world.level.block.OCBlocks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;

import java.util.List;

public final class CableColors implements ClientModInitializer {
    @Override public void onInitializeClient() {
        OCBlocks.CABLES.forEach(cable -> BlockColorRegistry.register(
                List.of(state -> cable.get().tint()), cable.get()));
    }
}
