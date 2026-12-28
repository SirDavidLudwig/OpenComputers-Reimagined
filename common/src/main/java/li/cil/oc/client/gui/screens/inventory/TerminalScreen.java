package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.world.inventory.TerminalMenu;
import li.cil.oc.world.level.block.ScreenBlock;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static com.mojang.blaze3d.platform.InputConstants.*;
import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class TerminalScreen extends AbstractContainerScreen<TerminalMenu> {
    private static final Identifier BORDER = OpenComputers.id("borders");
    public static final Style TERMINAL = Style.EMPTY.withFont(new FontDescription.Resource(
            OpenComputers.id("terminal")));
    private static final Identifier MISSING = OpenComputers.id("textures/gui/keyboard_missing.png");

    private int columns, rows;
    private boolean leftControl, rightControl;

    public static void register(MenuType<TerminalMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, TerminalScreen::new);
    }

    private TerminalScreen(TerminalMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        var tier = menu.screen == null ? DisplayTier.TWO : ((ScreenBlock) menu.screen.getBlockState().getBlock()).tier;
        columns = tier.width;
        rows = tier.height;
    }

    @Override public void added() {
        super.added();
        // No EditBox requests typed characters for us. Minecraft stops text input when the screen closes.
        minecraft.textInputManager().startTextInput(this);
    }

    private void send(int id) {
        if (menu.screen != null && menu.screen.hasKeyboard())
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        if (menu.screen == null) return;
        var screen = menu.screen.currentDisplay();
        // A powered-down monitor has no frame data. Keep its bezel at the last resolution.
        if (screen != null) {
            columns = screen.viewportWidth();
            rows = screen.viewportHeight();
        }
        // The original 8x16 hex glyphs render at half size, with a seven-pixel bezel and one-pixel inset.
        int w = columns * 4, h = rows * 8;
        float scale = Math.min(1, Math.min((width - 16f) / w, (height - 16f) / h));
        int innerWidth = (int) (w * scale), innerHeight = (int) (h * scale);
        int left = (width - innerWidth) / 2, top = (height - innerHeight) / 2;
        g.blitSprite(TEXTURED, BORDER, left - 8, top - 8, innerWidth + 16, innerHeight + 16);
        if (!menu.screen.hasKeyboard())
            g.blit(TEXTURED, MISSING, left + innerWidth - 16, top, 0, 0, 16, 16, 16, 16);
        if (screen == null) return;
        g.pose().pushMatrix();
        g.pose().translate(left, top);
        g.pose().scale(scale);
        for (int y = 0; y < h; y += 8) {
            for (int x = 0; x < w; x += 4) {
                var cell = screen.cell(x / 4 + 1, y / 8 + 1);
                if (cell.background() != 0) g.fill(x, y, x + 4, y + 8, 0xff000000 | cell.background());
                if (cell.codePoint() == ' ') continue;
                var glyph = FormattedCharSequence.codepoint(cell.codePoint(), TERMINAL);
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
                case KEY_RETURN, KEY_NUMPADENTER -> 256 + 13;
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

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) { return true; }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return true; }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return true; }
}
