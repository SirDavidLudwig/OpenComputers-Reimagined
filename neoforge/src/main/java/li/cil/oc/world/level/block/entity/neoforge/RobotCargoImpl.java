package li.cil.oc.world.level.block.entity.neoforge;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.CommonHooks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;

public final class RobotCargoImpl {
    private RobotCargoImpl() {}

    public static boolean canClear(ServerPlayer actor, BlockPos pos, BlockState state) {
        return !CommonHooks.fireBlockBreak(actor.level(), actor.gameMode.getGameModeForPlayer(), actor, pos, state).isCanceled();
    }

    public static ServerPlayer createPlayer(ServerLevel level, GameProfile profile) {
        return new FakePlayer(level, profile) {
            // Simulated players do not receive vanilla player ticks.
            @Override public float getAttackStrengthScale(float partialTick) { return 1; }
        };
    }
}
