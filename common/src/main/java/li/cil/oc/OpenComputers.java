package li.cil.oc;

import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import li.cil.oc.client.OpenComputersClient;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.network.protocol.common.custom.TerminalFrame;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.inventory.OCMenuTypes;
import li.cil.oc.world.item.OCCreativeModeTabs;
import li.cil.oc.world.item.OCItems;
import li.cil.oc.world.item.crafting.OCRecipeSerializers;
import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.world.level.block.entity.Analyzer;
import li.cil.oc.world.level.block.entity.LevelComputers;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OpenComputers {
    public static final String MOD_ID = "opencomputers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private OpenComputers() {}

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    public static void init() {
        LevelComputers.register();
        OCBlocks.register();
        OCItems.register();
        OCBlockEntityTypes.register();
        li.cil.oc.world.entity.OCEntityTypes.register();
        OCMenuTypes.register();
        OCRecipeSerializers.register();
        OCCreativeModeTabs.register();

        CaseFrame.register();
        TerminalFrame.register();
        CaseSignal.register();
        Analyzer.register();
        if (Platform.getEnvironment() == Env.CLIENT) OpenComputersClient.init();

        LOGGER.info("Initialized OpenComputers Reimagined for Minecraft {}", Platform.getMinecraftVersion());
    }
}
