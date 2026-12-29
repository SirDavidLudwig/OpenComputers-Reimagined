package li.cil.oc.mixin;

import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the same mining state and crack stage that vanilla sends to nearby players. */
@Mixin(ServerPlayerGameMode.class)
public interface MiningProgress {
    @Accessor("isDestroyingBlock") boolean opencomputers$isMining();
    @Accessor("lastSentState") int opencomputers$crackStage();
}
