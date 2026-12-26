package li.cil.oc;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

final class TerminalMenu extends AbstractContainerMenu {
    final ScreenEntity screen;

    TerminalMenu(int id, ScreenEntity screen) {
        super(OpenComputers.TERMINAL_MENU.get(), id);
        this.screen = screen;
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override public boolean stillValid(Player player) {
        return screen != null && player.mayBuild() && !player.isSpectator()
                && Container.stillValidBlockEntity(screen, player);
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (!stillValid(player)) return false;
        var keyboard = screen.keyboard();
        if (keyboard == null) return false;
        int character = id >= 256 ? id - 256 : 0;
        if (!Character.isValidCodePoint(character) || character >= 0xd800 && character <= 0xdfff) return false;
        boolean control = id >= 65 && id <= 90;
        int code = switch (id) {
            case 199, 200, 201, 203, 205, 207, 208, 209, 210, 211 -> id;
            case 256 + 8 -> 14;
            case 256 + 9 -> 15;
            case 256 + 13 -> 28;
            case 256 + 32 -> 57;
            default -> {
                if (!control && Character.isISOControl(character)) yield -1;
                int key = control ? id : Character.toUpperCase(character);
                yield Math.max(0, "  1234567890-=  QWERTYUIOP[]  ASDFGHJKL;'`  ZXCVBNM,./".indexOf(key));
            }
        };
        if (code < 0) return false;
        if (control) keyboard.keyDown(0, 29);
        keyboard.keyDown(character, code);
        keyboard.keyUp(character, code);
        if (control) keyboard.keyUp(0, 29);
        screen.wake();
        return true;
    }
}
