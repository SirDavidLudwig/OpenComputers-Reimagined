package li.cil.oc;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.core.runtime.Beep;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;

record CaseSignal(BlockPos pos, String event, Optional<Beep> tone) implements CustomPacketPayload {
    private static final Type<CaseSignal> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, "case_signal"));

    @Override public Type<CaseSignal> type() { return TYPE; }

    static void register() {
        var beep = StreamCodec.composite(ByteBufCodecs.VAR_INT, Beep::frequency,
                ByteBufCodecs.VAR_INT, Beep::milliseconds, ByteBufCodecs.stringUtf8(32), Beep::pattern, Beep::new);
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(BlockPos.STREAM_CODEC, CaseSignal::pos,
                ByteBufCodecs.stringUtf8(16), CaseSignal::event, ByteBufCodecs.optional(beep), CaseSignal::tone,
                CaseSignal::new), (signal, context) -> context.queue(() -> {
            var level = context.getPlayer().level();
            if (!level.isLoaded(signal.pos)) return;
            var entity = level.getBlockEntity(signal.pos);
            if (entity instanceof RelayEntity relay && signal.event.equals("relay"))
                relay.activityUntil = level.getGameTime() + 20;
            else if (entity instanceof ComputerCaseEntity computer) CaseSound.receive(computer, signal);
            // The sound packet can arrive before this tick's placement update.
            else if (signal.event.startsWith("floppy_")) {
                if (entity instanceof DiskDriveEntity drive && signal.event.equals("floppy_access"))
                    drive.activityUntil = level.getGameTime() + 8;
                CaseSound.play(signal);
            }
        }));
    }

    static void send(WiredEntity computer, String event, Beep tone) {
        if (!(computer.getLevel() instanceof ServerLevel level) || computer.isRemoved()) return;
        var pos = computer.getBlockPos();
        var signal = new CaseSignal(pos, event, Optional.ofNullable(tone));
        for (var player : level.players())
            if (pos.closerToCenterThan(player.position(), 16)) NetworkManager.sendToPlayer(player, signal);
    }
}
