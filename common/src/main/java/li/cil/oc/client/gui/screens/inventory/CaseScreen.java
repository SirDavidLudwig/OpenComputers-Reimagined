package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.inventory.CaseSocket;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import java.util.Optional;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class CaseScreen extends AbstractContainerScreen<CaseMenu> {
    private static final Identifier BACKGROUND = texture("gui/background");
    private static final Identifier BOARD = texture("gui/computer");
    private static final Identifier SERVER = texture("gui/server");
    private static final Identifier SLOT = texture("gui/slot");
    private static final Identifier[] TIERS = {texture("icons/tier0"), texture("icons/tier1"), texture("icons/tier2")};

    private IconButton power;

    private static Identifier texture(String name) {
        return OpenComputers.id("textures/" + name + ".png");
    }

    public static void register(MenuType<CaseMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, CaseScreen::new);
    }

    private CaseScreen(CaseMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        inventoryLabelY = 72;
    }

    private static Component label(String name) { return Component.translatable("gui.opencomputers." + name); }
    private void send(int id) { minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id); }

    private static final class IconButton extends Button {
        private final Identifier sheet;
        private boolean toggled;

        IconButton(int x, int y, Component name, Identifier sheet, OnPress action) {
            super(x, y, 18, 18, name, action, DEFAULT_NARRATION);
            this.sheet = sheet;
        }

        @Override protected void extractContents(GuiGraphicsExtractor g) {
            g.blit(TEXTURED, sheet, getX(), getY(), toggled ? 18 : 0, isHovered() || isFocused() ? 18 : 0, 18, 18, 36, 36);
        }
    }

    @Override protected void init() {
        super.init();
        power = addRenderableWidget(new IconButton(leftPos + (menu.blade ? 48 : 70), topPos + 33, label("start"),
                texture("gui/button_power"), button -> send(0)));
        power.setVisible(!menu.portable);
        updatePower();
    }

    @Override public Optional<GuiEventListener> getChildAt(double x, double y) {
        // The container slot group spans the gap between the EEPROM and the cards.
        if (power != null && power.isVisible() && power.isMouseOver(x, y)) return Optional.of(power);
        return super.getChildAt(x, y);
    }

    private void updatePower() {
        boolean on = menu.powered();
        power.toggled = on;
        power.setMessage(label(on ? "stop" : "start"));
        power.setTooltip(Tooltip.create(power.getMessage()));
    }

    @Override protected void containerTick() {
        if (power.toggled != menu.powered()) updatePower();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        g.blit(TEXTURED, BACKGROUND, 0, 0, 0, 0, imageWidth, imageHeight, 256, 256);
        g.blit(TEXTURED, menu.blade ? SERVER : BOARD, 0, 0, 0, 0, imageWidth, imageHeight, 256, 256);
        for (var socket : CaseSocket.values()) {
            if (!menu.blade && socket.ordinal() >= CaseSocket.CASE_SLOTS) break;
            var slot = menu.getSlot(socket.ordinal());
            if (!slot.isActive()) continue;
            g.blit(TEXTURED, SLOT, slot.x - 1, slot.y - 1, 0, 0, 18, 18, 18, 18);
            if (slot.hasItem()) continue;
            if (socket != CaseSocket.EEPROM)
                g.blit(TEXTURED, TIERS[Math.min(3, socket.limit(menu.tier, menu.blade)) - 1], slot.x, slot.y, 0, 0, 16, 16, 16, 16);
            g.blit(TEXTURED, socket.icon, slot.x, slot.y, 0, 0, 16, 16, 16, 16);
        }
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        if (menu.blade) g.text(font, Component.translatable("container.inventory"), 8, 72, 0xff404040, false);
        else super.extractLabels(g);
        if (menu.error().isEmpty()) return;
        var message = Component.literal(menu.error());
        var lines = font.split(message, menu.blade ? 64 : 78);
        for (int i = 0; i < Math.min(2, lines.size()); i++)
            g.text(font, lines.get(i), 8, 53 + 9 * i, 0xff981910, false);
        if (lines.size() > 2 && isHovering(8, 53, 78, 18, g.mouseX(), g.mouseY()))
            g.setTooltipForNextFrame(message, g.mouseX(), g.mouseY());
    }

    private void highlightMatches(GuiGraphicsExtractor g) {
        var hovered = getHoveredSlot();
        if (hovered == null || !menu.getCarried().isEmpty()) return;
        var source = hovered.slot();
        if (!source.isActive()) return;
        if (!(source.container instanceof Inventory) && !source.hasItem()) {
            var socket = CaseSocket.values()[source.index];
            g.setTooltipForNextFrame(label(socket.label), g.mouseX(), g.mouseY());
        }
        for (var slot : menu.slots) {
            if (slot.container == source.container || !slot.isActive()) continue;
            var part = slot.container instanceof Inventory ? source : slot;
            var item = part == source ? slot : source;
            if (item.hasItem() && part.mayPlace(item.getItem())) {
                int x = leftPos + slot.x, y = topPos + slot.y;
                g.fill(x, y, x + 16, y + 16, 0x80ffffff);
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        highlightMatches(g);
    }
}
