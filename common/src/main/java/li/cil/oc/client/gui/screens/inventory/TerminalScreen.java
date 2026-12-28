package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.world.inventory.TerminalMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class TerminalScreen extends TerminalInputScreen<TerminalMenu> {
    private static final Identifier BORDER = OpenComputers.id("borders");
    public static final Style TERMINAL = Style.EMPTY.withFont(new FontDescription.Resource(
            OpenComputers.id("terminal")));
    private static final Identifier MISSING = OpenComputers.id("textures/gui/keyboard_missing.png");

    private int columns, rows;

    public static void register(MenuType<TerminalMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, TerminalScreen::new);
    }

    private TerminalScreen(TerminalMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 166);
        var tier = menu.remote ? DisplayTier.THREE : menu.screen == null ? DisplayTier.TWO : menu.screen.tier();
        columns = tier.width;
        rows = tier.height;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        if (!menu.remote && menu.screen == null) return;
        var screen = menu.display();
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
        if (!menu.hasKeyboard())
            g.blit(TEXTURED, MISSING, left + innerWidth - 16, top, 0, 0, 16, 16, 16, 16);
        drawDisplay(g, left, top, scale);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) { return true; }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return true; }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return true; }
}
