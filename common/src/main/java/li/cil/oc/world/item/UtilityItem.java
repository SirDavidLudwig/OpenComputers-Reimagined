package li.cil.oc.world.item;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import li.cil.oc.world.level.block.entity.Nanomachines;

public final class UtilityItem extends Item {
    public enum Kind { MANUAL, DEBUGGER, PICKER, MFU, PRESENT, NANO }
    public final Kind kind;
    UtilityItem(Properties properties,Kind kind) {
        super(properties);
        this.kind=kind;
    }

    public static boolean is(ItemStack stack, Kind kind) {
        return stack.getItem() instanceof UtilityItem item && item.kind==kind;
    }

    public static boolean inspect(Player player,InteractionHand hand,BlockPos pos,net.minecraft.core.Direction side) {
        var stack=player.getItemInHand(hand);
        if (player.isSpectator() || !(is(stack,Kind.DEBUGGER) || is(stack,Kind.PICKER))) return false;
        var level=player.level();
        if (!level.isLoaded(pos) || !level.mayInteract(player,pos)) return false;
        if (is(stack,Kind.PICKER)) {
            if (level.isClientSide()) li.cil.oc.client.OpenComputersClient.pickTexture(player,pos,side);
        } else if (player instanceof ServerPlayer server) {
            li.cil.oc.world.level.block.entity.Analyzer.debug(server,pos,side);
        }
        return true;
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        var pos=context.getClickedPos();
        var level=context.getLevel();
        if (player==null || player.isSpectator() || !player.mayBuild() || !level.isLoaded(pos)
                || !level.mayInteract(player,pos)) return InteractionResult.PASS;
        if (inspect(player,context.getHand(),pos,context.getClickedFace())) return InteractionResult.SUCCESS;
        if (kind==Kind.MFU && player.isShiftKeyDown()) {
            if (!level.isClientSide()) {
                CustomData.update(DataComponents.CUSTOM_DATA,context.getItemInHand(),tag->{
                    tag.store("target",BlockPos.CODEC,pos);
                    tag.putString("dimension",level.dimension().identifier().toString());
                    tag.putInt("face",context.getClickedFace().ordinal());
                });
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("MFU → "+pos.toShortString()+" "+context.getClickedFace()));
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player.isSpectator()) return InteractionResult.PASS;
        if (kind==Kind.MANUAL) {
            if (level.isClientSide()) li.cil.oc.client.OpenComputersClient.manual();
            return InteractionResult.SUCCESS;
        }
        if (kind==Kind.NANO) player.startUsingItem(hand);
        else if (kind==Kind.PRESENT) {
            if (!level.isClientSide()) {
                var name=OCItems.SOFTWARE.get(level.getRandom().nextInt(OCItems.SOFTWARE.size()));
                player.setItemInHand(hand,net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .getValue(li.cil.oc.OpenComputers.id(name+"_disk")).getDefaultInstance());
            }
        } else return InteractionResult.PASS;
        return InteractionResult.SUCCESS;
    }

    @Override public int getUseDuration(ItemStack stack,LivingEntity user) { return kind==Kind.NANO ? 32 : 0; }
    @Override public net.minecraft.world.item.ItemUseAnimation getUseAnimation(ItemStack stack) {
        return kind==Kind.NANO ? net.minecraft.world.item.ItemUseAnimation.EAT : net.minecraft.world.item.ItemUseAnimation.NONE;
    }
    @Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity user) {
        if (kind==Kind.NANO && user instanceof ServerPlayer player) {
            Nanomachines.install(player,stack);
            stack.consume(1,player);
        }
        return stack;
    }
}
