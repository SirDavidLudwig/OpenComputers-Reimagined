package li.cil.oc.mixin;

import li.cil.oc.world.level.block.CableBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockEntity.class)
abstract class LegacyCableMixin {
    // Previously cables and keyboards shared the wire type. Only keyboards have persistent data.
    @Inject(method = "loadStatic", at = @At("HEAD"), cancellable = true)
    private static void opencomputers$skipCable(BlockPos pos, BlockState state, CompoundTag tag,
                                               HolderGetter.Provider registries, CallbackInfoReturnable<BlockEntity> result) {
        if (state.getBlock() instanceof CableBlock && tag.getStringOr("id", "").equals("opencomputers:wire"))
            result.setReturnValue(null);
    }
}
