package li.cil.oc.client.gui.screens.inventory;

import li.cil.oc.world.inventory.TerminalMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;

import static com.mojang.blaze3d.platform.InputConstants.*;

abstract class TerminalInputScreen<M extends TerminalMenu> extends AbstractContainerScreen<M> {
    private boolean leftControl, rightControl;

    TerminalInputScreen(M menu, Inventory inventory, Component title, int width, int height) {
        super(menu, inventory, title, width, height);
    }

    @Override public void added() {
        super.added();
        // No EditBox requests typed characters for us. Minecraft stops text input when the screen closes.
        minecraft.textInputManager().startTextInput(this);
    }

    protected void send(int id) {
        if (menu.hasKeyboard())
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    protected void drawDisplay(GuiGraphicsExtractor g, int left, int top, float scale) {
        var screen = menu.display();
        if (screen == null) return;
        int w = screen.viewportWidth() * 4, h = screen.viewportHeight() * 8;
        g.pose().pushMatrix();
        g.pose().translate(left, top);
        g.pose().scale(scale);
        for (int y = 0; y < h; y += 8) {
            for (int x = 0; x < w; x += 4) {
                var cell = screen.cell(x / 4 + 1, y / 8 + 1);
                if (cell.background() != 0) g.fill(x, y, x + 4, y + 8, 0xff000000 | cell.background());
                if (cell.codePoint() == ' ') continue;
                var glyph = FormattedCharSequence.codepoint(cell.codePoint(), TerminalScreen.TERMINAL);
                int pixels = font.width(glyph) - 1;
                if (pixels > 4) {
                    g.pose().pushMatrix();
                    g.pose().translate(x, y);
                    g.pose().scale(4f / pixels, 1);
                    g.text(font, glyph, 0, 0, 0xff000000 | cell.foreground(), false);
                    g.pose().popMatrix();
                } else {
                    g.text(font, glyph, x, y, 0xff000000 | cell.foreground(), false);
                }
            }
        }
        g.pose().popMatrix();
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (event.isAllowedChatCharacter()) send(256 + event.codepoint());
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) {
            onClose();
        } else if (event.key() == KEY_LCONTROL) {
            leftControl = true;
        } else if (event.key() == KEY_RCONTROL) {
            rightControl = true;
        } else if ((event.hasControlDown() || leftControl || rightControl) && event.key() >= KEY_A && event.key() <= KEY_Z) {
            // Repeating EOF would also close the shell underneath the interpreter.
            if (!event.repeat() || event.key() != KEY_D) send(65 + event.key() - KEY_A);
        } else {
            int id = switch (event.key()) {
                // A held Enter can queue more submissions while a component call is paused.
                case KEY_RETURN, KEY_NUMPADENTER -> event.repeat() ? -1 : 256 + 13;
                case KEY_BACKSPACE -> 256 + 8;
                case KEY_TAB -> 256 + 9;
                case KEY_HOME -> 199;
                case KEY_UP -> 200;
                case KEY_PAGEUP -> 201;
                case KEY_LEFT -> 203;
                case KEY_RIGHT -> 205;
                case KEY_END -> 207;
                case KEY_DOWN -> 208;
                case KEY_PAGEDOWN -> 209;
                case KEY_INSERT -> 210;
                case KEY_DELETE -> 211;
                default -> -1;
            };
            if (id >= 0) send(id);
        }
        return true;
    }

    @Override public boolean keyReleased(KeyEvent event) {
        if (event.key() == KEY_LCONTROL) leftControl = false;
        if (event.key() == KEY_RCONTROL) rightControl = false;
        return true;
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (!minecraft.isWindowActive()) leftControl = rightControl = false;
    }
}
