package com.shutterbug;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.shutterbug.gallery.SortMode;
import com.shutterbug.metadata.MetadataField;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ModConfig {
    public int advancementScreenshotDelayTicks = 40;
    public List<String> whitelistedWorlds = new ArrayList<>();

    // Gallery view settings (remembered between sessions)
    public SortMode gallerySort = SortMode.NEWEST;
    public int galleryThumbnailSize = 1; // 0 = small, 1 = medium, 2 = large
    public boolean galleryIncludeSubfolders = true;
    public boolean galleryGroupByDate = true;

    // After taking a screenshot
    public boolean enhancedChatMessage = true;  // chat message with Copy / Delete / View / Folder links
    public boolean copyOnCapture = false;       // put every new screenshot on the clipboard
    public boolean deleteToTrash = true;        // screenshots deleted in the mod go to the Recycle Bin / Trash
    public int shutterSound = 1;                // capture.ShutterSound.Choice: the sound a screenshot makes (0 = off)
    public int tooltipShotScale = 1;            // tooltip screenshots are saved this many times bigger (1 - 4)
    public int chatShotButton = 0;              // capture.ChatShot.ButtonPlace: where the chat window's button goes
    public boolean previewEnabled = true;       // small preview of the new screenshot
    public PreviewCorner previewCorner = PreviewCorner.TOP_RIGHT;
    public int previewDurationSeconds = 4;
    public int previewSize = 1;                 // 0 = small, 1 = medium, 2 = large

    // Screenshot metadata (coordinates, day, seed, ... written into the PNG)
    public boolean metadataEnabled = true;
    /** Global on/off per {@link MetadataField} name. Missing = on. */
    public Map<String, Boolean> metadataFields = new LinkedHashMap<>();
    /** Per world/server overrides of the global settings, keyed by the cleaned world/server name. */
    public Map<String, WorldMetadata> metadataWorlds = new LinkedHashMap<>();
    /** Only in config files from early test builds; moved into metadataWorlds (as "off") when loaded. */
    public List<String> metadataBlacklist;

    /** A world's override. null / missing entries mean "use the global setting". */
    public static class WorldMetadata {
        public Boolean enabled;
        public Map<String, Boolean> fields = new LinkedHashMap<>();

        public boolean isEmpty() {
            return enabled == null && (fields == null || fields.isEmpty());
        }
    }

    // Image editor (remembered between sessions)
    public int editorColor = 0xFF3B30;         // RGB
    public int editorStrokeWidth = 6;          // image pixels
    public List<Integer> editorRecentColors = new ArrayList<>();
    public int editorTextSize = 40;            // image pixels
    public int editorTextStyle = 1;            // 0 = plain, 1 = outline, 2 = background box
    public int editorBlurSize = 16;            // pixelate block size, image pixels
    public List<AdjustPreset> editorAdjustPresets = new ArrayList<>(); // the player's own color adjustment presets

    /** A color adjustment preset the player saved in the editor (the built-in ones are in ColorAdjust.Preset). */
    public static class AdjustPreset {
        public String name;
        public int brightness, contrast, saturation, warmth, vignette;
    }

    // Where screenshots are saved and browsed. null / empty = the game's own "screenshots" folder.
    public String screenshotDirectory;

    // Uploads. There is no built-in key: each player uses their own ImgBB API key or (registered before
    // Imgur closed registration) their own Imgur Client ID.
    public String uploadHost;                   // "catbox", "litterbox", "imgbb" or "imgur"
    public String catboxUserHash;               // optional: uploads belong to the account and can be deleted
    public int litterboxTime = 2;               // index into CatboxClient.LITTERBOX_TIMES (24 hours)
    public boolean catboxWarned = false;        // the player confirmed once that anonymous Catbox uploads are permanent
    public String imgbbApiKey;
    public String imgurClientId;
    public int uploadExpiry = 0;                // index into UPLOAD_EXPIRY_SECONDS (ImgBB only)
    public boolean uploadStripMetadata = true;  // remove coordinates, seed, ... from the uploaded copy
    public boolean uploadCopyLink = true;       // put the link on the clipboard when done
    public boolean uploadConfirm = true;        // ask before every upload
    public boolean uploadSmaller = true;        // upload PNGs as a 90% JPEG (much faster), not the original

    // Automatic death screenshots: only in these worlds / servers, and only for death types not switched off
    public List<String> deathWorlds = new ArrayList<>();
    public int deathDelayTicks = 20;
    public boolean deathShowScreen = true;      // the "You died!" screen in the picture, or just the world
    public List<String> deathTypesOff = new ArrayList<>(); // DeathType names, for worlds without their own
    /** Worlds with their own kinds of death switched off; missing = the global list above. */
    public Map<String, List<String>> deathWorldTypesOff = new LinkedHashMap<>();

    // Automatic event screenshots (EventShots): worlds, delay, EventType names switched off (global / per world)
    public List<String> eventWorlds = new ArrayList<>();
    public int eventDelayTicks = 20;
    public List<String> eventTypesOff = new ArrayList<>();
    public Map<String, List<String>> eventWorldTypesOff = new LinkedHashMap<>();
    /** Per world: the dimensions ("dim:...") and biomes ("biome:...") already seen there. */
    public Map<String, List<String>> eventSeen = new LinkedHashMap<>();

    // Automatic advancement screenshots: rarities (AdvancementType names: TASK, GOAL, CHALLENGE) switched off
    public List<String> advancementTypesOff = new ArrayList<>();
    /** Worlds with their own rarities switched off; missing = the global list above. */
    public Map<String, List<String>> advancementWorldTypesOff = new LinkedHashMap<>();

    // A panorama used as the title screen background (full path), or null for the game's own
    public String titlePanorama;

    // Photo mode (free camera)
    public boolean photoFreeze = true;          // freeze the world while in photo mode (singleplayer only)
    public float photoSpeed = 8f;               // blocks per second
    public int photoOrthoBehind = 32;           // orthographic: how far behind the camera is still drawn
    public int photoGrid = 0;                   // PhotoMode.Grid: off, thirds, golden ratio, center cross
    public boolean photoHideNameTags = false;   // hide name tags (and below-name scores) in photo mode
    public boolean photoHideClouds = false;     // hide clouds (vanilla and Better Clouds) in photo mode
    public int photoWeather = 0;                // PhotoMode.Weather: world, clear, rain, thunder (on screen only)
    public boolean photoHideSelf = false;       // photo mode: leave out your own player
    public boolean photoHidePlayers = false;    //   other players
    public boolean photoHideMobs = false;       //   mobs and animals
    public boolean photoHideItems = false;      //   dropped items and experience orbs
    public int photoFrame = 0;                  // PhotoMode.Aspect: the shape photo mode screenshots are cropped to
    public int photoTimer = 0;                  // index into PHOTO_TIMERS: seconds before a photo mode screenshot
    public boolean photoHideFog = false;        // no fog in photo mode
    public float photoBrightness = -1f;         // photo mode brightness, 0..2 (1 = vanilla Bright), or -1 for the game's
    public List<CameraSpot> photoSpots = new ArrayList<>();

    /** What a new photo mode preset saves (PhotoMode.PresetPart names); everything by default. */
    public List<String> photoPresetParts = new ArrayList<>(List.of(
            "POSITION", "VIEW", "ZOOM", "TILT", "TIME", "WEATHER", "SCENE", "FRAME"));

    /**
     * A photo mode preset (PresetsScreen; called a camera spot before, hence the names). It holds every value, but
     * only the parts listed are saved in it and loaded from it. One with a position in this place belongs to its
     * world and dimension; the others show everywhere.
     */
    public static class CameraSpot {
        public String name;
        public String world;
        public String dimension;
        public double x, y, z;
        public float yaw, pitch, roll;
        public float fov = 70f;
        public float orthoWidth = 48f;
        public String projection = "PERSPECTIVE";
        public boolean isometric;           // orthographic at the isometric angle
        public int timeOfDay = -1;
        // relative spots: x/y/z are an offset from your feet, and they show in every world and dimension
        public boolean relative;
        public boolean turnWithPlayer;      // relative: offset and direction are measured from the way you face
        /** The parts saved (PhotoMode.PresetPart names); null for spots saved before presets had parts. */
        public List<String> parts;
        public int weather;
        public float brightness = -1f;
        public boolean hideFog, hideClouds, hideNameTags, hideSelf, hidePlayers, hideMobs, hideItems;
        public int frame, grid;
    }
    public static final float MIN_PHOTO_SPEED = 1f, MAX_PHOTO_SPEED = 64f;
    public static final int[] PHOTO_TIMERS = {0, 3, 5, 10};
    public static final float MAX_PHOTO_BRIGHTNESS = 2f;
    public static final int MAX_ORTHO_BEHIND = 256;

    // Normal (F2) screenshots: what is in them besides the world
    public boolean screenshotShowHud = true;    // hotbar, health, crosshair, chat, ...
    public boolean screenshotShowHand = true;   // first-person hand and held item

    // High-resolution screenshots and panoramas
    public int hugeWidth = 3840;
    public int hugeHeight = 2160;
    public boolean hugeSmooth = false;          // render at twice the size and scale down: smoother edges
    public boolean hugeShowHud = false;         // include the hotbar, health, crosshair, ... in high-res shots
    public boolean hugeShowHand = false;        // include the first-person hand in high-res shots
    public int captureDelay = 0;                // index into CAPTURE_DELAYS, before a high-res shot or panorama
    public int panoramaSize = 1;                // index into PANORAMA_WIDTHS
    public boolean panoramaFaces = false;       // also keep the six cube faces (title screen panorama format)

    // Gallery favorites: full paths of starred screenshots
    public List<String> favoriteScreenshots = new ArrayList<>();

    /** ImgBB's automatic deletion choices: never, 1 hour, 1 day, 1 week, 30 days, 180 days. */
    public static final long[] UPLOAD_EXPIRY_SECONDS = {0, 3600, 86_400, 604_800, 2_592_000, 15_552_000};
    public static final String[] UPLOAD_EXPIRY_NAMES = {"Never", "After 1 hour", "After 1 day", "After 1 week",
            "After 30 days", "After 180 days"};

    public static final int MIN_PREVIEW_SECONDS = 1;
    public static final int MAX_PREVIEW_SECONDS = 15;
    public static final int MAX_ADVANCEMENT_DELAY_TICKS = 200;
    public static final int MIN_STROKE_WIDTH = 1;
    public static final int MAX_STROKE_WIDTH = 48;
    public static final int MAX_RECENT_COLORS = 8;
    public static final int MIN_TEXT_SIZE = 8;
    public static final int MAX_TEXT_SIZE = 200;
    public static final int MIN_HUGE_SIZE = 16;
    public static final int MAX_HUGE_SIZE = 32768;
    public static final int[] CAPTURE_DELAYS = {0, 3, 5, 10};
    /** Panorama widths; the height is half of it (360 x 180 degrees). */
    public static final int[] PANORAMA_WIDTHS = {2048, 4096, 8192};
    public static final int MIN_BLUR_SIZE = 4;
    public static final int MAX_BLUR_SIZE = 64;

    public enum PreviewCorner {
        TOP_RIGHT("Top right"),
        TOP_LEFT("Top left"),
        BOTTOM_RIGHT("Bottom right"),
        BOTTOM_LEFT("Bottom left");

        public final String label;

        PreviewCorner(String label) {
            this.label = label;
        }

        public boolean right() {
            return this == TOP_RIGHT || this == BOTTOM_RIGHT;
        }

        public boolean top() {
            return this == TOP_RIGHT || this == TOP_LEFT;
        }

        public PreviewCorner next() {
            PreviewCorner[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File FILE = new File(FabricLoader.getInstance().getConfigDir().toFile(), "shutterbug.json");

    public static ModConfig load() {
        if (FILE.exists()) {
            try (FileReader reader = new FileReader(FILE)) {
                ModConfig loaded = GSON.fromJson(reader, ModConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (IOException | JsonParseException e) {
                System.err.println("Failed to load config: " + e.getMessage());
            }
            // unreadable file: run with defaults. The next change would write over it, so a copy is kept first
            // (shutterbug.json.broken), for anyone who wants to get their settings back out of it by hand
            try {
                java.nio.file.Files.copy(FILE.toPath(), FILE.toPath().resolveSibling(FILE.getName() + ".broken"),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                System.err.println("Could not keep a copy of the unreadable config: " + e.getMessage());
            }
            return new ModConfig();
        }
        ModConfig config = new ModConfig();
        config.save();
        return config;
    }

    /** Older config files do not have the gallery fields, and hand-edited ones can hold bad values. */
    private void sanitize() {
        if (whitelistedWorlds == null) whitelistedWorlds = new ArrayList<>();
        metadataFields = metadataFields == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadataFields);
        metadataFields.values().removeIf(v -> v == null);
        Map<String, WorldMetadata> worlds = new LinkedHashMap<>();
        if (metadataWorlds != null) {
            metadataWorlds.forEach((name, w) -> {
                if (name == null || w == null) return;
                w.fields = w.fields == null ? new LinkedHashMap<>() : new LinkedHashMap<>(w.fields);
                w.fields.values().removeIf(v -> v == null);
                worlds.put(name, w);
            });
        }
        metadataWorlds = worlds;
        if (metadataBlacklist != null) {
            for (String world : metadataBlacklist) {
                if (world != null) worldMetadata(world).enabled = false;
            }
            metadataBlacklist = null;
        }
        if (editorRecentColors == null) editorRecentColors = new ArrayList<>();
        chatShotButton = Math.max(0, Math.min(3, chatShotButton));
        tooltipShotScale = Math.max(1, Math.min(4, tooltipShotScale));
        shutterSound = Math.max(0, Math.min(com.shutterbug.capture.ShutterSound.Choice.values().length - 1, shutterSound));
        if (editorAdjustPresets == null) editorAdjustPresets = new ArrayList<>();
        editorAdjustPresets.removeIf(p -> p == null || p.name == null || p.name.isBlank());
        editorRecentColors.removeIf(c -> c == null);
        editorColor &= 0xFFFFFF;
        editorStrokeWidth = Math.max(MIN_STROKE_WIDTH, Math.min(MAX_STROKE_WIDTH, editorStrokeWidth));
        editorTextSize = Math.max(MIN_TEXT_SIZE, Math.min(MAX_TEXT_SIZE, editorTextSize));
        editorTextStyle = Math.max(0, Math.min(2, editorTextStyle));
        editorBlurSize = Math.max(MIN_BLUR_SIZE, Math.min(MAX_BLUR_SIZE, editorBlurSize));
        hugeWidth = Math.max(MIN_HUGE_SIZE, Math.min(MAX_HUGE_SIZE, hugeWidth));
        hugeHeight = Math.max(MIN_HUGE_SIZE, Math.min(MAX_HUGE_SIZE, hugeHeight));
        captureDelay = Math.max(0, Math.min(CAPTURE_DELAYS.length - 1, captureDelay));
        panoramaSize = Math.max(0, Math.min(PANORAMA_WIDTHS.length - 1, panoramaSize));
        if (favoriteScreenshots == null) favoriteScreenshots = new ArrayList<>();
        if (deathWorlds == null) deathWorlds = new ArrayList<>();
        if (deathTypesOff == null) deathTypesOff = new ArrayList<>();
        if (deathWorldTypesOff == null) deathWorldTypesOff = new LinkedHashMap<>();
        if (advancementTypesOff == null) advancementTypesOff = new ArrayList<>();
        if (eventWorlds == null) eventWorlds = new ArrayList<>();
        if (eventTypesOff == null) eventTypesOff = new ArrayList<>();
        if (eventWorldTypesOff == null) eventWorldTypesOff = new LinkedHashMap<>();
        if (eventSeen == null) eventSeen = new LinkedHashMap<>();
        eventWorldTypesOff.values().removeIf(v -> v == null);
        eventSeen.values().removeIf(v -> v == null);
        eventDelayTicks = Math.max(0, Math.min(MAX_ADVANCEMENT_DELAY_TICKS, eventDelayTicks));
        if (advancementWorldTypesOff == null) advancementWorldTypesOff = new LinkedHashMap<>();
        deathWorldTypesOff.values().removeIf(v -> v == null);
        advancementWorldTypesOff.values().removeIf(v -> v == null);
        deathDelayTicks = Math.max(0, Math.min(MAX_ADVANCEMENT_DELAY_TICKS, deathDelayTicks));
        if (titlePanorama != null && titlePanorama.isBlank()) titlePanorama = null;
        if (!(photoSpeed >= MIN_PHOTO_SPEED)) photoSpeed = 8f;
        photoSpeed = Math.min(MAX_PHOTO_SPEED, photoSpeed);
        photoOrthoBehind = Math.max(0, Math.min(MAX_ORTHO_BEHIND, photoOrthoBehind));
        photoGrid = Math.max(0, Math.min(3, photoGrid));
        photoWeather = Math.max(0, Math.min(3, photoWeather));
        photoFrame = Math.max(0, Math.min(7, photoFrame));
        photoTimer = Math.max(0, Math.min(PHOTO_TIMERS.length - 1, photoTimer));
        if (!(photoBrightness >= 0)) photoBrightness = -1f;
        photoBrightness = Math.min(MAX_PHOTO_BRIGHTNESS, photoBrightness);
        if (photoSpots == null) photoSpots = new ArrayList<>();
        if (photoPresetParts == null) photoPresetParts = new ArrayList<>();
        photoSpots.removeIf(s -> s == null || s.name == null || s.world == null || s.dimension == null);
        favoriteScreenshots.removeIf(f -> f == null || f.isBlank());
        if (screenshotDirectory != null && screenshotDirectory.isBlank()) screenshotDirectory = null;
        if (imgurClientId != null) {
            imgurClientId = imgurClientId.trim();
            if (imgurClientId.isEmpty()) imgurClientId = null;
        }
        if (imgbbApiKey != null) {
            imgbbApiKey = imgbbApiKey.trim();
            if (imgbbApiKey.isEmpty()) imgbbApiKey = null;
        }
        if (catboxUserHash != null) {
            catboxUserHash = catboxUserHash.trim();
            if (catboxUserHash.isEmpty()) catboxUserHash = null;
        }
        litterboxTime = Math.max(0, Math.min(3, litterboxTime));
        if (com.shutterbug.upload.UploadHost.byId(uploadHost) == null) {
            // keep the site of players who already set a key; everyone else starts with Catbox (no setup needed)
            uploadHost = imgbbApiKey != null ? "imgbb" : imgurClientId != null ? "imgur" : "catbox";
        }
        uploadExpiry = Math.max(0, Math.min(UPLOAD_EXPIRY_SECONDS.length - 1, uploadExpiry));
        if (gallerySort == null) gallerySort = SortMode.NEWEST;
        galleryThumbnailSize = Math.max(0, Math.min(2, galleryThumbnailSize));
        if (previewCorner == null) previewCorner = PreviewCorner.TOP_RIGHT;
        previewDurationSeconds = Math.max(MIN_PREVIEW_SECONDS, Math.min(MAX_PREVIEW_SECONDS, previewDurationSeconds));
        previewSize = Math.max(0, Math.min(2, previewSize));
        advancementScreenshotDelayTicks = Math.max(0, advancementScreenshotDelayTicks);
    }

    // ------------------------------------------------------------------ automatic screenshot filters

    /** The kinds of death switched off in a world: its own list, or the global one. */
    public List<String> deathTypesOffIn(String world) {
        List<String> own = world != null ? deathWorldTypesOff.get(world) : null;
        return own != null ? own : deathTypesOff;
    }

    /** The event types switched off in a world: its own list, or the global one. */
    public List<String> eventTypesOffIn(String world) {
        List<String> own = world != null ? eventWorldTypesOff.get(world) : null;
        return own != null ? own : eventTypesOff;
    }

    /** The advancement rarities switched off in a world: its own list, or the global one. */
    public List<String> advancementTypesOffIn(String world) {
        List<String> own = world != null ? advancementWorldTypesOff.get(world) : null;
        return own != null ? own : advancementTypesOff;
    }

    // ------------------------------------------------------------------ metadata settings

    /** The override for a world, created (empty, so still following the global settings) if missing. */
    public WorldMetadata worldMetadata(String world) {
        return metadataWorlds.computeIfAbsent(world, k -> new WorldMetadata());
    }

    public boolean globalField(MetadataField field) {
        Boolean b = metadataFields.get(field.name());
        return b == null || b;
    }

    /** Whether metadata is written at all in this world (null world = main menu: global setting). */
    public boolean metadataEnabledFor(String world) {
        WorldMetadata w = world == null ? null : metadataWorlds.get(world);
        return w != null && w.enabled != null ? w.enabled : metadataEnabled;
    }

    public boolean fieldEnabledFor(String world, MetadataField field) {
        WorldMetadata w = world == null ? null : metadataWorlds.get(world);
        Boolean b = w == null ? null : w.fields.get(field.name());
        return b != null ? b : globalField(field);
    }

    /** The site uploads go to. */
    public com.shutterbug.upload.UploadHost uploadHost() {
        com.shutterbug.upload.UploadHost h = com.shutterbug.upload.UploadHost.byId(uploadHost);
        return h != null ? h : com.shutterbug.upload.UploadHost.CATBOX;
    }

    /** The player's key for a site, or null. */
    public String uploadKey(com.shutterbug.upload.UploadHost host) {
        return switch (host) {
            case IMGUR -> imgurClientId;
            case IMGBB -> imgbbApiKey;
            case CATBOX -> catboxUserHash;
            case LITTERBOX -> null;
        };
    }

    public void setUploadKey(com.shutterbug.upload.UploadHost host, String key) {
        String k = key == null || key.isBlank() ? null : key.trim();
        switch (host) {
            case IMGUR -> imgurClientId = k;
            case IMGBB -> imgbbApiKey = k;
            case CATBOX -> catboxUserHash = k;
            case LITTERBOX -> { }
        }
    }

    /**
     * Written through a temp file and then swapped in, so a crash or a full disk in the middle of saving never
     * leaves half a file (which would reset every setting on the next start).
     */
    public void save() {
        try {
            com.shutterbug.metadata.FileWrite.replace(FILE.toPath(),
                    GSON.toJson(this).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            System.err.println("Failed to save config: " + e.getMessage());
        }
    }
}