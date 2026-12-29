package li.cil.oc.world.level.block.entity.fabric;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.entity.FakePlayer;

public final class RobotCargoImpl {
    private RobotCargoImpl() {}

    public static boolean canClear(ServerPlayer actor, BlockPos pos, BlockState state) {
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(actor.level(), actor, pos, state, null);
    }

    public static ServerPlayer createPlayer(ServerLevel level, GameProfile profile) {
        return new FakePlayer(level, profile) {
            // Simulated players do not receive vanilla player ticks.
            @Override public float getAttackStrengthScale(float partialTick) { return 1; }

            // These callbacks normally run in the server packet handler.
            @Override public void attack(Entity target) {
                if (AttackEntityCallback.EVENT.invoker().interact(this, level(), InteractionHand.MAIN_HAND, target, null)
                        == InteractionResult.PASS) super.attack(target);
            }

            @Override public InteractionResult interactOn(Entity target, InteractionHand hand, Vec3 point) {
                var result = UseEntityCallback.EVENT.invoker().interact(this, level(), hand, target, null);
                return result == InteractionResult.PASS ? super.interactOn(target, hand, point) : result;
            }
        };
    }
}
