package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

record RobotTools(ComputerCaseEntity owner, boolean sticky) {
    private MachineAccess access() {
        return owner instanceof TabletComputer tablet ? tablet.access : ((MicrocontrollerEntity)owner).access;
    }

    private boolean allowed(BlockPos pos) {
        return owner instanceof RobotComputer robot ? robot.cargo.allowed(pos) : access().allowed(pos);
    }

    private boolean canRemove(BlockPos pos, BlockState state) {
        return owner instanceof RobotComputer robot ? robot.cargo.canRemove(pos,state)
                : access().canRemove(pos,state);
    }

    static final ComponentType<RobotTools> SIGN = new ComponentType<>("sign", Map.of(
            "getValue", new Callback<>("Read the sign ahead", (d,c,a) -> d.sign(null)),
            "setValue", new Callback<>("Write four lines to the sign ahead", (d,c,a) -> d.sign(a.checkString(0)))));

    private Object[] sign(String text) {
        var pos = owner.getBlockPos().relative(owner.front());
        var level = owner.getLevel();
        if (!allowed(pos) || !(level.getBlockEntity(pos) instanceof SignBlockEntity sign))
            return new Object[]{null,"no sign"};
        var face = SignTextSlot.FRONT;
        if (text != null) {
            if (sign.isWaxed() || sign.getPlayerWhoMayEdit() != null) return new Object[]{null,"not allowed"};
            var lines = text.split("\\R",5);
            var next = sign.getText(face).asMutable();
            for (int i = 0; i < 4; i++) {
                var line = i < lines.length ? lines[i] : "";
                if (line.codePointCount(0,line.length()) > 15) line = line.substring(0,line.offsetByCodePoints(0,15));
                next.setLine(i,Component.literal(line));
            }
            sign.setText(next.asImmutable(),face);
            sign.setChanged();
            level.sendBlockUpdated(pos,sign.getBlockState(),sign.getBlockState(),Block.UPDATE_CLIENTS);
        }
        return new Object[]{sign.getText(face).getMessages(false).stream().map(Component::getString).collect(Collectors.joining("\n"))};
    }

    static final ComponentType<RobotTools> PISTON = new ComponentType<>("piston", Map.of(
            "isSticky", new Callback<>("Can also pull", (d,c,a) -> new Object[]{d.sticky}),
            "push", new Callback<>("Push blocks away", (d,c,a) -> d.move(c,a,true)),
            "pull", new Callback<>("Pull a block with a sticky piston", (d,c,a) -> d.move(c,a,false))));

    private Object[] move(CallContext caller, Arguments args, boolean push) {
        if (!push && !sticky) return new Object[]{false,"not sticky"};
        var side = owner.front();
        if (args.isDefined(0)) {
            if (owner instanceof RobotComputer robot) side = robot.upgrades.side(args);
            else {
                int index = args.checkInteger(0);
                if (index < 0 || index > 5) throw new IllegalArgumentException("invalid side");
                side = owner.direction(index);
            }
        }
        var level = owner.getLevel();
        var pos = owner.getBlockPos();
        var adjacent = pos.relative(side);
        if (!allowed(adjacent) || !push && !level.isEmptyBlock(adjacent))
            return new Object[]{false,"path is obstructed"};
        var plan = new PistonStructureResolver(level,pos,side,push);
        if (!plan.resolve() || plan.getToPush().isEmpty() || !plan.getToDestroy().isEmpty())
            return new Object[]{false,"move failed"};
        var moved = new LinkedHashMap<BlockPos,BlockState>();
        for (var from : plan.getToPush()) {
            var to = from.relative(plan.getPushDirection());
            if (!allowed(from) || !allowed(to) || !level.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class,new AABB(to)).isEmpty())
                return new Object[]{false,"path is obstructed"};
            var state = level.getBlockState(from);
            if (state.hasBlockEntity() || !canRemove(from,state)) return new Object[]{false,"move denied"};
            moved.put(from,state);
        }
        // Validate every destination before changing the chain, then notify neighbors after the move.
        var changes = new LinkedHashMap<BlockPos,BlockState>();
        for (var from : moved.keySet()) changes.put(from,Blocks.AIR.defaultBlockState());
        for (var entry : moved.entrySet()) {
            var to = entry.getKey().relative(plan.getPushDirection());
            if (!moved.containsKey(to) && !level.isEmptyBlock(to)) return new Object[]{false,"occupied"};
            if (level.getBlockState(entry.getKey()) != entry.getValue()) return new Object[]{false,"changed"};
            changes.put(to,entry.getValue());
        }
        changes.forEach((p,state) -> level.setBlock(p,state,Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_MOVE_BY_PISTON));
        changes.forEach((p,state) -> {
            level.updateNeighborsAt(p,state.getBlock(),null);
            state.updateNeighbourShapes(level,p,Block.UPDATE_ALL);
        });
        level.playSound(null,pos,push ? SoundEvents.PISTON_EXTEND : SoundEvents.PISTON_CONTRACT,SoundSource.BLOCKS,0.5f,1);
        caller.pause(1);
        return new Object[]{true};
    }
}
