package li.cil.oc.world.item;

import li.cil.oc.world.level.block.entity.TabletComputer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

public final class PortableItem extends Item {
    public final boolean drone;

    @Override public InteractionResult useOn(net.minecraft.world.item.context.UseOnContext context) {
        if (drone) return li.cil.oc.world.level.block.entity.DroneEntity.deploy(context);
        if (context.getHand()==InteractionHand.MAIN_HAND && context.getPlayer() instanceof ServerPlayer player
                && !player.isShiftKeyDown() && TabletComputer.scan(player,context.getClickedPos())) return InteractionResult.SUCCESS;
        var player = context.getPlayer();
        return player==null ? InteractionResult.PASS : use(context.getLevel(),player,context.getHand());
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (drone || hand != InteractionHand.MAIN_HAND || player.isSpectator() || !player.mayBuild())
            return InteractionResult.PASS;
        if (player instanceof ServerPlayer server) TabletComputer.use(server,player.getMainHandItem());
        return InteractionResult.SUCCESS;
    }

    PortableItem(Properties properties, boolean drone) {
        super(properties.stacksTo(1));
        this.drone = drone;
    }
}
