package li.cil.oc;

import dev.architectury.platform.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OpenComputers {
    public static final String MOD_ID = "opencomputers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private OpenComputers() {}

    public static void init() {
        LOGGER.info("Initializing OpenComputers Reimagined for Minecraft {}", Platform.getMinecraftVersion());
    }
}
