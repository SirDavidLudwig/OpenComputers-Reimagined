package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

public final class PrintModel {
    static final int LIMIT = 24;
    public record Box(int x, int y, int z, int endX, int endY, int endZ, Identifier texture, int tint) {
        private static Box box(int[] v, String texture, int tint) {
            if (v.length != 6 || texture.length() > 64) throw new IllegalArgumentException("invalid shape");
            for (int i=0; i<6; i++) v[i] = Math.clamp(v[i],0,16);
            for (int i=0; i<3; i++) {
                if (v[i] == v[i+3]) throw new IllegalArgumentException("empty block");
                if (v[i] > v[i+3]) {
                    int first = v[i];
                    v[i] = v[i+3];
                    v[i+3] = first;
                }
            }
            var id = Identifier.tryParse(texture);
            if (id == null) throw new IllegalArgumentException("invalid texture");
            return new Box(v[0],v[1],v[2],v[3],v[4],v[5],id,tint | 0xff000000);
        }

        private CompoundTag save() {
            var data = new CompoundTag();
            data.putIntArray("bounds",new int[]{x,y,z,endX,endY,endZ});
            data.putString("texture",texture.toShortString());
            data.putInt("tint",tint);
            return data;
        }
    }

    final List<Box> off = new ArrayList<>(), on = new ArrayList<>();
    String label = "", tooltip = "";
    boolean button, beacon, solid = true, solidOn = true;
    int light, redstone;

    private static String text(String value, int max) {
        return value.substring(0,value.offsetByCodePoints(0,Math.min(max,value.codePointCount(0,value.length()))));
    }

    void label(String value) { label = text(value,24); }
    void tooltip(String value) { tooltip = text(value,128); }

    boolean add(Arguments args) {
        boolean active = args.isDefined(7) && args.checkAny(7) instanceof Boolean flag && flag;
        var list = active ? on : off;
        if (list.size() >= LIMIT) return false;
        int tint = args.isDefined(7) && args.checkAny(7) instanceof Number ? args.checkInteger(7)
                : args.isDefined(8) ? args.checkInteger(8) : -1;
        int[] bounds = new int[6];
        for (int i=0; i<6; i++) bounds[i] = Math.clamp(args.checkInteger(i),0,16);
        bounds[2] = 16-bounds[2];
        bounds[5] = 16-bounds[5];
        list.add(Box.box(bounds,args.checkString(6),tint));
        return true;
    }

    record Cost(int material, int ink) {}

    Cost cost() {
        int volume = 0, area = 0;
        for (var list : List.of(off,on)) for (var box : list) {
            int x = box.endX-box.x, y = box.endY-box.y, z = box.endZ-box.z;
            volume += x*y*z;
            area += 2*(x*y+y*z+x*z);
        }
        int material = Math.max(1,volume/2) + (redstone>0 && redstone<15 ? 300 : 0);
        return new Cost(solid && solidOn ? material : 2*material, Math.max(1,area/6));
    }

    public static ItemStack sample() {
        var model = new PrintModel();
        model.add(new Arguments(0,0,0,16,8,16,"minecraft:white_concrete",false,0x65c7e7));
        return model.item();
    }

    ItemStack item() {
        var result = new ItemStack(OCBlocks.PRINT.get());
        result.set(DataComponents.CUSTOM_DATA,CustomData.of(save()));
        if (!label.isEmpty()) result.set(DataComponents.CUSTOM_NAME,Component.literal(label));
        if (!tooltip.isEmpty()) result.set(DataComponents.LORE,new ItemLore(List.of(Component.literal(tooltip))));
        return result;
    }

    CompoundTag save() {
        var data = new CompoundTag();
        data.putString("label",label);
        data.putString("tooltip",tooltip);
        data.putInt("light",light);
        data.putBoolean("beacon",beacon);
        data.putInt("redstone",redstone);
        data.putBoolean("button",button);
        data.putBoolean("solid",solid);
        data.putBoolean("solidOn",solidOn);
        for (var list : List.of(off,on)) {
            var boxes = new ListTag();
            for (var box : list) boxes.add(box.save());
            data.put(list==off ? "off" : "on",boxes);
        }
        return data;
    }

    static PrintModel load(CompoundTag data) {
        var model = new PrintModel();
        model.label(data.getStringOr("label",""));
        model.tooltip(data.getStringOr("tooltip",""));
        model.light = Math.clamp(data.getIntOr("light",0),0,15);
        model.beacon = data.getBooleanOr("beacon",false);
        model.redstone = Math.clamp(data.getIntOr("redstone",0),0,15);
        model.button = data.getBooleanOr("button",false);
        model.solid = data.getBooleanOr("solid",true);
        model.solidOn = data.getBooleanOr("solidOn",true);
        for (var list : List.of(model.off,model.on)) {
            var boxes = data.getListOrEmpty(list==model.off ? "off" : "on");
            if (boxes.size() > LIMIT) return new PrintModel();
            for (var entry : boxes) {
                if (!(entry instanceof CompoundTag box)) return new PrintModel();
                try {
                    list.add(Box.box(box.getIntArray("bounds").orElse(new int[0]),
                            box.getStringOr("texture",""),box.getIntOr("tint",-1)));
                } catch (IllegalArgumentException malformed) { return new PrintModel(); }
            }
        }
        return model;
    }
}
