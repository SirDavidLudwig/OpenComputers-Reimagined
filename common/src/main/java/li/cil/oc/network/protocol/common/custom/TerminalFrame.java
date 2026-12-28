package li.cil.oc.network.protocol.common.custom;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.TerminalMenu;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TerminalFrame(int menu, byte[] display) implements CustomPacketPayload {
    private static final Type<TerminalFrame> TYPE = new Type<>(OpenComputers.id("remote_display"));

    @Override public Type<TerminalFrame> type() { return TYPE; }

    public static void register() {
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalFrame::menu,
                ByteBufCodecs.BYTE_ARRAY, TerminalFrame::display, TerminalFrame::new),
                (frame, context) -> context.queue(() -> {
                    if (context.getPlayer().containerMenu instanceof TerminalMenu current
                            && current.remote && current.containerId == frame.menu)
                        current.receive(frame.display);
                }));
    }
}
