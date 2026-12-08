package com.shutterbug;

import com.shutterbug.capture.BigCapture;
import com.shutterbug.mixin.BossHealthOverlayAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.warden.Warden;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Automatic "event" screenshots: a new dimension or biome (the first time in this world), a boss dying near you,
 * a raid won. Only in the worlds on the list, and only for the kinds switched on (globally or for that world).
 *
 * "First time" is counted from when the world was added to the list: the dimension and biome you are in then
 * count as already seen, so turning it on in an old world doesn't take a picture of every biome you walk into.
 * Checks are cheap and spread out (the biome once a second, bosses and boss bars twice a second).
 */
public final class EventShots {
    private static final int SETTLE_TICKS = 60;   // after joining or changing dimension, before anything counts
    private static final double BOSS_RANGE = 128;

    private static ClientLevel level;             // to notice joining and dimension changes
    private static int settle;
    private static int ticks;
    private static final Set<Integer> bossesShot = new HashSet<>();
    private static final Set<UUID> raidsShot = new HashSet<>();
    private static final Deque<String[]> queue = new ArrayDeque<>(); // {label, file name part}
    private static int delay = -1;

    private EventShots() {}

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    /** End of every client tick. */
    public static void tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        ModConfig cfg = cfg();
        if (player == null || mc.level == null || cfg == null) {
            level = null;
            queue.clear();
            delay = -1;
            return;
        }
        String world = Shutterbug.getCurrentWorldName();
        if (world == null || !cfg.eventWorlds.contains(world)) {
            level = null; // adding this world later then counts as joining (so where you are isn't "new")
            return;
        }
        if (mc.level != level) {
            boolean joined = level == null;
            level = mc.level;
            settle = SETTLE_TICKS;
            bossesShot.clear();
            if (joined) raidsShot.clear();
            List<String> seen = cfg.eventSeen.get(world);
            String dim = dimension(mc);
            if (seen == null) {
                // the world was just added: where you are now doesn't count as new
                seen = new ArrayList<>();
                seen.add("dim:" + dim);
                String biome = biome(mc);
                if (biome != null) seen.add("biome:" + biome);
                cfg.eventSeen.put(world, seen);
                cfg.save();
            }
        }
        if (settle > 0) {
            settle--;
            if (settle == 0) checkDimension(mc, world);
        } else {
            ticks++;
            if (ticks % 20 == 0) checkBiome(mc, world);
            if (ticks % 10 == 0) {
                checkBosses(mc, world, player);
                checkRaids(mc, world);
            }
        }

        // one at a time, a moment after the event
        if (delay > 0) {
            delay--;
        } else if (delay == 0) {
            delay = -1;
            String[] shot = queue.poll();
            if (shot != null) BigCapture.takeEvent(mc, shot[0], shot[1]);
        }
        if (delay < 0 && !queue.isEmpty()) delay = Math.max(1, cfg.eventDelayTicks);
    }

    private static boolean on(String world, EventType type) {
        return !cfg().eventTypesOffIn(world).contains(type.name());
    }

    /** Marks an id as seen in this world; true if it wasn't before. */
    private static boolean firstTime(String world, String id) {
        List<String> seen = cfg().eventSeen.computeIfAbsent(world, w -> new ArrayList<>());
        if (seen.contains(id)) return false;
        seen.add(id);
        cfg().save();
        return true;
    }

    private static void checkDimension(Minecraft mc, String world) {
        String dim = dimension(mc);
        if (firstTime(world, "dim:" + dim) && on(world, EventType.NEW_DIMENSION)) {
            queue.add(new String[]{"Entered " + dimensionName(dim), "entered_" + Identifier.parse(dim).getPath()});
        }
        // the biome you arrive in is not a separate picture
        String biome = biome(mc);
        if (biome != null) firstTime(world, "biome:" + biome);
    }

    private static void checkBiome(Minecraft mc, String world) {
        String biome = biome(mc);
        if (biome == null) return;
        if (firstTime(world, "biome:" + biome) && on(world, EventType.NEW_BIOME)) {
            String name = biomeName(biome);
            queue.add(new String[]{"Discovered " + name, "discovered_" + Shutterbug.fileNamePart(name)});
        }
    }

    private static void checkBosses(Minecraft mc, String world, LocalPlayer player) {
        if (!on(world, EventType.BOSS)) return;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof EnderDragon || e instanceof WitherBoss || e instanceof ElderGuardian || e instanceof Warden)) continue;
            LivingEntity boss = (LivingEntity) e;
            if (!boss.isDeadOrDying() || bossesShot.contains(boss.getId())) continue;
            if (boss.distanceToSqr(player) > BOSS_RANGE * BOSS_RANGE) continue;
            bossesShot.add(boss.getId());
            String name = boss.getType().getDescription().getString();
            queue.add(new String[]{"Defeated " + name, "defeated_" + Shutterbug.fileNamePart(name)});
        }
    }

    private static void checkRaids(Minecraft mc, String world) {
        if (!on(world, EventType.RAID) || mc.gui == null || mc.gui.hud == null) return;
        for (LerpingBossEvent bar : ((BossHealthOverlayAccessor) mc.gui.hud.getBossOverlay()).shutterbug$events().values()) {
            if (raidsShot.contains(bar.getId())) continue;
            if (isRaidVictory(bar.getName())) {
                raidsShot.add(bar.getId());
                queue.add(new String[]{"Won a raid", "raid_victory"});
            }
        }
    }

    /** The raid bar reads "Raid - Victory" (event.minecraft.raid.victory.full) when a raid is won. */
    private static boolean isRaidVictory(Component name) {
        if (name.getContents() instanceof TranslatableContents t && t.getKey().startsWith("event.minecraft.raid.victory")) {
            return true;
        }
        for (Component part : name.getSiblings()) {
            if (part.getContents() instanceof TranslatableContents t && t.getKey().startsWith("event.minecraft.raid.victory")) {
                return true;
            }
        }
        return false;
    }

    private static String dimension(Minecraft mc) {
        return mc.level.dimension().identifier().toString();
    }

    private static String biome(Minecraft mc) {
        return mc.level.getBiome(mc.player.blockPosition()).unwrapKey().map(k -> k.identifier().toString()).orElse(null);
    }

    static String dimensionName(String id) {
        return switch (id) {
            case "minecraft:overworld" -> "the Overworld";
            case "minecraft:the_nether" -> "the Nether";
            case "minecraft:the_end" -> "the End";
            default -> titleCase(Identifier.parse(id).getPath());
        };
    }

    private static String biomeName(String id) {
        Identifier rl = Identifier.parse(id);
        String key = "biome." + rl.getNamespace() + "." + rl.getPath();
        String name = Component.translatable(key).getString();
        return name.equals(key) ? titleCase(rl.getPath()) : name;
    }

    private static String titleCase(String path) {
        StringBuilder sb = new StringBuilder();
        for (String w : path.split("[_/]")) {
            if (w.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(w.substring(0, 1).toUpperCase(Locale.ROOT)).append(w.substring(1));
        }
        return sb.toString();
    }
}
