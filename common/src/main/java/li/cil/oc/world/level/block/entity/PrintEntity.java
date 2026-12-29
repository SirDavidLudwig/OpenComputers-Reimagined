package li.cil.oc.world.level.block.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Map;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED;

public final class PrintEntity extends BlockEntity {
    private PrintModel model = new PrintModel();
    private Map<Direction,VoxelShape> off, on;

    public PrintEntity(BlockPos pos, BlockState state) { super(OCBlockEntityTypes.PRINT.get(),pos,state); }

    public ItemStack item() { return model.off.isEmpty() ? ItemStack.EMPTY : model.item(); }
    public boolean toggleable() { return !model.on.isEmpty(); }
    public boolean button() { return model.button; }
    public boolean beaconBase() { return model.beacon; }
    public int redstone() { return model.redstone; }
    private boolean active() { return toggleable() && getBlockState().getValue(POWERED); }
    public List<PrintModel.Box> boxes() { return active() ? model.on : model.off; }

    public VoxelShape shape(boolean collision) {
        if (collision && !(active() ? model.solidOn : model.solid)) return Shapes.empty();
        if (off == null) return Shapes.block();
        return (active() ? on : off).get(getBlockState().getValue(FACING));
    }

    private static Map<Direction,VoxelShape> shapes(List<PrintModel.Box> boxes) {
        var shape = Shapes.empty();
        for (var box : boxes)
            shape = Shapes.or(shape,Block.box(box.x(),box.y(),box.z(),box.endX(),box.endY(),box.endZ()));
        return Shapes.rotateHorizontal(shape);
    }

    private void install(CompoundTag tag) {
        model = PrintModel.load(tag);
        off = model.off.isEmpty() ? null : shapes(model.off);
        on = toggleable() ? shapes(model.on) : null;
    }

    @Override protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        install(components.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag());
        if (level == null || level.isClientSide()) return;
        var state = getBlockState().setValue(LEVEL,model.light)
                .setValue(POWERED,toggleable() && redstone()==0 && level.hasNeighborSignal(worldPosition));
        level.setBlockAndUpdate(worldPosition,state);
        setChanged();
        level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_ALL);
        level.updateNeighborsAt(worldPosition,state.getBlock(),null);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.put("model",model.save());
        return tag;
    }

    @Override protected void saveAdditional(ValueOutput out) {
        super.saveAdditional(out);
        out.store("model",CompoundTag.CODEC,model.save());
    }

    @Override protected void loadAdditional(ValueInput in) {
        super.loadAdditional(in);
        install(in.read("model",CompoundTag.CODEC).orElseGet(CompoundTag::new));
    }
}
