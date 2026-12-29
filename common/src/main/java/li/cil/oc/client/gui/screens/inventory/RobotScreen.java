package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.inventory.RobotMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class RobotScreen extends TerminalInputScreen<RobotMenu> {
    private static final Identifier BODY = texture("gui/robot");
    private static final Identifier BAR = texture("gui/bar");
    private static final Identifier SCROLL = texture("gui/button_scroll");
    private static final Identifier SELECTION = texture("gui/robot_selection");
    private static final Identifier LOCKED = texture("icons/na");
    private static final Identifier[] EQUIPMENT = {
            texture("icons/tool"), CaseSocket.CARD2.icon, CaseSocket.CARD3.icon, CaseSocket.FLOPPY.icon
    };
    private CaseScreen.IconButton power;
    private int offset;
    private boolean dragging;

    private static Identifier texture(String path) {
        return OpenComputers.id("textures/" + path + ".png");
    }

    public static void register(MenuType<RobotMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, RobotScreen::new);
    }

    private RobotScreen(RobotMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 256, 256);
    }

    @Override protected void updateSlotWidgets() {
        // Vanilla can scale the GUI down to 240 logical pixels. Trim the display, never the inventory.
        topPos = Math.min(topPos, height - imageHeight);
        super.updateSlotWidgets();
    }

    @Override protected void init() {
        super.init();
        power = addRenderableWidget(new CaseScreen.IconButton(leftPos + 5, topPos + 153, Component.empty(),
                texture("gui/button_power"), button -> send(0)));
        updatePower();
    }

    private void updatePower() {
        power.toggled = menu.powered();
        power.setMessage(Component.translatable(power.toggled ? "gui.opencomputers.stop" : "gui.opencomputers.start"));
        power.setTooltip(Tooltip.create(power.getMessage()));
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (power.toggled != menu.powered()) updatePower();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        int trim = Math.max(0, imageHeight - height);
        g.blit(TEXTURED, BODY, 0, trim, 0, 0, 256, 4, 256, 256);
        g.blit(TEXTURED, BODY, 0, trim + 4, 0, trim + 4, 256, 252 - trim, 256, 256);
        // The original robot uses only the inner two pixels of the seven-pixel monitor bezel.
        g.blitSprite(TEXTURED, OpenComputers.id("borders"), 256, 156 - trim, 5, 5,
                5, trim + 5, 246, 146 - trim);
        var display = menu.display();
        if (display != null) {
            int w = display.viewportWidth() * 4, h = display.viewportHeight() * 8;
            float scale = Math.min(240f / w, (140f - trim) / h);
            drawDisplay(g, 128 - Math.round(w * scale / 2), 78 + trim / 2 - Math.round(h * scale / 2), scale);
        }
        if (menu.capacity() > 0) {
            int width = menu.energy() * 140 / menu.capacity();
            if (width > 0) g.blit(TEXTURED, BAR, 26, 156, 0, 0, width, 12, 140, 12);
        }
        boolean hover = overBar(g.mouseX(), g.mouseY());
        g.blit(TEXTURED, SCROLL, 244, 156 + offset * 77 / menu.maxScroll,
                0, dragging || hover ? 13 : 0, 6, 13, 6, 26);
        for (int i = 0; i < EQUIPMENT.length; i++) {
            var slot = menu.getSlot(menu.cargoSize + i);
            int code = i==0 ? 0 : menu.bayCode(i-1);
            var icon = code==0 ? EQUIPMENT[i] : code<0 ? LOCKED : code==li.cil.oc.world.item.RobotContainer.DRIVE ? CaseSocket.FLOPPY.icon : code<=3 ? CaseSocket.CARD1.icon : texture("icons/upgrade");
            if (!slot.hasItem()) g.blit(TEXTURED, icon, slot.x, slot.y, 0, 0, 16, 16, 16, 16);
        }
        for (int i = menu.cargoSize - 4 * offset; i < 16; i++)
            g.blit(TEXTURED, LOCKED, 170 + i % 4 * 18, 156 + i / 4 * 18, 0, 0, 16, 16, 16, 16);
        var selected = menu.getSlot(menu.selected());
        if (selected.isActive()) {
            int frame = (int)(System.currentTimeMillis() % 1000 * 17 / 1000);
            g.blit(TEXTURED, SELECTION, selected.x - 2, selected.y - 2, 0, frame * 20, 20, 20, 20, 340);
        }
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        if (isHovering(26, 156, 140, 12, g.mouseX(), g.mouseY()) && menu.capacity() > 0)
            g.setTooltipForNextFrame(Component.translatable("analyzer.opencomputers.local",
                    menu.energy() + "/" + menu.capacity() + " (" + menu.energy() * 100 / menu.capacity() + "%)"),
                    g.mouseX(), g.mouseY());
    }

    private void scroll(int row) {
        int next = Math.clamp(row, 0, menu.maxScroll);
        if (next == offset) return;
        offset = next;
        menu.scroll(offset);
        updateSlotWidgets();
    }

    private boolean overBar(double x, double y) {
        return x >= leftPos + 243 && x < leftPos + 251 && y >= topPos + 155 && y < topPos + 247;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!overBar(x, y) && !isHovering(169, 155, 72, 72, x, y))
            return super.mouseScrolled(x, y, dx, dy);
        if (dy != 0) scroll(offset - (int)Math.signum(dy));
        return true;
    }

    private void drag(double y) {
        scroll((int)Math.round((y - topPos - 162.5) * menu.maxScroll / 77));
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (!event.isLeftMouse() || !overBar(event.x(), event.y())) return super.mouseClicked(event, twice);
        dragging = true;
        drag(event.y());
        return true;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) return super.mouseDragged(event, dx, dy);
        drag(event.y());
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging) return super.mouseReleased(event);
        dragging = false;
        return true;
    }
}
