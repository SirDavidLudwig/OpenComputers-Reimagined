package li.cil.oc.world.level.block.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** The world owns this chassis. The computer survives a change of chassis during a step. */
public final class RobotEntity extends BlockEntity {
    static final int ANIMATION_TICKS = 8;
    RobotComputer computer;
    private Item tool = Items.AIR;
    private long swingEnd;
    private int light = -1;
    public final ComputerFeedback feedback = new ComputerFeedback(this, () -> light >= 0);
    private Direction previous;
    private long animationEnd;

    public void sample() {
        if (computer != null) computer.sample();
    }

    public int signal(Direction side) { return computer == null ? 0 : computer.signal(side); }

    public int light() { return light; }
    public Item tool() { return tool; }
    public float swing(float partialTick) {
        float remaining = Math.clamp((swingEnd - level.getGameTime() - partialTick) / ANIMATION_TICKS, 0f, 1f);
        return (float)Math.sin(remaining * Math.PI) * 45;
    }
    public Direction previous() { return previous; }
    public float remaining(float partialTick) {
        return Math.clamp((animationEnd - level.getGameTime() - partialTick) / ANIMATION_TICKS, 0f, 1f);
    }

    void sync(Direction from) {
        int next = computer.powered() ? computer.robot.lightColor() : -1;
        var equipped = computer.cargo.getItem(RobotComputer.CARGO_SIZE).getItem();
        if (light == next && tool == equipped && swingEnd == computer.swingEnd && from == null) return;
        light = next;
        tool = equipped;
        swingEnd = computer.swingEnd;
        if (from != null) {
            previous = from;
            animationEnd = level.getGameTime() + ANIMATION_TICKS;
        }
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("light", light);
        // Observers only need the model, never the tool's custom data or the cargo.
        if (tool != Items.AIR) tag.putString("tool", BuiltInRegistries.ITEM.getKey(tool).toString());
        if (swingEnd > level.getGameTime()) tag.putLong("swing", swingEnd);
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
            tool = input.read("tool", BuiltInRegistries.ITEM.byNameCodec()).orElse(Items.AIR);
            swingEnd = input.getLongOr("swing", 0);
            previous = Direction.byName(input.getStringOr("from", ""));
            animationEnd = input.getLongOr("until", 0);
            return;
        }
        if (computer == null) computer = new RobotComputer(this);
        computer.loadAdditional(input.childOrEmpty("computer"));
    }
}
