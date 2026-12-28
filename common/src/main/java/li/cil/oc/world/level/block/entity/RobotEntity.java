package li.cil.oc.world.level.block.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** The world owns this chassis. The computer survives a change of chassis during a step. */
public final class RobotEntity extends BlockEntity {
    RobotComputer computer;
    private int light = -1;
    public final ComputerFeedback feedback = new ComputerFeedback(this, () -> light >= 0);
    private Direction previous;
    private long animationEnd;

    public void sample() {
        if (computer != null) computer.sample();
    }

    public int signal(Direction side) { return computer == null ? 0 : computer.signal(side); }

    public int light() { return light; }
    public Direction previous() { return previous; }
    public float remaining(float partialTick) {
        return Math.clamp((animationEnd - level.getGameTime() - partialTick) / 8f, 0f, 1f);
    }

    void sync(Direction from) {
        int next = computer.powered() ? computer.robot.lightColor() : -1;
        if (light == next && from == null) return;
        light = next;
        previous = from;
        animationEnd = level.getGameTime() + 8;
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("light", light);
        if (previous != null && animationEnd > level.getGameTime()) {
            tag.putString("from", previous.getName());
            tag.putLong("until", animationEnd);
        }
        return tag;
    }

    public RobotEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.ROBOT.get(), pos, state);
    }

    public Container cargo() { return controller().cargo; }
    public ScreenEntity terminal() { return controller().terminal; }
    public ComputerCaseEntity computer() { return controller(); }

    private RobotComputer controller() {
        if (computer == null) computer = new RobotComputer(this);
        if (computer.port == null && !isRemoved()) computer.mount();
        return computer;
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (computer != null) computer().preRemoveSideEffects(pos, state);
        super.preRemoveSideEffects(pos, state);
    }

    @Override public void setRemoved() {
        if (computer != null) computer.setRemoved();
        super.setRemoved();
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (computer != null) computer.saveAdditional(output.child("computer"));
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (level != null && level.isClientSide()) {
            light = input.getIntOr("light", -1);
            previous = Direction.byName(input.getStringOr("from", ""));
            animationEnd = input.getLongOr("until", 0);
            return;
        }
        if (computer == null) computer = new RobotComputer(this);
        computer.loadAdditional(input.childOrEmpty("computer"));
    }
}
