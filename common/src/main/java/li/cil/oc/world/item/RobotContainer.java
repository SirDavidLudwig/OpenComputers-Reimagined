package li.cil.oc.world.item;

import li.cil.oc.world.inventory.CaseSocket;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class RobotContainer extends Item {
    public static final int DRIVE=7;
    public final int code;
    RobotContainer(Properties properties,int code) {
        super(properties);
        this.code=code;
    }

    public int tier() { return (code-1)%3+1; }

    public static boolean accepts(int code,ItemStack stack) {
        if (code<=0 || stack.getCount()!=1) return false;
        if (code==DRIVE) return CaseSocket.FLOPPY.accepts(stack,3);
        if (code<=3) return CaseSocket.CARD1.accepts(stack,code);
        var type=RobotUpgrade.typeOf(stack);
        return type!=null && type!=RobotUpgrade.Type.LEASH && type.tier<=code-3;
    }
}
