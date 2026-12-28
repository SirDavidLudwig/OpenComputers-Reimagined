package li.cil.oc.world.item;

import li.cil.oc.world.level.block.ScreenBlock;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

public final class WrenchItem extends Item {
    public WrenchItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        var player = context.getPlayer();
        var state = context.getClickedBlockState();
        var face = context.getClickedFace();
        if (player == null || player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)
                || !(state.getBlock() instanceof ScreenBlock) || !ScreenBlock.canRotate(state, face))
            return InteractionResult.PASS;
        if (!level.isClientSide()) level.setBlockAndUpdate(pos, ScreenBlock.rotatePanel(state, face));
        return InteractionResult.SUCCESS;
    }
}
