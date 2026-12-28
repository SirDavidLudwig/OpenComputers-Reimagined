package li.cil.oc.mixin;

import li.cil.oc.world.level.block.CableBlock;
import li.cil.oc.world.level.block.entity.CableNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class CableEditMixin {
    // Block callbacks are skipped by silent edits, including structure placement.
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void opencomputers$changed(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> result) {
        var old = result.getReturnValue();
        if (old == null || old.getBlock() == state.getBlock() ||
                !(old.getBlock() instanceof CableBlock || state.getBlock() instanceof CableBlock)) return;
        var chunk = (LevelChunk) (Object) this;
        if (!chunk.getLevel().isClientSide()) CableNetwork.get(chunk.getLevel()).changed(chunk, pos, chunk.getBlockState(pos));
    }
}
