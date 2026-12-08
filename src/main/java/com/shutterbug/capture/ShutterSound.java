package com.shutterbug.capture;

import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * The sound a screenshot makes once it is saved, as its preview comes up (the Screenshot sound setting): F2, clean
 * and high-res screenshots, panoramas, chat and tooltip shots, photo mode and the automatic ones.
 *
 * The sounds are the game's own (the trial chambers' vault and spawner shutters are the closest it has to a camera),
 * so the mod ships no audio files and resource packs that change those sounds change these too. They play on the
 * Interface channel, so its volume slider (Music & Sounds) applies.
 */
public final class ShutterSound {
    /** One sound of the game, at a pitch and volume, after a delay in ticks (1 tick = 50 ms). */
    private record Part(SoundEvent event, float pitch, float volume, int delay) {}

    /** The choices, in the order the setting goes through them (saved by number: keep the numbers). */
    public enum Choice {
        OFF("Off"),
        SHUTTER("Shutter",
                new Part(SoundEvents.VAULT_CLOSE_SHUTTER, 1.5f, 0.6f, 0)),
        FILM("Film camera",
                new Part(SoundEvents.VAULT_CLOSE_SHUTTER, 1.5f, 0.6f, 0),
                new Part(SoundEvents.CRAFTER_CRAFT, 1.4f, 0.35f, 5)),
        SOFT("Soft shutter",
                new Part(SoundEvents.TRIAL_SPAWNER_CLOSE_SHUTTER, 1.6f, 0.45f, 0)),
        PAPER("Paper",
                new Part(SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1.2f, 0.6f, 0));

        public final String label;
        private final Part[] parts;

        Choice(String label, Part... parts) {
            this.label = label;
            this.parts = parts;
        }
    }

    /** Screenshots saved this close together make one sound. */
    private static final long QUIET_MS = 150;
    private static long lastPlayed;

    private ShutterSound() {}

    public static Choice choice() {
        var cfg = Shutterbug.config;
        int i = cfg != null ? cfg.shutterSound : Choice.SHUTTER.ordinal();
        return Choice.values()[Math.max(0, Math.min(Choice.values().length - 1, i))];
    }

    /** A screenshot was saved and its preview is coming up: plays the chosen sound. Main thread. */
    public static void play() {
        long now = System.currentTimeMillis();
        if (now - lastPlayed < QUIET_MS) return;
        lastPlayed = now;
        play(choice());
    }

    /** Plays a sound now (the settings play the one picked, to hear it). Main thread. */
    public static void play(Choice choice) {
        try {
            var sounds = Minecraft.getInstance().getSoundManager();
            for (Part p : choice.parts) {
                var sound = SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(p.event()), p.pitch(), p.volume());
                if (p.delay() > 0) {
                    sounds.playDelayed(sound, p.delay());
                } else {
                    sounds.play(sound);
                }
            }
        } catch (Throwable t) {
            // never worth failing a screenshot over
            org.slf4j.LoggerFactory.getLogger("shutterbug").warn("Could not play the screenshot sound", t);
        }
    }
}
