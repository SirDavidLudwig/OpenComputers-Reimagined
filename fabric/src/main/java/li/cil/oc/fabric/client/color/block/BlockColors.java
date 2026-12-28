package li.cil.oc.fabric.client.color.block;

import li.cil.oc.client.color.block.OCBlockColors;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;

public final class BlockColors implements ClientModInitializer {
    @Override public void onInitializeClient() {
        OCBlockColors.register(BlockColorRegistry::register);
    }
}
