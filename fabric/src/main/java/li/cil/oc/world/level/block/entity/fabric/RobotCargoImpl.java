package li.cil.oc.world.level.block.entity.fabric;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.entity.FakePlayer;

public final class RobotCargoImpl {
    private RobotCargoImpl() {}

    public static ServerPlayer createPlayer(ServerLevel level, GameProfile profile) {
        return new FakePlayer(level, profile) {};
    }
}
