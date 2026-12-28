package li.cil.oc.world.level.block.entity.fabric;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.entity.FakePlayer;

public final class RobotCargoImpl {
    private RobotCargoImpl() {}

    public static boolean canClear(ServerPlayer actor, BlockPos pos, BlockState state) {
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(actor.level(), actor, pos, state, null);
    }

    public static ServerPlayer createPlayer(ServerLevel level, GameProfile profile) {
        return new FakePlayer(level, profile) {};
    }
}
