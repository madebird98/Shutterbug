package com.shutterbug;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.HashSet;
import java.util.Set;

/**
 * Kinds of death for automatic death screenshots, told apart by the death message's translation key
 * ("death.attack.lava", "death.fell.accident.ladder", ...). Being killed by someone is a player death when the
 * killer's name is one of the players on the server (or the key says so), otherwise a mob death.
 */
public enum DeathType {
    FALL("Falling", "Fall damage, flying into a wall, landing on a stalagmite"),
    FIRE("Fire & lava", "Burning, lava, magma blocks"),
    DROWNING("Drowning & suffocation", "Drowning, suffocating in a wall, cramming, drying out"),
    EXPLOSION("Explosions", "Creepers, TNT, end crystals, beds and respawn anchors, fireworks"),
    MOB("Killed by mobs", "Hit, shot or blown up by a mob"),
    PLAYER("Killed by players", "Hit, shot or blown up by another player"),
    VOID("The void", "Falling out of the world or into the world border"),
    OTHER("Everything else", "Starving, freezing, cactus, berry bushes, lightning, magic, /kill and the rest");

    public final String label;
    public final String description;

    DeathType(String label, String description) {
        this.label = label;
        this.description = description;
    }

    /** Death messages that name whoever did it: player or mob, depending on who that was. */
    private static final String[] ATTACKS = {"attack.mob", "attack.player", "attack.arrow", "attack.trident",
            "attack.thrown", "attack.fireball", "attack.witherSkull", "attack.sting", "attack.sonic_boom",
            "attack.mace_smash", "attack.spit", "attack.thorns", "attack.indirectMagic"};

    public static DeathType classify(Component message, Minecraft mc) {
        if (!(message.getContents() instanceof TranslatableContents t)) return OTHER;
        String key = t.getKey();
        if (!key.startsWith("death.")) return OTHER;
        String k = key.substring("death.".length());

        if (k.startsWith("fell.") || k.startsWith("attack.fall") || k.startsWith("attack.flyIntoWall")
                || k.startsWith("attack.stalagmite")) return FALL;
        if (k.startsWith("attack.inFire") || k.startsWith("attack.onFire") || k.startsWith("attack.lava")
                || k.startsWith("attack.hotFloor") || k.startsWith("attack.campfire")) return FIRE;
        if (k.startsWith("attack.drown") || k.startsWith("attack.inWall") || k.startsWith("attack.cramming")
                || k.startsWith("attack.dryout")) return DROWNING;
        if (k.startsWith("attack.explosion") || k.startsWith("attack.badRespawnPoint")
                || k.startsWith("attack.fireworks")) return EXPLOSION;
        if (k.startsWith("attack.outOfWorld") || k.startsWith("attack.outsideBorder")) return VOID;
        for (String attack : ATTACKS) {
            if (k.startsWith(attack)) {
                if (k.startsWith("attack.player")) return PLAYER;
                Object[] args = t.getArgs();
                String killer = args.length > 1 ? text(args[1]) : null;
                return killer != null && playerNames(mc).contains(killer) ? PLAYER : MOB;
            }
        }
        return OTHER;
    }

    private static String text(Object arg) {
        if (arg instanceof Component c) return c.getString();
        return arg != null ? arg.toString() : null;
    }

    private static Set<String> playerNames(Minecraft mc) {
        Set<String> names = new HashSet<>();
        if (mc.getConnection() != null) {
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                names.add(info.getProfile().name());
            }
        }
        return names;
    }
}
