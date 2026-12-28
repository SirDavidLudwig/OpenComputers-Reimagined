package li.cil.oc;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

final class RelayScreen extends AbstractContainerScreen<RelayMenu> {
    private static final Identifier BACKGROUND = Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "textures/gui/background.png");
    private static final Identifier SLOT = Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "textures/gui/slot.png");

    static void register(MenuType<RelayMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, RelayScreen::new);
    }

    RelayScreen(RelayMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        inventoryLabelY = 72;
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
        for (int i = 0; i < 4; i++) {
            var slot = menu.getSlot(i);
            g.blit(TEXTURED, SLOT, leftPos + slot.x - 1, topPos + slot.y - 1, 0, 0, 18, 18, 18, 18);
            if (!slot.hasItem()) g.blit(TEXTURED, ICONS[i].icon, leftPos + slot.x, topPos + slot.y, 0, 0, 16, 16, 16, 16);
        }
    }

    private static final CaseSocket[] ICONS = { CaseSocket.CPU, CaseSocket.RAM1, CaseSocket.HDD1, CaseSocket.CARD1 };

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        super.extractLabels(g);
        var stats = menu.stats;
        g.text(font, Component.translatable("gui.opencomputers.relay.delay", stats.get(0)), 8, 22, 0xff404040, false);
        g.text(font, Component.translatable("gui.opencomputers.relay.batch", stats.get(1)), 8, 38, 0xff404040, false);
        g.text(font, Component.translatable("gui.opencomputers.relay.queue", stats.get(2), stats.get(3)), 8, 54, 0xff404040, false);
    }
}
