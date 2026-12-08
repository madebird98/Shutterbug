package com.shutterbug.metadata;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Collects where and when a screenshot was taken and writes it into the PNG as text chunks.
 * Any PNG metadata viewer shows them (exiftool, online "PNG metadata" sites, GIMP, ...), and so does the
 * Info panel in the screenshot viewer. Which pieces are written is set per {@link MetadataField},
 * globally and per world/server.
 */
public final class ScreenshotMetadata {
    private static final Logger LOGGER = LoggerFactory.getLogger("shutterbug");
    private static final long TICKS_PER_DAY = 24000L;

    // Keyword names. "Software" and "Creation Time" are standard PNG keywords.
    public static final String SOFTWARE = "Software";
    public static final String CREATION_TIME = "Creation Time";
    public static final String TIMEZONE = "Timezone";
    public static final String VERSION = "Minecraft Version";
    public static final String PLAYER = "Player";
    public static final String WORLD = "World";
    public static final String SERVER = "Server";
    public static final String SERVER_ADDRESS = "Server Address";
    public static final String SEED = "Seed";
    public static final String DIMENSION = "Dimension";
    public static final String COORDINATES = "Coordinates";
    public static final String FACING = "Facing";
    public static final String BIOME = "Biome";
    public static final String DAY = "Day";
    public static final String TIME_OF_DAY = "Time of Day";
    public static final String WEATHER = "Weather";
    public static final String GAME_MODE = "Game Mode";
    public static final String DIFFICULTY = "Difficulty";
    public static final String LOOKING_AT = "Looking At";
    public static final String SCREENSHOT_TYPE = "Screenshot Type";
    public static final String EDITED = "Edited";

    private ScreenshotMetadata() {}

    /**
     * Which fields to write for a screenshot taken right now, from the global settings and this world's
     * override. Returns null when metadata is turned off here.
     */
    public static Predicate<MetadataField> fieldsHere() {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null) return null;
        String world = Shutterbug.getCurrentWorldName();
        if (!cfg.metadataEnabledFor(world)) return null;
        return field -> cfg.fieldEnabledFor(world, field);
    }

    /** The current local date and time, with the UTC offset only if asked for. */
    public static String now(boolean withZone) {
        OffsetDateTime t = OffsetDateTime.now().withNano(0);
        return withZone ? t.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                : t.toLocalDateTime().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    /**
     * Snapshot of the game state, only the fields that are switched on. Must run on the client thread
     * (reads the level and the player). Never throws; whatever cannot be read is left out.
     */
    public static Map<String, String> capture(Predicate<MetadataField> on) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            captureInto(new Writer(m, on), Minecraft.getInstance());
        } catch (Throwable t) {
            LOGGER.warn("Could not collect all screenshot metadata", t);
        }
        return m;
    }

    /** Puts values into the map only when their field is switched on. */
    private record Writer(Map<String, String> m, Predicate<MetadataField> on) {
        boolean has(MetadataField f) {
            return on.test(f);
        }

        void put(MetadataField f, String key, String value) {
            if (value != null && on.test(f)) m.put(key, value);
        }
    }

    private static void captureInto(Writer w, Minecraft mc) {
        String mcVersion = SharedConstants.getCurrentVersion().name();
        if (w.has(MetadataField.VERSION)) {
            String modVersion = FabricLoader.getInstance().getModContainer("shutterbug")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
            w.put(MetadataField.VERSION, SOFTWARE, "Minecraft " + mcVersion + " - Shutterbug " + modVersion);
            w.put(MetadataField.VERSION, VERSION, mcVersion);
        }
        boolean zone = w.has(MetadataField.TIMEZONE);
        w.put(MetadataField.CREATION_TIME, CREATION_TIME, now(zone));
        if (zone) {
            ZoneId id = ZoneId.systemDefault();
            String offset = OffsetDateTime.now(id).getOffset().getId();
            w.put(MetadataField.TIMEZONE, TIMEZONE, id.getId() + " (UTC" + ("Z".equals(offset) ? "+00:00" : offset) + ")");
        }

        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player != null) {
            w.put(MetadataField.PLAYER, PLAYER, player.getName().getString());
        }

        // world / server
        IntegratedServer local = mc.getSingleplayerServer();
        ServerData server = mc.getCurrentServer();
        if (local != null) {
            w.put(MetadataField.WORLD, WORLD, local.getWorldData().getLevelName());
            if (w.has(MetadataField.SEED)) {
                w.put(MetadataField.SEED, SEED, String.valueOf(local.overworld().getSeed()));
            }
        } else if (server != null) {
            w.put(MetadataField.WORLD, SERVER, server.name);
            if (server.ip != null && !server.ip.isBlank()) {
                w.put(MetadataField.SERVER_ADDRESS, SERVER_ADDRESS, server.isRealm() ? "Realm" : server.ip);
            }
        }
        if (player == null || level == null) {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, "Menu");
            return;
        }

        w.put(MetadataField.DIMENSION, DIMENSION, level.dimension().identifier().toString());
        if (com.shutterbug.photo.PhotoMode.active()) {
            // the photo camera: feet where /tp would put you to see the same view
            double feetY = com.shutterbug.photo.PhotoMode.y() - player.getEyeHeight();
            w.put(MetadataField.COORDINATES, COORDINATES, String.format(Locale.ROOT, "%.1f, %.1f, %.1f",
                    com.shutterbug.photo.PhotoMode.x(), feetY, com.shutterbug.photo.PhotoMode.z()));
            float yaw = Mth.wrapDegrees(com.shutterbug.photo.PhotoMode.yaw());
            w.put(MetadataField.FACING, FACING, String.format(Locale.ROOT, "%s (yaw %.1f, pitch %.1f)",
                    capitalize(net.minecraft.core.Direction.fromYRot(yaw).getSerializedName()), yaw,
                    com.shutterbug.photo.PhotoMode.pitch()));
        } else {
            w.put(MetadataField.COORDINATES, COORDINATES,
                    String.format(Locale.ROOT, "%.1f, %.1f, %.1f", player.getX(), player.getY(), player.getZ()));
            float yaw = Mth.wrapDegrees(player.getYRot());
            w.put(MetadataField.FACING, FACING, String.format(Locale.ROOT, "%s (yaw %.1f, pitch %.1f)",
                    capitalize(player.getDirection().getSerializedName()), yaw, player.getXRot()));
        }

        if (w.has(MetadataField.BIOME)) {
            BlockPos pos = player.blockPosition();
            level.getBiome(pos).unwrapKey().ifPresent(k -> w.put(MetadataField.BIOME, BIOME, k.identifier().toString()));
        }

        long clock = level.getOverworldClockTime();
        long dayTicks = Math.floorMod(clock, TICKS_PER_DAY);
        w.put(MetadataField.DAY, DAY, String.valueOf(Math.floorDiv(clock, TICKS_PER_DAY)));
        // tick 0 is 06:00 in the morning
        long minutes = (dayTicks + 6000) % TICKS_PER_DAY * 1440 / TICKS_PER_DAY;
        w.put(MetadataField.TIME_OF_DAY, TIME_OF_DAY,
                String.format(Locale.ROOT, "%02d:%02d (%d ticks)", minutes / 60, minutes % 60, dayTicks));
        w.put(MetadataField.WEATHER, WEATHER, level.isThundering() ? "Thunderstorm" : level.isRaining() ? "Rain" : "Clear");

        if (mc.gameMode != null) {
            GameType mode = mc.gameMode.getPlayerMode();
            w.put(MetadataField.GAME_MODE, GAME_MODE, capitalize(mode.getName()));
        }
        String difficulty = capitalize(level.getDifficulty().getSerializedName());
        w.put(MetadataField.DIFFICULTY, DIFFICULTY, level.getLevelData().isHardcore() ? difficulty + " (Hardcore)" : difficulty);

        HitResult hit = mc.hitResult;
        if (w.has(MetadataField.LOOKING_AT) && hit instanceof BlockHitResult bhr && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos at = bhr.getBlockPos();
            String block = BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).toString();
            w.put(MetadataField.LOOKING_AT, LOOKING_AT, block + " at " + at.getX() + ", " + at.getY() + ", " + at.getZ());
        }

        if (Shutterbug.regionShotType != null) {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, Shutterbug.regionShotType);
        } else if (Shutterbug.eventScreenshotMessage != null) {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, "Event: " + Shutterbug.eventScreenshotMessage);
        } else if (Shutterbug.deathScreenshotMessage != null) {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, "Death: " + Shutterbug.deathScreenshotMessage);
        } else if (Shutterbug.isAdvancementScreenshot && Shutterbug.pendingAdvancementName != null) {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, "Advancement: " + Shutterbug.pendingAdvancementName);
        } else {
            w.put(MetadataField.SCREENSHOT_TYPE, SCREENSHOT_TYPE, com.shutterbug.photo.PhotoMode.active()
                    ? com.shutterbug.photo.PhotoMode.describe() : "Manual");
        }
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        String spaced = s.replace('_', ' ');
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** Writes the captured values into a saved PNG. Blocking; call from a background / IO thread. */
    public static void write(Path file, Map<String, String> values) {
        if (values == null || values.isEmpty()) return;
        try {
            PngText.addToFile(file, values);
        } catch (Throwable t) {
            LOGGER.warn("Could not write metadata to {}", file, t);
        }
    }
}
