package li.cil.oc.world.item;

import li.cil.oc.world.level.block.NetSplitterBlock;
import li.cil.oc.world.level.block.ScreenBlock;
import li.cil.oc.world.level.block.SurveyBlock;
import li.cil.oc.world.level.block.WaypointBlock;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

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
        if (player == null || player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos))
            return InteractionResult.PASS;
        if (state.getBlock() instanceof SurveyBlock.Projector && face.getAxis().isVertical()) {
            var turn = face.getStepY() > 0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90;
            state = state.setValue(FACING,turn.rotate(state.getValue(FACING)));
        } else if (state.getBlock() instanceof NetSplitterBlock) {
            state = state.cycle(PipeBlock.PROPERTY_BY_DIRECTION.get(face));
        } else if (state.getBlock() instanceof WaypointBlock) {
            state = state.setValue(DirectionalBlock.FACING, face);
        } else if (state.getBlock() instanceof ScreenBlock && ScreenBlock.canRotate(state, face)) {
            state = ScreenBlock.rotatePanel(state, face);
        } else return InteractionResult.PASS;
        if (!level.isClientSide()) level.setBlockAndUpdate(pos, state);
        return InteractionResult.SUCCESS;
    }
}
