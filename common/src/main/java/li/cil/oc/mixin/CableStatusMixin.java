package li.cil.oc.mixin;

import li.cil.oc.world.level.block.entity.CableNetwork;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkMap.class)
abstract class CableStatusMixin {
    @Shadow @Final private ServerLevel level;

    // A chunk can become inaccessible and return without ever firing an unload event.
    @Inject(method = "onFullChunkStatusChange", at = @At("TAIL"))
    private void opencomputers$status(ChunkPos pos, FullChunkStatus status, CallbackInfo callback) {
        CableNetwork.get(level).available(pos, status.isOrAfter(FullChunkStatus.FULL));
    }
}
