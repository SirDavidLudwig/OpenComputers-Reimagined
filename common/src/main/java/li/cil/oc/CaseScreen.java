package li.cil.oc;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.core.device.DisplayTier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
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

final class CaseScreen extends AbstractContainerScreen<CaseMenu> {
    private static final Identifier BACKGROUND = texture("gui/background");
    private static final Identifier BOARD = texture("gui/computer");
    private static final Identifier SLOT = texture("gui/slot");
    private static final Identifier BORDER = Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "borders");
    private static final Style TERMINAL = Style.EMPTY.withFont(new FontDescription.Resource(
            Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "terminal")));
    private static final Identifier[] TIERS = {texture("icons/tier0"), texture("icons/tier1"), texture("icons/tier2")};

    private int columns = DisplayTier.TWO.width;
    private int rows = DisplayTier.TWO.height;
    private boolean terminal;
    private IconButton power, run;

    private static Identifier texture(String name) {
        return Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "textures/" + name + ".png");
    }

    static void register(MenuType<CaseMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, CaseScreen::new);
    }

    CaseScreen(CaseMenu menu, Inventory inventory, Component title) {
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
        power = addRenderableWidget(new IconButton(leftPos + 70, topPos + 33, label("start"),
                texture("gui/button_power"), button -> send(0)));
        run = addRenderableWidget(new IconButton(leftPos + 24, topPos + 33, label("terminal"),
                texture("gui/button_run"), button -> {
                    terminal = true;
                    send(1);
                }));
        run.setTooltip(Tooltip.create(label("terminal").copy().append("\n").append(label("back"))));
        updatePower();
    }

    private void updatePower() {
        boolean on = menu.powered();
        power.toggled = on;
        power.setMessage(label(on ? "stop" : "start"));
        power.setTooltip(Tooltip.create(power.getMessage()));
        run.setVisible(on);
        if (!on && terminal) {
            terminal = false;
            send(2);
        }
    }

    @Override protected void containerTick() {
        if (power.toggled != menu.powered()) updatePower();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        if (terminal) return;
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        g.blit(TEXTURED, BACKGROUND, 0, 0, 0, 0, imageWidth, imageHeight, 256, 256);
        g.blit(TEXTURED, BOARD, 0, 0, 0, 0, imageWidth, imageHeight, 256, 256);
        for (var socket : CaseSocket.values()) {
            var slot = menu.getSlot(socket.ordinal());
            if (!slot.isActive()) continue;
            g.blit(TEXTURED, SLOT, slot.x - 1, slot.y - 1, 0, 0, 18, 18, 18, 18);
            if (slot.hasItem()) continue;
            if (socket != CaseSocket.EEPROM)
                g.blit(TEXTURED, TIERS[Math.min(3, socket.limit(menu.tier)) - 1], slot.x, slot.y, 0, 0, 16, 16, 16, 16);
            g.blit(TEXTURED, socket.icon, slot.x, slot.y, 0, 0, 16, 16, 16, 16);
        }
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        super.extractLabels(g);
        if (menu.error.isEmpty()) return;
        var message = Component.literal(menu.error);
        var lines = font.split(message, 78);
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
        if (!terminal) {
            super.extractRenderState(g);
            highlightMatches(g);
            return;
        }
        drawTerminal(g);
    }

    private void drawTerminal(GuiGraphicsExtractor g) {
        var screen = menu.display;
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
        if (!terminal) return super.charTyped(event);
        if (event.isAllowedChatCharacter()) send(256 + event.codepoint());
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (!terminal) return super.keyPressed(event);
        if (event.isEscape()) {
            terminal = false;
            send(2);
        } else if (event.hasControlDown() && event.key() >= KEY_A && event.key() <= KEY_Z) {
            send(65 + event.key() - KEY_A);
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

    @Override public boolean keyReleased(KeyEvent event) { return terminal || super.keyReleased(event); }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        return terminal || super.mouseClicked(event, twice);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return terminal || super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return terminal || super.mouseReleased(event); }
}
