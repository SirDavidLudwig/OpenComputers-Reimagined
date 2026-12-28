package li.cil.oc.client.resources.sounds;

import li.cil.oc.OpenComputers;
import li.cil.oc.core.runtime.Beep;
import li.cil.oc.network.protocol.common.custom.CaseSignal;
import li.cil.oc.world.level.block.entity.ComputerFeedback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

public final class CaseSound extends AbstractTickableSoundInstance {
    private final ComputerFeedback computer;
    private final Beep tone;
    private final boolean fault;
    private int index, remaining;

    private static SoundEvent event(String name) {
        return SoundEvent.createVariableRangeEvent(OpenComputers.id(name));
    }

    public static void hum(ComputerFeedback computer) {
        var client = Minecraft.getInstance();
        if (client.player == null || !computer.block.getBlockPos().closerToCenterThan(client.player.position(), 16)
                || computer.isHumming() || computer.block.getLevel().getGameTime() % 10 != 0) return;
        var manager = client.getSoundManager();
        var sound = new CaseSound(computer, null, false, 0);
        manager.play(sound);
        computer.trackHum(() -> manager.isActive(sound));
    }

    public static void receive(ComputerFeedback computer, CaseSignal signal) {
        var manager = Minecraft.getInstance().getSoundManager();
        switch (signal.event()) {
            case "floppy_access", "hdd_access" -> {
                if (!computer.markDiskAccess(signal.event().equals("hdd_access"))) return;
            }
            case "floppy_insert", "floppy_eject" -> {}
            case "beep", "fault" -> {
                signal.tone().ifPresent(tone -> {
                    boolean fault = signal.event().equals("fault");
                    // Minecraft clamps pitch to [0.5, 2]. Four samples cover the speaker range.
                    int hz = tone.frequency();
                    int base = hz <= 80 ? 40 : hz <= 320 ? 160 : hz <= 1280 ? 640 : 1000;
                    var sound = new CaseSound(computer, tone, fault, base);
                    computer.startTone(fault, sound::stop);
                    manager.play(sound);
                });
                return;
            }
            default -> { return; }
        }
        play(signal);
    }

    public static void play(CaseSignal signal) {
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(event(signal.event()), SoundSource.BLOCKS, 0.5f, 1,
                SoundInstance.createUnseededRandom(), signal.pos()));
    }

    private CaseSound(ComputerFeedback computer, Beep tone, boolean fault, int base) {
        super(event(tone == null ? "computer_running" : "tone_" + base), SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.computer = computer;
        this.fault = fault;
        this.tone = tone;
        var pos = computer.block.getBlockPos();
        x = pos.getX() + 0.5;
        y = pos.getY() + 0.5;
        z = pos.getZ() + 0.5;
        looping = true;
        volume = 0.5f;
        if (tone != null) {
            pitch = (float) tone.frequency() / base;
            remaining = duration();
        }
    }

    private int duration() {
        return Math.ceilDiv(tone.milliseconds() * (tone.pattern().charAt(index) == '-' ? 2 : 1), 50);
    }

    @Override public void tick() {
        if (isStopped()) return;
        var client = Minecraft.getInstance();
        if (computer.block.isRemoved() || computer.block.getLevel() != client.level || client.player == null
                || !computer.block.getBlockPos().closerToCenterThan(client.player.position(), 16)
                || !(fault ? computer.hasFault() : computer.powered())) {
            stop();
        } else if (tone != null && --remaining <= 0) {
            if (remaining < 0) {
                volume = 0.5f;
                remaining = duration();
            } else if (++index == tone.pattern().length()) stop();
            else volume = 0;
        }
    }
}
