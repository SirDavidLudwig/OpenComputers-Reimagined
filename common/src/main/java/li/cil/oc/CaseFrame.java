package li.cil.oc;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.io.*;

record CaseFrame(int menu, String error) implements CustomPacketPayload {
    private static final Type<CaseFrame> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "terminal"));

    @Override public Type<CaseFrame> type() { return TYPE; }

    static void register() {
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CaseFrame::menu,
                ByteBufCodecs.stringUtf8(160), CaseFrame::error, CaseFrame::new),
                (frame, context) -> context.queue(() -> {
                    if (context.getPlayer().containerMenu instanceof CaseMenu current && current.containerId == frame.menu)
                        current.error = frame.error;
                }));
    }

    CaseFrame {
        error = error.substring(0, Math.min(error.length(), 160));
    }

    static byte[] encode(TextScreen screen) {
        var bytes = new ByteArrayOutputStream();
        if (screen != null && screen.isOn()) {
            try {
                screen.write(new DataOutputStream(bytes));
            } catch (IOException impossible) {
                throw new UncheckedIOException(impossible);
            }
        }
        return bytes.toByteArray();
    }

    static TextScreen decode(byte[] data) {
        if (data.length == 0) return null;
        var copy = new TextScreen(DisplayTier.THREE);
        try {
            copy.read(new DataInputStream(new ByteArrayInputStream(data)));
            return copy;
        } catch (IOException invalid) {
            return null;
        }
    }
}
