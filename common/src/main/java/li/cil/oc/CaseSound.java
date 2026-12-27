package li.cil.oc;

import li.cil.oc.core.runtime.Beep;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

final class CaseSound extends AbstractTickableSoundInstance {
    private final ComputerCaseEntity computer;
    private final Beep tone;
    private final boolean fault;
    private int index, remaining;

    private static SoundEvent event(String name) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(OpenComputers.MOD_ID, name));
    }

    static void hum(ComputerCaseEntity computer) {
        var client = Minecraft.getInstance();
        if (client.player == null || !computer.getBlockPos().closerToCenterThan(client.player.position(), 16)
                || computer.humming.getAsBoolean() || computer.worldTime() % 10 != 0) return;
        var manager = client.getSoundManager();
        var sound = new CaseSound(computer, null, false, 0);
        manager.play(sound);
        computer.humming = () -> manager.isActive(sound);
    }

    static void receive(ComputerCaseEntity computer, CaseSignal signal) {
        var manager = Minecraft.getInstance().getSoundManager();
        long now = computer.worldTime();
        switch (signal.event()) {
            case "floppy_access", "hdd_access" -> {
                computer.activityUntil = now + 8;
                if (signal.event().equals("hdd_access")) {
                    if (now < computer.nextHdd) return;
                    computer.nextHdd = now + 10;
                } else {
                    if (now < computer.nextFloppy) return;
                    computer.nextFloppy = now + 10;
                }
            }
            case "floppy_insert", "floppy_eject" -> {}
            case "beep", "fault" -> {
                signal.tone().ifPresent(tone -> {
                    boolean fault = signal.event().equals("fault");
                    computer.fault = fault;
                    // Minecraft clamps pitch to [0.5, 2]. Four samples cover the speaker range.
                    int hz = tone.frequency();
                    int base = hz <= 80 ? 40 : hz <= 320 ? 160 : hz <= 1280 ? 640 : 1000;
                    computer.stopTone.run();
                    var sound = new CaseSound(computer, tone, fault, base);
                    manager.play(sound);
                    computer.stopTone = sound::stop;
                });
                return;
            }
            default -> { return; }
        }
        play(signal);
    }

    static void play(CaseSignal signal) {
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(event(signal.event()), SoundSource.BLOCKS, 0.5f, 1,
                SoundInstance.createUnseededRandom(), signal.pos()));
    }

    private CaseSound(ComputerCaseEntity computer, Beep tone, boolean fault, int base) {
        super(event(tone == null ? "computer_running" : "tone_" + base), SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.computer = computer;
        this.fault = fault;
        this.tone = tone;
        var pos = computer.getBlockPos();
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
        if (computer.isRemoved() || computer.getLevel() != client.level || client.player == null
                || !computer.getBlockPos().closerToCenterThan(client.player.position(), 16)
                || !(fault ? computer.fault : computer.powered())) {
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
