package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.world.inventory.RobotMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** The world owns this chassis. The computer survives a change of chassis during a step. */
public final class RobotEntity extends BlockEntity implements ExtendedMenuDataProvider<Integer> {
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
        var equipped = computer.cargo.getItem(computer.cargo.size()).getItem();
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

    @Override public Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public RobotMenu createMenu(int id, Inventory inventory, Player player) {
        return new RobotMenu(id, inventory, controller(), controller().cargo.size());
    }
    @Override public Integer getExtraData(ServerPlayer player) { return controller().cargo.size(); }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, Integer> getExtraDataCodec() {
        return ByteBufCodecs.VAR_INT;
    }

    public boolean assembled() { return computer != null && computer.assembled(); }

    @Override protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        var contents = components.get(DataComponents.CONTAINER);
        if (contents == null || level.isClientSide()) return;
        var items = contents.itemCopies().toList();
        if (WorkshopEntity.complexity(items) < 0 || WorkshopEntity.microTier(items.get(WorkshopEntity.CASE)) > 0
                || WorkshopEntity.portableTier(items.get(WorkshopEntity.CASE)) > 0) return;
        var data = components.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var pc = controller();
        pc.install(items, data.getDoubleOr("oc_energy", Double.MAX_VALUE));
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
