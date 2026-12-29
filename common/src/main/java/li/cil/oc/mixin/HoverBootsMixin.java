package li.cil.oc.mixin;

import li.cil.oc.world.item.HoverBoots;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class HoverBootsMixin {
    @Inject(method="jumpFromGround",at=@At("TAIL"))
    private void boostJump(CallbackInfo ci) {
        if ((Object)this instanceof Player player && HoverBoots.use(player,10)) {
            double scale=player.isSprinting() ? 1.5 : 1;
            player.setDeltaMovement(player.getDeltaMovement().multiply(scale,1,scale).add(0,0.4,0));
        }
    }

    @Inject(method="tick",at=@At("TAIL"))
    private void hover(CallbackInfo ci) {
        if ((Object)this instanceof Player player) HoverBoots.tick(player);
    }

    @ModifyVariable(method="calculateFallDamage",at=@At("HEAD"),argsOnly=true,ordinal=0)
    private double cushion(double distance) {
        return distance>3 && (Object)this instanceof Player player && HoverBoots.use(player,10)
                ? distance*0.3 : distance;
    }
}
