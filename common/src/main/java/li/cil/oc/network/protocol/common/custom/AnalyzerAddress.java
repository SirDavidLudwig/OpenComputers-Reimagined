package li.cil.oc.network.protocol.common.custom;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.OpenComputers;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public record AnalyzerAddress(BlockPos pos, UUID address) implements CustomPacketPayload {
    private static final Type<AnalyzerAddress> TYPE = new Type<>(OpenComputers.id("analyzer_address"));

    @Override public Type<AnalyzerAddress> type() { return TYPE; }

    public void send(ServerPlayer player) { NetworkManager.sendToPlayer(player, this); }

    public static final class Clipboard {
        private BlockPos requested;
        private long time;

        public void request(BlockPos pos) {
            requested = Minecraft.getInstance().hasControlDown() ? pos.immutable() : null;
            time = System.nanoTime();
        }

        public void register() {
            NetworkManager.registerS2C(TYPE, StreamCodec.composite(BlockPos.STREAM_CODEC, AnalyzerAddress::pos,
                    UUIDUtil.STREAM_CODEC, AnalyzerAddress::address, AnalyzerAddress::new),
                    (reply, context) -> context.queue(() -> {
                        if (!reply.pos.equals(requested) || System.nanoTime() - time > 5_000_000_000L) return;
                        requested = null;
                        Minecraft.getInstance().keyboardHandler.setClipboard(reply.address.toString());
                        context.getPlayer().sendOverlayMessage(Component.translatable("analyzer.opencomputers.copied"));
                    }));
        }
    }
}
