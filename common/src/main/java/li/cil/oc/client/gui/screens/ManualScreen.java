package li.cil.oc.client.gui.screens;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Locale;

public final class ManualScreen extends Screen {
    private record Chapter(String title,String text) {}
    private static final List<Chapter> BOOK=List.of(
            new Chapter("Building a computer","Place a case next to a screen and attach a keyboard. Fit a CPU, RAM, graphics card, hard drive and EEPROM. Check slot tiers before installing each part.\n\nInsert an OpenOS disk in a connected disk drive, switch on the case and use the screen. Run install, select the hard drive and follow the prompts. Eject the disk before rebooting."),
            new Chapter("Lua and components","Run lua at the OpenOS prompt. Try these lines individually.\n\n=computer.uptime()\n=component.list()\n=component.gpu.getResolution()\n\nIn firmware use component.proxy(component.list('robot')()) to get a robot proxy. In OpenOS programs use local robot = require('robot'). Use man for command help."),
            new Chapter("Disks and firmware","Craft a floppy with this manual for OpenOS or with an interweb for OPPM. Craft a software disk alone to cycle through the distribution disks. A drive mounts the software read-only.\n\nCraft a hard drive, writable floppy or EEPROM alone to reset it. This removes access to its old data. Copy firmware with a second fresh EEPROM. Craft an assembled device with an EEPROM to exchange chips."),
            new Chapter("Robots and containers","Fit a case, screen, keyboard, CPU, RAM and EEPROM in the assembler. Choose permanent upgrades and up to three containers. Start assembly, then place the robot.\n\nPower off before swapping container hardware. Empty the upper cargo slots before removing an inventory upgrade. To recover components, place the disassembler beside an assembler and insert the packed robot."),
            new Chapter("Drones and tablets","Choose a drone case and add CPU, RAM and programmed EEPROM. Drones have no screen. Use a wireless card to receive instructions. The drone proxy supports move(x,y,z) and setStatusText(text).\n\nA tablet has a built-in display. Fit an APU, memory, storage, keyboard and EEPROM. Use the tablet in hand to open its terminal."),
            new Chapter("Networking","Connect cases and devices with cables. Install a network card on each computer. Open a receiving port before sending.\n\ncomponent.modem.open(42)\ncomponent.modem.broadcast(42,'hello')\n\nListen for modem_message with event.pull. Wireless cards also work across gaps. Craft two linked cards together to pair them."),
            new Chapter("Adapters and MFU","An adapter exposes supported neighboring inventories and machines. A transposer transfers items and fluids.\n\nSneak-use the MFU on a block face and insert it in an adapter within three blocks. The remote driver consumes power. A missing or unloaded target cannot be accessed."),
            new Chapter("Nanomachines","Use a dose, then stay within two blocks of a wireless modem. Open port 104 and broadcast the following on any port.\n\n'nanomachines', 'setResponsePort', 104\n\nSend getPowerState, getTotalInputCount or getActiveEffects using the same prefix. setInput takes an index and a boolean. Each installation has a different layout. More than two active inputs cause damage. Four is the limit. Save a layout to a spare dose with saveConfiguration."),
            new Chapter("Power and hover boots","Use a converter and capacitors to supply a powered network. A charger replenishes nearby robots, drones, tablets, worn hover boots and nanomachines.\n\nEquip charged hover boots for higher jumps, easier steps and softer landings. Sneak to disable assistance."),
            new Chapter("Geolyzers and holograms","Use the geolyzer block on a network or install one in a robot. scan(x,z) returns a vertical column of hardness values. analyze(side) inspects an adjacent block.\n\nThe hologram uses a 48 × 32 × 48 voxel grid. Try component.hologram.set(24,16,24,1). Use clear() to erase the image."),
            new Chapter("3D printing","Use a texture picker on a block to get a texture name. Click the result in chat to copy it. Supply chamelium and ink to the printer. On its proxy run reset(), addShape(0,0,0,16,8,16,'minecraft:block/stone') and commit(1).\n\nCraft the print with glowstone dust for one more light level, or glowstone for four."),
            new Chapter("Servers and racks","Use a server item to fit its hardware, then install the blade in a rack. Use a component bus to increase the component limit. Configure which side reaches each bay. Connect displays, drives or a terminal server as needed. Use an analyzer to inspect the network.")
    );

    private int page,offset;
    private String query="";
    private List<FormattedCharSequence> lines=List.of();
    private int left,rows,span;

    public ManualScreen() { super(Component.literal("OpenComputers Manual")); }

    @Override protected void init() {
        span=Math.min(380,width-24);
        left=(width-span)/2;
        rows=Math.max(1,(height-96)/11);
        if (page==0) {
            var search=addRenderableWidget(new EditBox(font,left,32,span,18,Component.literal("Search manual")));
            search.setHint(Component.literal("Search manual"));
            search.setValue(query);
            search.setResponder(value->{query=value; offset=0; listChapters();});
            listChapters();
        } else {
            lines=font.split(Component.literal(BOOK.get(page-1).text),span);
            offset=Math.min(offset,(lines.size()-1)/rows*rows);
            button("Contents",left,80,()->open(0));
            arrows(rows,lines.size());
        }
    }

    private void listChapters() {
        for (var child:List.copyOf(children())) if (child instanceof Button) removeWidget(child);
        var filtered=BOOK.stream().filter(c->(c.title+" "+c.text).toLowerCase(Locale.ROOT)
                .contains(query.toLowerCase(Locale.ROOT))).toList();
        int count=Math.max(1,(height-92)/21);
        offset=Math.min(offset,Math.max(0,filtered.size()-1)/count*count);
        for (int n=0;n<count && n+offset<filtered.size();n++) {
            var chapter=filtered.get(n+offset);
            addRenderableWidget(Button.builder(Component.literal(chapter.title),b->open(BOOK.indexOf(chapter)+1))
                    .bounds(left,56+21*n,span,20).build());
        }
        arrows(count,filtered.size());
    }

    private void open(int index) { page=index; offset=0; rebuildWidgets(); }

    private void arrows(int count,int total) {
        button("Previous",left+span-138,68,()->{offset-=count; rebuildWidgets();}).active=offset>0;
        button("Next",left+span-66,66,()->{offset+=count; rebuildWidgets();}).active=offset+count<total;
    }

    private Button button(String label,int x,int w,Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label),b->action.run()).bounds(x,height-29,w,20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        g.fill(left-8,6,left+span+8,height-5,0xf0122327);
        g.centeredText(font,page==0 ? title.getString() : BOOK.get(page-1).title,width/2,15,0xff83e9ca);
        if (page!=0) for (int n=0;n<rows && n+offset<lines.size();n++)
            g.text(font,lines.get(n+offset),left,38+11*n,0xfff1f8f7,false);
        super.extractRenderState(g);
    }

    @Override public boolean isPauseScreen() { return false; }
}
