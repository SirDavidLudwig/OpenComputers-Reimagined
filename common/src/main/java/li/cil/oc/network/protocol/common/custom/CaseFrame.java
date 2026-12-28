package li.cil.oc.network.protocol.common.custom;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.world.inventory.CaseMenu;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.io.*;

public record CaseFrame(int menu, String error) implements CustomPacketPayload {
    private static final Type<CaseFrame> TYPE = new Type<>(OpenComputers.id("terminal"));

    @Override public Type<CaseFrame> type() { return TYPE; }

    public static void register() {
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CaseFrame::menu,
                ByteBufCodecs.stringUtf8(160), CaseFrame::error, CaseFrame::new),
                (frame, context) -> context.queue(() -> {
                    if (context.getPlayer().containerMenu instanceof CaseMenu current && current.containerId == frame.menu)
                        current.setError(frame.error);
                }));
    }

    public CaseFrame {
        error = error.substring(0, Math.min(error.length(), 160));
    }

    public static byte[] encode(TextScreen screen) {
        return screen != null && screen.isOn() ? snapshot(screen) : new byte[0];
    }

    public static byte[] snapshot(TextScreen screen) {
        var bytes = new ByteArrayOutputStream();
        try {
            screen.write(new DataOutputStream(bytes));
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    public static TextScreen decode(byte[] data) {
        return decode(data, DisplayTier.THREE);
    }

    public static TextScreen decode(byte[] data, DisplayTier tier) {
        if (data.length == 0) return null;
        var copy = new TextScreen(tier);
        try {
            var input = new DataInputStream(new ByteArrayInputStream(data));
            copy.read(input);
            return input.available() == 0 ? copy : null;
        } catch (IOException invalid) {
            return null;
        }
    }
}
