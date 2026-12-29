package li.cil.oc.mixin;

import li.cil.oc.world.level.block.entity.PrintEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(BeaconBlockEntity.class)
abstract class BeaconPrintMixin {
    // The vanilla base check knows only block tags. An upgraded print is per block entity.
    @Redirect(method="updateBase",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState opencomputers$base(Level level,BlockPos pos) {
        var state=level.getBlockState(pos);
        return state.getBlock() instanceof li.cil.oc.world.level.block.PrintBlock
                && level.getBlockEntity(pos) instanceof PrintEntity print && print.beaconBase()
                ? Blocks.IRON_BLOCK.defaultBlockState() : state;
    }
}
