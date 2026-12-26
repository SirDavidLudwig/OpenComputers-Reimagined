package li.cil.oc;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.io.*;

record CaseFrame(int menu, String error, byte[] data) implements CustomPacketPayload {
    private static final Type<CaseFrame> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "terminal"));

    @Override public Type<CaseFrame> type() { return TYPE; }

    static void register() {
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CaseFrame::menu,
                ByteBufCodecs.stringUtf8(160), CaseFrame::error,
                ByteBufCodecs.byteArray(97000), CaseFrame::data, CaseFrame::new),
                (frame, context) -> context.queue(() -> {
                    if (context.getPlayer().containerMenu instanceof CaseMenu current && current.containerId == frame.menu)
                        current.receive(frame);
                }));
    }

    static CaseFrame capture(int id, String error, TextScreen screen) {
        var bytes = new ByteArrayOutputStream();
        if (screen != null && screen.isOn()) {
            try {
                screen.write(new DataOutputStream(bytes));
            } catch (IOException impossible) {
                throw new UncheckedIOException(impossible);
            }
        }
        return new CaseFrame(id, error.substring(0, Math.min(error.length(), 160)), bytes.toByteArray());
    }

    TextScreen screen() {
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
