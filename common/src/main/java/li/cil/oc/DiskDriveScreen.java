package li.cil.oc;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

final class DiskDriveScreen extends AbstractContainerScreen<DiskDriveMenu> {
    private static final Identifier BACKGROUND = Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "textures/gui/background.png");
    private static final Identifier SLOT = Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "textures/gui/slot.png");

    static void register(MenuType<DiskDriveMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, DiskDriveScreen::new);
    }

    DiskDriveScreen(DiskDriveMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        inventoryLabelY = 72;
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
        g.blit(TEXTURED, SLOT, leftPos + 79, topPos + 34, 0, 0, 18, 18, 18, 18);
        if (!menu.getSlot(0).hasItem())
            g.blit(TEXTURED, CaseSocket.FLOPPY.icon, leftPos + 80, topPos + 35, 0, 0, 16, 16, 16, 16);
    }
}
