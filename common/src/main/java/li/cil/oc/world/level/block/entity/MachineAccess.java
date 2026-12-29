package li.cil.oc.world.level.block.entity;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class MachineAccess {
    final WiredEntity device;
    private ServerPlayer actor;

    MachineAccess(WiredEntity device) { this.device = device; }

    boolean allowed(BlockPos pos) {
        var level = (ServerLevel)device.getLevel();
        if (!device.active || device.isRemoved() || !level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        if (actor == null) actor = RobotCargo.createPlayer(level,new GameProfile(device.port.address(),"[Machine]"));
        actor.setPos(Vec3.atCenterOf(device.getBlockPos()));
        return actor.mayBuild() && !actor.isCreative() && !actor.isSpectator() && level.mayInteract(actor,pos);
    }

    boolean canRemove(BlockPos pos,BlockState state) {
        return allowed(pos) && RobotCargo.canClear(actor,pos,state) && device.getLevel().getBlockState(pos)==state;
    }

    Container inventory(BlockPos pos) {
        if (!allowed(pos) || !(device.getLevel().getBlockEntity(pos) instanceof Container inv)
                || !inv.stillValid(actor) || inv instanceof BaseContainerBlockEntity base && !base.canOpen(actor)) return null;
        return inv;
    }
}
