package li.cil.oc.network.protocol.common.custom;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.OpenComputers;
import li.cil.oc.client.resources.sounds.CaseSound;
import li.cil.oc.core.runtime.Beep;
import li.cil.oc.world.level.block.entity.ComputerCaseEntity;
import li.cil.oc.world.level.block.entity.DiskDriveEntity;
import li.cil.oc.world.level.block.entity.RelayEntity;
import li.cil.oc.world.level.block.entity.RaidEntity;
import li.cil.oc.world.level.block.entity.RackEntity;
import li.cil.oc.world.level.block.entity.RobotEntity;
import li.cil.oc.world.level.block.entity.RackDrive;
import li.cil.oc.world.level.block.entity.ServerBlade;
import li.cil.oc.world.level.block.entity.WiredEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;

public record CaseSignal(BlockPos pos, int bay, String event, Optional<Beep> tone) implements CustomPacketPayload {
    private static final Type<CaseSignal> TYPE = new Type<>(OpenComputers.id("case_signal"));

    @Override public Type<CaseSignal> type() { return TYPE; }

    public static void register() {
        var beep = StreamCodec.composite(ByteBufCodecs.VAR_INT, Beep::frequency,
                ByteBufCodecs.VAR_INT, Beep::milliseconds, ByteBufCodecs.stringUtf8(32), Beep::pattern, Beep::new);
        NetworkManager.registerS2C(TYPE, StreamCodec.composite(BlockPos.STREAM_CODEC, CaseSignal::pos, ByteBufCodecs.VAR_INT, CaseSignal::bay,
                ByteBufCodecs.stringUtf8(16), CaseSignal::event, ByteBufCodecs.optional(beep), CaseSignal::tone,
                CaseSignal::new), (signal, context) -> context.queue(() -> {
            var level = context.getPlayer().level();
            if (!level.isLoaded(signal.pos)) return;
            var entity = level.getBlockEntity(signal.pos);
            if (entity instanceof RelayEntity relay && signal.event.equals("relay"))
                relay.markActivity();
            else if (entity instanceof RaidEntity raid) {
                if (signal.event.equals("raid_error")) raid.markError();
                if (signal.event.equals("hdd_access")) {
                    raid.markActivity();
                    CaseSound.play(signal);
                }
            }
            else if (entity instanceof ComputerCaseEntity computer) CaseSound.receive(computer.feedback, signal);
            else if (entity instanceof RobotEntity robot) CaseSound.receive(robot.feedback, signal);
            else if (entity instanceof RackEntity rack && signal.bay >= 0 && signal.bay < RackEntity.BAYS)
                CaseSound.receive(rack.feedback(signal.bay), signal);
            // The sound packet can arrive before this tick's placement update.
            else if (signal.event.startsWith("floppy_")) {
                if (entity instanceof DiskDriveEntity drive && signal.event.equals("floppy_access"))
                    drive.markActivity();
                CaseSound.play(signal);
            }
        }));
    }

    public static void send(WiredEntity computer, String event, Beep tone) {
        if (!(computer.getLevel() instanceof ServerLevel level) || computer.isRemoved()) return;
        var pos = computer.getBlockPos();
        int bay = switch (computer) {
            case ServerBlade blade -> blade.bay;
            case RackDrive drive -> drive.bay;
            default -> -1;
        };
        var signal = new CaseSignal(pos, bay, event, Optional.ofNullable(tone));
        for (var player : level.players())
            if (pos.closerToCenterThan(player.position(), 16)) NetworkManager.sendToPlayer(player, signal);
    }
}
