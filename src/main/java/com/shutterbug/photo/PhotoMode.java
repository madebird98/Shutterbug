package com.shutterbug.photo;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.capture.BigCapture;
import com.shutterbug.gallery.GalleryCompat;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Photo mode: the camera leaves the player and flies freely, the HUD is hidden, and the view can be
 * perspective (with any field of view and roll), orthographic or isometric. The camera can also circle a block
 * or you (orbit), or keep facing you.
 *
 * Nothing here swaps the camera entity (the way Freecam does it). The player stays the camera entity, and the
 * camera's position and rotation are set right after vanilla lines them up with the player (see
 * CameraPhotoMixin). The player stands still: movement keys move the camera, the mouse turns it, scrolling
 * zooms. In singleplayer the world can be frozen while you set up the shot.
 */
public final class PhotoMode {
    public enum Projection {
        PERSPECTIVE("Perspective"),
        ORTHOGRAPHIC("Orthographic");

        public final String label;

        Projection(String label) {
            this.label = label;
        }

        Projection next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    /** True isometric: every axis at the same angle to the picture, atan(1 / sqrt 2). */
    public static final float ISO_PITCH = 35.264f;
    public static final float MIN_FOV = 2f, MAX_FOV = 150f;
    public static final float MIN_ORTHO = 2f, MAX_ORTHO = 1024f;

    private static boolean active;
    private static double x, y, z;
    private static double vx, vy, vz;
    private static float yaw, pitch, roll;
    private static float fov = 70f;
    private static float orthoWidth = 48f;
    private static Projection projection = Projection.PERSPECTIVE;
    private static double isoTurn;
    private static long lastFrame;
    private static boolean savedHudHidden;
    private static ClientLevel level;

    // freezing the integrated server (what /tick freeze does)
    private static volatile boolean froze;

    // culling that guesses what is hidden from one point; wrong for parallel (orthographic) views
    private static boolean cullingOff;
    private static boolean savedSmartCull;
    private static Boolean savedEntityCulling;
    private static Boolean savedFaceCulling;


    private static long hintUntil;
    private static String status;
    private static long statusUntil;

    private PhotoMode() {}

    public static boolean active() {
        return active;
    }

    /** Orthographic or isometric (but panoramas are always drawn in perspective). */
    public static boolean orthographic() {
        return active && projection != Projection.PERSPECTIVE;
    }

    /** Orthographic views can lock to the isometric angle (35.26° down, on a diagonal). */
    private static boolean isometricAngle;

    /** Orthographic with the isometric angle on. */
    public static boolean isometric() {
        return projection == Projection.ORTHOGRAPHIC && isometricAngle;
    }

    static boolean isometricAngle() {
        return isometricAngle;
    }

    static void setIsometricAngle(boolean on) {
        isometricAngle = on;
        isoTurn = 0;
        if (isometric()) snapIsometric();
    }

    public static Projection projection() {
        return projection;
    }

    public static double x() { return x; }
    public static double y() { return y; }
    public static double z() { return z; }
    public static float yaw() { return yaw; }
    public static float pitch() { return pitch; }
    public static float roll() { return roll; }
    public static float fov() { return fov; }
    public static float orthoWidth() { return orthoWidth; }

    // ---- time of day (see ClientClockInstanceMixin)
    private static int timeOfDay = -1; // ticks into the day (0 = 6:00), or -1 for the world's own time

    /** The time of day photo mode shows, or -1 (also outside photo mode) for the world's own. */
    public static int timeOfDay() {
        return active ? timeOfDay : -1;
    }

    static void setTimeOfDay(int ticks) {
        timeOfDay = ticks < 0 ? -1 : Math.floorMod(ticks, 24000);
    }

    /** The time of day on screen right now: photo mode's, or the world's. */
    static int shownTimeOfDay(Minecraft mc) {
        if (timeOfDay() >= 0) return timeOfDay;
        return mc.level != null ? (int) Math.floorMod(mc.level.getDefaultClockTime(), 24000L) : 6000;
    }

    // ---- presets (PresetsScreen); saved as "camera spots" before they could hold more than the camera

    /** "minecraft:overworld" for the dimension you are in, or null. */
    static String dimensionId(Minecraft mc) {
        return mc.level != null ? mc.level.dimension().identifier().toString() : null;
    }

    /** What a preset can hold. */
    public enum PresetPart {
        POSITION("Position", "Where the camera is and the way it looks"),
        VIEW("View", "Perspective or orthographic, and the isometric angle"),
        ZOOM("Zoom", "The field of view, or the width of an orthographic view"),
        TILT("Tilt", "The sideways tilt"),
        TIME("Time", "The time of day photo mode shows"),
        WEATHER("Weather", "The weather photo mode shows"),
        SCENE("Scene", "Brightness, fog, clouds, name tags and the entities left out"),
        FRAME("Frame", "The frame shape and the grid");

        public final String label, description;

        PresetPart(String label, String description) {
            this.label = label;
            this.description = description;
        }
    }

    /** The camera itself: where it is and looks, with its view, zoom and tilt (what "Position" saves). */
    public static final java.util.Set<PresetPart> CAMERA_PARTS = java.util.Collections.unmodifiableSet(
            java.util.EnumSet.of(PresetPart.POSITION, PresetPart.VIEW, PresetPart.ZOOM, PresetPart.TILT));

    /** What a preset holds. Spots saved before presets had parts hold what they always did. */
    public static java.util.EnumSet<PresetPart> partsOf(ModConfig.CameraSpot s) {
        if (s.parts == null) {
            return java.util.EnumSet.of(PresetPart.POSITION, PresetPart.VIEW, PresetPart.ZOOM, PresetPart.TILT, PresetPart.TIME);
        }
        return parse(s.parts);
    }

    /** What a new preset will save. */
    public static java.util.EnumSet<PresetPart> partsToSave() {
        return cfg() != null ? parse(cfg().photoPresetParts) : java.util.EnumSet.allOf(PresetPart.class);
    }

    static void setPartsToSave(java.util.Set<PresetPart> parts) {
        if (cfg() == null) return;
        cfg().photoPresetParts = new ArrayList<>(parts.stream().map(Enum::name).toList());
        cfg().save();
    }

    private static java.util.EnumSet<PresetPart> parse(List<String> names) {
        java.util.EnumSet<PresetPart> out = java.util.EnumSet.noneOf(PresetPart.class);
        for (String n : names) {
            try {
                out.add(PresetPart.valueOf(n));
            } catch (Exception ignored) {
                // a part from a newer or older version
            }
        }
        return out;
    }

    /**
     * The presets for here: the ones with a position in this world and dimension, plus the ones that follow you or
     * have no position (those show everywhere), oldest first.
     */
    public static List<ModConfig.CameraSpot> spotsHere(Minecraft mc) {
        List<ModConfig.CameraSpot> out = new ArrayList<>();
        String world = Shutterbug.getCurrentWorldName(), dim = dimensionId(mc);
        if (cfg() == null || world == null || dim == null) return out;
        for (ModConfig.CameraSpot s : cfg().photoSpots) {
            boolean everywhere = s.relative || !partsOf(s).contains(PresetPart.POSITION);
            if (everywhere || world.equals(s.world) && dim.equals(s.dimension)) out.add(s);
        }
        return out;
    }

    /** How a new preset keeps its position: at this place, or relative to you. */
    public enum SpotAnchor {
        PLACE("This place"),
        PLAYER("Follows you"),
        PLAYER_FACING("Follows & turns");

        public final String label;

        SpotAnchor(String label) {
            this.label = label;
        }
    }

    /** Turns a horizontal offset by degrees, the way yaw turns (so an offset in front of yaw 0 ends up in front of yaw deg). */
    private static double[] turnOffset(double dx, double dz, double deg) {
        double r = Math.toRadians(deg), c = Math.cos(r), sn = Math.sin(r);
        return new double[]{dx * c - dz * sn, dx * sn + dz * c};
    }

    /** The angle relative spots that turn with you use: the way you face, in quarter turns for isometric views. */
    private static float facingFor(Minecraft mc, boolean iso) {
        float f = mc.player.getYRot();
        return iso ? Math.round(f / 90f) * 90f : f;
    }

    /** Photo mode as it is now, as a preset called name holding the given parts. */
    static ModConfig.CameraSpot snapshot(Minecraft mc, String name, SpotAnchor anchor, java.util.Set<PresetPart> parts) {
        String world = Shutterbug.getCurrentWorldName(), dim = dimensionId(mc);
        if (!active || world == null || dim == null || parts.isEmpty()) return null;
        if (!parts.contains(PresetPart.POSITION)) anchor = SpotAnchor.PLACE; // nothing to keep relative
        if (anchor != SpotAnchor.PLACE && mc.player == null) return null;
        ModConfig.CameraSpot s = new ModConfig.CameraSpot();
        s.name = name;
        s.world = world;
        s.dimension = dim;
        s.parts = new ArrayList<>(parts.stream().map(Enum::name).toList());
        ModConfig c = cfg();
        s.weather = c.photoWeather;
        s.brightness = c.photoBrightness;
        s.hideFog = c.photoHideFog;
        s.hideClouds = c.photoHideClouds;
        s.hideNameTags = c.photoHideNameTags;
        s.hideSelf = c.photoHideSelf;
        s.hidePlayers = c.photoHidePlayers;
        s.hideMobs = c.photoHideMobs;
        s.hideItems = c.photoHideItems;
        s.frame = c.photoFrame;
        s.grid = c.photoGrid;
        s.x = x;
        s.y = y;
        s.z = z;
        s.yaw = yaw;
        if (anchor != SpotAnchor.PLACE) {
            s.relative = true;
            s.x = x - mc.player.getX();
            s.y = y - mc.player.getY();
            s.z = z - mc.player.getZ();
            if (anchor == SpotAnchor.PLAYER_FACING) {
                s.turnWithPlayer = true;
                float facing = facingFor(mc, isometric());
                double[] o = turnOffset(s.x, s.z, -facing);
                s.x = o[0];
                s.z = o[1];
                s.yaw = yaw - facing;
            }
        }
        s.pitch = pitch;
        s.roll = roll;
        s.fov = fov;
        s.orthoWidth = orthoWidth;
        s.projection = projection.name();
        s.isometric = isometric();
        s.timeOfDay = timeOfDay;
        return s;
    }

    /** Loads the parts a preset holds (a position exactly: isometric views keep their saved angle). */
    static void goTo(Minecraft mc, ModConfig.CameraSpot s) {
        if (!active || s == null) return;
        java.util.EnumSet<PresetPart> parts = partsOf(s);
        boolean position = parts.contains(PresetPart.POSITION);
        if (position && s.relative && mc.player == null) return;
        boolean savedIso = "ISOMETRIC".equals(s.projection) || s.isometric && "ORTHOGRAPHIC".equals(s.projection);
        if (position) placeAt(mc, s);
        if (parts.contains(PresetPart.TILT)) setRoll(s.roll);
        if (parts.contains(PresetPart.ZOOM)) {
            setFov(s.fov);
            setOrthoWidth(s.orthoWidth);
        }
        if (parts.contains(PresetPart.VIEW)) {
            if ("ISOMETRIC".equals(s.projection)) {
                projection = Projection.ORTHOGRAPHIC;
                isometricAngle = true;
            } else {
                try {
                    projection = Projection.valueOf(s.projection);
                } catch (Exception e) {
                    projection = Projection.PERSPECTIVE;
                }
                if (projection == Projection.ORTHOGRAPHIC) isometricAngle = s.isometric;
            }
        }
        // an isometric view keeps its angle, unless the preset put the camera at its own isometric angle
        if (isometric() && !(position && savedIso)) snapIsometric();
        isoTurn = 0;
        updateCulling(mc);
        if (parts.contains(PresetPart.TIME)) setTimeOfDay(s.timeOfDay);
        ModConfig c = cfg();
        if (c != null && (parts.contains(PresetPart.WEATHER) || parts.contains(PresetPart.SCENE)
                || parts.contains(PresetPart.FRAME))) {
            if (parts.contains(PresetPart.WEATHER)) c.photoWeather = Math.max(0, Math.min(3, s.weather));
            if (parts.contains(PresetPart.SCENE)) {
                c.photoBrightness = s.brightness >= 0 ? Math.min(ModConfig.MAX_PHOTO_BRIGHTNESS, s.brightness) : -1f;
                c.photoHideFog = s.hideFog;
                c.photoHideClouds = s.hideClouds;
                c.photoHideNameTags = s.hideNameTags;
                c.photoHideSelf = s.hideSelf;
                c.photoHidePlayers = s.hidePlayers;
                c.photoHideMobs = s.hideMobs;
                c.photoHideItems = s.hideItems;
            }
            if (parts.contains(PresetPart.FRAME)) {
                c.photoFrame = Math.max(0, Math.min(Aspect.values().length - 1, s.frame));
                c.photoGrid = Math.max(0, Math.min(Grid.values().length - 1, s.grid));
            }
            c.save();
        }
    }

    /** The camera where a preset's position says, looking where it looked. */
    private static void placeAt(Minecraft mc, ModConfig.CameraSpot s) {
        motion = Motion.FREE;
        x = s.x;
        y = s.y;
        z = s.z;
        yaw = s.yaw;
        if (s.relative) {
            double dx = s.x, dz = s.z;
            if (s.turnWithPlayer) {
                boolean iso = "ISOMETRIC".equals(s.projection) || s.isometric && "ORTHOGRAPHIC".equals(s.projection);
                float facing = facingFor(mc, iso);
                double[] o = turnOffset(dx, dz, facing);
                dx = o[0];
                dz = o[1];
                yaw = s.yaw + facing;
            }
            x = mc.player.getX() + dx;
            y = mc.player.getY() + s.y;
            z = mc.player.getZ() + dz;
        }
        vx = vy = vz = 0;
        pitch = s.pitch;
    }

    // ---- weather (LevelWeatherMixin) and entities (LevelExtractorPhotoMixin), on this screen only

    public enum Weather {
        WORLD("World"), CLEAR("Clear"), RAIN("Rain"), THUNDER("Thunder");

        public final String label;

        Weather(String label) {
            this.label = label;
        }
    }

    public static Weather weather() {
        int i = cfg() != null ? cfg().photoWeather : 0;
        return Weather.values()[Math.max(0, Math.min(Weather.values().length - 1, i))];
    }

    static void cycleWeather() {
        if (cfg() == null) return;
        cfg().photoWeather = (weather().ordinal() + 1) % Weather.values().length;
        cfg().save();
    }

    /** The rain level photo mode shows (0..1), or -1 for the world's own. */
    public static float rainOverride() {
        if (!active) return -1;
        return switch (weather()) {
            case WORLD -> -1;
            case CLEAR -> 0;
            case RAIN, THUNDER -> 1;
        };
    }

    /** The thunder level photo mode shows (0..1), or -1 for the world's own. */
    public static float thunderOverride() {
        if (!active) return -1;
        return switch (weather()) {
            case WORLD -> -1;
            case CLEAR, RAIN -> 0;
            case THUNDER -> 1;
        };
    }

    /** Whether photo mode leaves this entity out of the picture. */
    public static boolean hidesEntity(net.minecraft.world.entity.Entity entity) {
        if (!active || cfg() == null) return false;
        ModConfig c = cfg();
        if (entity == Minecraft.getInstance().player) return c.photoHideSelf;
        if (entity instanceof net.minecraft.world.entity.player.Player) return c.photoHidePlayers;
        if (entity instanceof net.minecraft.world.entity.Mob) return c.photoHideMobs;
        if (entity instanceof net.minecraft.world.entity.item.ItemEntity
                || entity instanceof net.minecraft.world.entity.ExperienceOrb) return c.photoHideItems;
        return false;
    }

    /** Photo mode is on and its fog toggle is off (see FogRendererPhotoMixin). */
    public static boolean hidesFog() {
        return active && cfg() != null && cfg().photoHideFog;
    }

    /** Photo mode's brightness, 0..2 (1 is the game's "Bright"), or -1 for the game's own (LightmapPhotoMixin). */
    public static float brightnessOverride() {
        return active && cfg() != null && cfg().photoBrightness >= 0 ? cfg().photoBrightness : -1f;
    }

    /** Seconds between asking for a photo mode screenshot and taking it. */
    public static int timerSeconds() {
        return cfg() != null ? ModConfig.PHOTO_TIMERS[cfg().photoTimer] : 0;
    }

    static void cycleTimer() {
        if (cfg() == null) return;
        cfg().photoTimer = (cfg().photoTimer + 1) % ModConfig.PHOTO_TIMERS.length;
        cfg().save();
    }

    /** The shape photo mode screenshots are cropped to; the view shows it as a frame. */
    public enum Aspect {
        FULL("Full", 0),
        WIDE("16:9", 16 / 9.0),
        PHOTO("3:2", 3 / 2.0),
        CLASSIC("4:3", 4 / 3.0),
        SQUARE("1:1", 1),
        PORTRAIT("4:5", 4 / 5.0),
        PHONE("9:16", 9 / 16.0),
        CINEMA("21:9", 21 / 9.0);

        public final String label;
        public final double ratio; // width / height, 0 for the whole picture

        Aspect(String label, double ratio) {
            this.label = label;
            this.ratio = ratio;
        }
    }

    public static Aspect aspect() {
        int i = cfg() != null ? cfg().photoFrame : 0;
        return Aspect.values()[Math.max(0, Math.min(Aspect.values().length - 1, i))];
    }

    static void cycleAspect() {
        if (cfg() == null) return;
        cfg().photoFrame = (aspect().ordinal() + 1) % Aspect.values().length;
        cfg().save();
    }

    /** Width / height that a screenshot taken now is cropped to, or 0 for the whole picture. */
    public static double cropRatio() {
        return active ? aspect().ratio : 0;
    }

    /** The part of a w x h picture the frame keeps (the middle, as big as fits): {x, y, width, height}. */
    public static int[] frameRect(int w, int h, double ratio) {
        if (ratio <= 0 || w <= 0 || h <= 0) return new int[]{0, 0, w, h};
        if (w > h * ratio) {
            int fw = Math.max(1, (int) Math.round(h * ratio));
            return new int[]{(w - fw) / 2, 0, fw, h};
        }
        int fh = Math.max(1, (int) Math.round(w / ratio));
        return new int[]{0, (h - fh) / 2, w, fh};
    }

    /** Photo mode is on and its clouds toggle is off. */
    public static boolean hidesClouds() {
        return active && cfg() != null && cfg().photoHideClouds;
    }

    /** Photo mode is on and its name tags toggle is off. */
    public static boolean hidesNameTags() {
        return active && cfg() != null && cfg().photoHideNameTags;
    }

    /** Photo mode is on and its name tags toggle is on (they show although the HUD is hidden). */
    public static boolean showsNameTags() {
        return active && (cfg() == null || !cfg().photoHideNameTags);
    }

    public static float orthoBehind() {
        return cfg() != null ? cfg().photoOrthoBehind : 32;
    }

    static void setRoll(float degrees) {
        roll = Math.clamp(degrees, -90f, 90f); // the tilt slider's range
    }

    static void setFov(float degrees) {
        fov = Math.clamp(degrees, MIN_FOV, MAX_FOV);
    }

    static void setOrthoWidth(float blocks) {
        orthoWidth = Math.clamp(blocks, MIN_ORTHO, MAX_ORTHO);
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    // ================================================================== on / off

    /** True while the keys and mouse move you instead of the camera (the camera stays where it is). */
    private static boolean controlPlayer;

    public static boolean controllingPlayer() {
        return active && controlPlayer;
    }

    /**
     * A locked camera ignores the movement keys, the mouse and the mouse wheel, so nothing nudges a lined-up shot.
     * What is done on purpose still moves it: presets, Back to You and the sliders in the menu.
     */
    private static boolean locked;

    public static boolean locked() {
        return active && locked;
    }

    public static void toggleLock(Minecraft mc) {
        if (!active) return;
        locked = !locked;
        vx = vy = vz = 0;
        isoTurn = 0;
        wheelLeft = 0;
        showStatus(locked ? "Camera locked" : "Camera unlocked", 2000);
        showHints();
    }

    /** Switches the keys and mouse between the photo camera and you. */
    public static void toggleControl(Minecraft mc) {
        if (!active) return;
        controlPlayer = !controlPlayer;
        vx = vy = vz = 0;
        isoTurn = 0;
        showStatus(controlPlayer ? "Moving you, the camera stays where it is" : "Moving the camera", 2500);
        showHints();
    }

    public static void toggle(Minecraft mc) {
        if (active) {
            exit(mc);
        } else {
            enter(mc);
        }
    }

    public static void enter(Minecraft mc) {
        if (active) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) return;
        if (mc.getCameraEntity() != player) {
            overlay(mc, "Turn off the other camera first (like Freecam), then try photo mode again", true);
            return;
        }
        if (!player.isAlive()) return;
        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 pos = camera.isInitialized() ? camera.position() : player.getEyePosition();
        x = pos.x;
        y = pos.y;
        z = pos.z;
        vx = vy = vz = 0;
        yaw = camera.isInitialized() ? camera.yRot() : player.getYRot();
        pitch = camera.isInitialized() ? camera.xRot() : player.getXRot();
        roll = 0;
        fov = mc.options.fov().get();
        isoTurn = 0;
        lastFrame = 0;
        timeOfDay = -1;
        controlPlayer = false;
        locked = false;
        motion = Motion.FREE;
        level = mc.level;
        if (isometric()) snapIsometric();

        mc.gameMode.stopDestroyBlock();
        if (player.isUsingItem()) mc.gameMode.releaseUsingItem(player);
        savedHudHidden = mc.gui.hud.isHidden();
        if (!savedHudHidden) mc.gui.hud.toggle(); // like F1
        active = true;
        syncFreeze(mc);
        updateCulling(mc);
        hintUntil = System.currentTimeMillis() + 8000;
        if (projection != Projection.PERSPECTIVE) warnAboutShaders();
    }

    public static void exit(Minecraft mc) {
        if (!active) return;
        active = false;
        controlPlayer = false;
        motion = Motion.FREE;
        if (mc.gui.hud.isHidden() != savedHudHidden) mc.gui.hud.toggle();
        syncFreeze(mc);
        updateCulling(mc);
        level = null;
        status = null;
        if (GalleryCompat.currentScreen(mc) instanceof PhotoModeScreen) GalleryCompat.setScreen(mc, null);
    }

    /** End of every client tick: leaves photo mode when it can't go on. */
    public static void tick(Minecraft mc) {
        if (!active) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.level != level || !player.isAlive()
                || mc.getCameraEntity() != player) {
            exit(mc);
        }
    }

    // ================================================================== controls

    /** Every frame, before the camera is placed: moves it with the movement keys, or around what it orbits. */
    public static void frame(Minecraft mc, float partialTicks) {
        long now = System.nanoTime();
        float dt = lastFrame == 0 ? 0f : Math.min(0.1f, (now - lastFrame) / 1_000_000_000f);
        lastFrame = now;
        if (dt <= 0f) {
            if (orbiting()) placeOrbit(mc, partialTicks);
            return;
        }

        Options o = mc.options;
        // keys are released while a screen is open anyway; while you are being moved the camera stays put
        boolean keys = GalleryCompat.currentScreen(mc) == null && !controlPlayer && !locked;
        float forward = keys ? (o.keyUp.isDown() ? 1 : 0) - (o.keyDown.isDown() ? 1 : 0) : 0;
        float side = keys ? (o.keyLeft.isDown() ? 1 : 0) - (o.keyRight.isDown() ? 1 : 0) : 0;
        float upDown = keys ? (o.keyJump.isDown() ? 1 : 0) - (o.keyShift.isDown() ? 1 : 0) : 0;
        float len = (float) Math.sqrt(forward * forward + side * side + upDown * upDown);
        if (len > 1) {
            forward /= len;
            side /= len;
            upDown /= len;
        }
        double speed = cfg() != null ? cfg().photoSpeed : 8;
        if (keys && o.keySprint.isDown()) speed *= 4;
        if (projection != Projection.PERSPECTIVE) speed *= Math.max(1, orthoWidth / 32f);
        double k = 1 - Math.exp(-dt * 10); // eases in and out instead of starting and stopping dead

        if (orbiting()) {
            // W/S closer and further, A/D around the circle, Space/Shift raise or lower the middle; faster when far
            double s = speed * Math.max(1, orbitDist / 32);
            vx += (-forward * s - vx) * k;
            vy += (upDown * s - vy) * k;
            vz += ((isometric() ? 0 : side * s) - vz) * k;
            orbitDist = Math.clamp(orbitDist + vx * dt, MIN_ORBIT, MAX_ORBIT);
            if (motion == Motion.ORBIT) {
                pivotY += vy * dt;
            } else {
                orbitLift += vy * dt;
            }
            yaw = Mth.wrapDegrees(yaw + (float) Math.toDegrees(vz * dt / Math.max(1, orbitDist)));
            placeOrbit(mc, partialTicks);
            return;
        }

        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double fx, fy, fz;
        if (projection == Projection.PERSPECTIVE) {
            // fly where you look
            fx = -Math.sin(yr) * Math.cos(pr);
            fy = -Math.sin(pr);
            fz = Math.cos(yr) * Math.cos(pr);
        } else {
            // orthographic: moving along the view changes nothing in the picture, so stay level
            fx = -Math.sin(yr);
            fy = 0;
            fz = Math.cos(yr);
        }
        double lx = Math.cos(yr), lz = Math.sin(yr);
        double tx = (fx * forward + lx * side) * speed;
        double ty = (fy * forward + upDown) * speed;
        double tz = (fz * forward + lz * side) * speed;
        vx += (tx - vx) * k;
        vy += (ty - vy) * k;
        vz += (tz - vz) * k;
        x += vx * dt;
        y += vy * dt;
        z += vz * dt;
        if (motion == Motion.FACE_YOU) faceYou(mc, partialTicks);
    }

    // ================================================================== orbit and face-you

    /** What the camera does by itself: nothing, circle a block, circle you, or keep facing you. */
    public enum Motion {
        FREE("Free"),
        ORBIT("Orbit a block"),
        ORBIT_YOU("Orbit you"),
        FACE_YOU("Face you");

        public final String label;

        Motion(String label) {
            this.label = label;
        }
    }

    public static final double MIN_ORBIT = 0.5, MAX_ORBIT = 1024;
    private static Motion motion = Motion.FREE;
    private static double pivotX, pivotY, pivotZ; // the block an orbit circles
    private static double orbitDist;              // how far the camera is from what it circles
    private static double orbitLift;              // circling you: the middle raised or lowered by this much

    static Motion motion() {
        return motion;
    }

    /**
     * Circling a block or you. Face-you in an isometric view circles you too: it can't turn to face you without
     * losing the angle, so it keeps you in the middle instead.
     */
    private static boolean orbiting() {
        return motion == Motion.ORBIT || motion == Motion.ORBIT_YOU || motion == Motion.FACE_YOU && isometric();
    }

    static void cycleMotion(Minecraft mc) {
        setMotion(mc, Motion.values()[(motion.ordinal() + 1) % Motion.values().length]);
    }

    static void setMotion(Minecraft mc, Motion m) {
        if (!active) return;
        if (m != Motion.FREE && (mc.player == null || mc.level == null)) m = Motion.FREE;
        motion = m;
        vx = vy = vz = 0;
        isoTurn = 0;
        Vec3 cam = new Vec3(x, y, z);
        switch (m) {
            case ORBIT -> {
                Vec3 c = lookedAt(mc);
                pivotX = c.x;
                pivotY = c.y;
                pivotZ = c.z;
                orbitDist = Math.clamp(c.subtract(cam).dot(forward()), MIN_ORBIT, MAX_ORBIT);
                showStatus("Circling what is in the middle of the view", 2500);
            }
            case ORBIT_YOU, FACE_YOU -> {
                orbitLift = 0;
                Vec3 t = playerTarget(mc, 1f);
                orbitDist = Math.clamp(t.distanceTo(cam), MIN_ORBIT, MAX_ORBIT);
                if (!isometric()) aimAt(t);
                showStatus(m == Motion.ORBIT_YOU ? "Circling around you"
                        : isometric() ? "Keeping you in the middle (the isometric angle stays)" : "The camera keeps facing you", 2500);
            }
            default -> showStatus("Free camera", 1500);
        }
        showHints();
    }

    /** Where the camera looks along the middle of the view: the first block it meets, or 16 blocks ahead. */
    private static Vec3 lookedAt(Minecraft mc) {
        Vec3 cam = new Vec3(x, y, z);
        Vec3 f = forward();
        // an orthographic view also shows what is behind the camera, so its middle line starts back there
        Vec3 from = projection != Projection.PERSPECTIVE ? cam.subtract(f.scale(orthoBehind())) : cam;
        var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(from, from.add(f.scale(512)),
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE,
                net.minecraft.world.phys.shapes.CollisionContext.empty()));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? cam.add(f.scale(16)) : hit.getLocation();
    }

    /** Your middle (a bit above the waist), where face-you and orbit-you aim. */
    private static Vec3 playerTarget(Minecraft mc, float partialTicks) {
        LocalPlayer p = mc.player;
        if (p == null) return new Vec3(x, y, z);
        return p.getPosition(partialTicks).add(0, p.getBbHeight() * 0.6, 0);
    }

    private static Vec3 forward() {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        return new Vec3(-Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr));
    }

    private static void aimAt(Vec3 t) {
        double dx = t.x - x, dy = t.y - y, dz = t.z - z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal + Math.abs(dy) < 1e-3) return;
        yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        pitch = Math.clamp((float) -Math.toDegrees(Math.atan2(dy, horizontal)), -90f, 90f);
    }

    private static void faceYou(Minecraft mc, float partialTicks) {
        if (mc.player != null) aimAt(playerTarget(mc, partialTicks));
    }

    /** The camera on its circle: orbitDist back from the middle, along the way it looks. */
    private static void placeOrbit(Minecraft mc, float partialTicks) {
        Vec3 c = motion == Motion.ORBIT ? new Vec3(pivotX, pivotY, pivotZ)
                : playerTarget(mc, partialTicks).add(0, orbitLift, 0);
        Vec3 f = forward();
        x = c.x - f.x * orbitDist;
        y = c.y - f.y * orbitDist;
        z = c.z - f.z * orbitDist;
    }

    /** Mouse movement, as it would have turned the player. */
    public static void turn(double xo, double yo) {
        if (locked) return;
        if (motion == Motion.FACE_YOU && !isometric()) return; // it aims by itself
        if (isometric()) {
            // isometric keeps its angle: a sideways swipe turns the view a quarter round
            isoTurn += xo;
            if (Math.abs(isoTurn) > 150) {
                yaw = Mth.wrapDegrees(yaw + (isoTurn > 0 ? 90 : -90));
                isoTurn = 0;
            }
            return;
        }
        float scale = projection == Projection.PERSPECTIVE ? Math.min(1f, fov / 70f) : 1f; // finer when zoomed in
        yaw += (float) (xo * 0.15 * scale);
        pitch = Math.clamp(pitch + (float) (yo * 0.15 * scale), -90f, 90f);
    }

    /** Degrees per mouse wheel notch, for the field of view and the tilt. */
    public static final float WHEEL_STEP = 5f;
    private static double wheelLeft; // part of a notch (touchpads scroll in fractions)

    /**
     * Mouse wheel, in notches (up is positive): 5 degrees of field of view per notch (up zooms in), or with Alt
     * held 5 degrees of tilt. Orthographic views zoom by a tenth per notch instead (they have no angle).
     */
    public static void scroll(double notches, boolean alt) {
        if (locked) return;
        wheelLeft += notches;
        int steps = (int) wheelLeft; // whole notches; the rest waits for the next scroll
        wheelLeft -= steps;
        if (steps == 0) return;
        if (alt) {
            setRoll(roll + steps * WHEEL_STEP);
        } else if (projection == Projection.PERSPECTIVE) {
            setFov(fov - steps * WHEEL_STEP);
        } else {
            setOrthoWidth(orthoWidth * (float) Math.pow(0.9, steps));
        }
    }

    /** Alt, held down right now. */
    public static boolean altDown() {
        return com.mojang.blaze3d.platform.InputConstants.isKeyDown(com.mojang.blaze3d.platform.InputConstants.KEY_LALT)
                || com.mojang.blaze3d.platform.InputConstants.isKeyDown(com.mojang.blaze3d.platform.InputConstants.KEY_RALT);
    }

    static void cycleProjection(Minecraft mc) {
        setProjection(mc, projection.next());
    }

    static void setProjection(Minecraft mc, Projection p) {
        projection = p;
        isoTurn = 0;
        if (isometric()) snapIsometric();
        updateCulling(mc);
        if (p != Projection.PERSPECTIVE) warnAboutShaders();
    }

    private static void snapIsometric() {
        yaw = Mth.wrapDegrees(Math.round((yaw - 45f) / 90f) * 90f + 45f);
        pitch = ISO_PITCH;
    }

    /** Back to where the player's eyes are, looking the same way. */
    static void resetCamera(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        motion = Motion.FREE;
        Vec3 eyes = player.getEyePosition();
        x = eyes.x;
        y = eyes.y;
        z = eyes.z;
        vx = vy = vz = 0;
        yaw = player.getYRot();
        pitch = player.getXRot();
        roll = 0;
        fov = mc.options.fov().get();
        if (isometric()) snapIsometric();
    }

    // ================================================================== freezing and culling

    /** Whether the world can be frozen here: only in a singleplayer world that isn't open to LAN. */
    static boolean canFreeze(Minecraft mc) {
        IntegratedServer server = mc.getSingleplayerServer();
        return server != null && !server.isPublished();
    }

    /** Freezes or unfreezes the singleplayer world to match photo mode and the setting. */
    static void syncFreeze(Minecraft mc) {
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) {
            froze = false;
            return;
        }
        boolean want = active && cfg() != null && cfg().photoFreeze && !server.isPublished();
        if (want == froze) return;
        // decided again on the server thread, so a quick on-off-on can't leave the world frozen
        server.execute(() -> {
            boolean now = active && cfg() != null && cfg().photoFreeze && !server.isPublished();
            var ticks = server.tickRateManager();
            if (now && !froze) {
                if (!ticks.isFrozen()) { // already frozen by /tick freeze: leave it to the player
                    ticks.setFrozen(true);
                    froze = true;
                }
            } else if (!now && froze) {
                ticks.setFrozen(false);
                froze = false;
            }
        });
    }

    private static void updateCulling(Minecraft mc) {
        boolean want = active && projection != Projection.PERSPECTIVE;
        if (want && !cullingOff) {
            // Sodium's and vanilla's occlusion culling and the EntityCulling mod work out what is hidden behind
            // what from one point; an orthographic view looks along parallel lines, so they would leave holes
            savedSmartCull = mc.smartCull;
            mc.smartCull = false;
            savedEntityCulling = setEntityCulling(false);
            savedFaceCulling = setSodiumFaceCulling(false);
            cullingOff = true;
        } else if (!want && cullingOff) {
            mc.smartCull = savedSmartCull;
            if (savedEntityCulling != null) setEntityCulling(savedEntityCulling);
            savedEntityCulling = null;
            if (savedFaceCulling != null) setSodiumFaceCulling(savedFaceCulling);
            savedFaceCulling = null;
            cullingOff = false;
        }
    }

    /** Switches the EntityCulling mod on or off if it is installed; returns how it was, or null. */
    private static Boolean setEntityCulling(boolean on) {
        if (!FabricLoader.getInstance().isModLoaded("entityculling")) return null;
        try {
            var field = Class.forName("dev.tr7zw.entityculling.versionless.EntityCullingVersionlessBase").getField("enabled");
            boolean old = field.getBoolean(null);
            field.setBoolean(null, on);
            return old;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Switches Sodium's "block face culling" on or off if Sodium is installed; returns how it was, or null.
     * It leaves out the sides of blocks that face away from the camera's position, which is right for a normal
     * view, but an orthographic view sees the same sides everywhere, so sides went missing (see-through) away
     * from the middle of the picture. Sodium reads the setting every frame, so this takes effect right away.
     */
    private static Boolean setSodiumFaceCulling(boolean on) {
        if (!FabricLoader.getInstance().isModLoaded("sodium")) return null;
        try {
            Object options = Class.forName("net.caffeinemc.mods.sodium.client.SodiumClientMod").getMethod("options").invoke(null);
            Object performance = options.getClass().getField("performance").get(options);
            var field = performance.getClass().getField("useBlockFaceCulling");
            boolean old = field.getBoolean(performance);
            field.setBoolean(performance, on);
            return old;
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when an Iris shader pack is on. */
    static boolean shadersOn() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return false;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            return (Boolean) api.getMethod("isShaderPackInUse").invoke(instance);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void warnAboutShaders() {
        if (shadersOn()) {
            showStatus("Shader packs are made for normal views; with shaders on, orthographic views can look wrong", 6000);
        }
    }

    // ================================================================== on screen

    public static void showStatus(String text, long millis) {
        status = text;
        statusUntil = System.currentTimeMillis() + millis;
    }

    static String status() {
        return status != null && System.currentTimeMillis() < statusUntil ? status : null;
    }

    static void showHints() {
        hintUntil = System.currentTimeMillis() + 8000;
    }

    /** Esc (or the window losing focus) in photo mode: photo mode's options instead of the pause menu. */
    public static boolean openPanelInsteadOfPause(Minecraft mc) {
        GalleryCompat.setScreen(mc, new PhotoModeScreen());
        return true;
    }

    /** Composition guides drawn over the view (never in screenshots). */
    public enum Grid {
        OFF("Off"),
        THIRDS("Thirds"),
        GOLDEN("Golden"),
        CENTER("Cross");

        public final String label;

        Grid(String label) {
            this.label = label;
        }
    }

    public static Grid grid() {
        int i = cfg() != null ? cfg().photoGrid : 0;
        return Grid.values()[Math.max(0, Math.min(Grid.values().length - 1, i))];
    }

    static void cycleGrid() {
        if (cfg() == null) return;
        cfg().photoGrid = (grid().ordinal() + 1) % Grid.values().length;
        cfg().save();
    }

    /**
     * The frame (what a screenshot keeps, with the rest dimmed) and the grid inside it. Captures draw the world
     * again without the GUI (or set capturing), so neither is ever in a screenshot.
     */
    static void renderGrid(GuiGraphicsExtractor g) {
        if (!active || BigCapture.capturing) return;
        int w = g.guiWidth(), h = g.guiHeight();
        int[] r = frameRect(w, h, aspect().ratio);
        int rx = r[0], ry = r[1], rw = r[2], rh = r[3];
        if (aspect() != Aspect.FULL) {
            int dim = 0xA0000000;
            if (ry > 0) {
                GalleryCompat.fill(g, 0, 0, w, ry, dim);
                GalleryCompat.fill(g, 0, ry + rh, w, h, dim);
            }
            if (rx > 0) {
                GalleryCompat.fill(g, 0, ry, rx, ry + rh, dim);
                GalleryCompat.fill(g, rx + rw, ry, w, ry + rh, dim);
            }
            int edge = 0x80FFFFFF;
            GalleryCompat.fill(g, rx, ry, rx + rw, ry + 1, edge);
            GalleryCompat.fill(g, rx, ry + rh - 1, rx + rw, ry + rh, edge);
            GalleryCompat.fill(g, rx, ry, rx + 1, ry + rh, edge);
            GalleryCompat.fill(g, rx + rw - 1, ry, rx + rw, ry + rh, edge);
        }
        switch (grid()) {
            case THIRDS -> gridLines(g, rx, ry, rw, rh, 1 / 3.0, 2 / 3.0);
            case GOLDEN -> {
                double a = 0.381966; // 1 - 1/phi
                gridLines(g, rx, ry, rw, rh, a, 1 - a);
            }
            case CENTER -> {
                int cx = rx + rw / 2, cy = ry + rh / 2, arm = Math.max(6, Math.min(rw, rh) / 20);
                vLine(g, cx, cy - arm, cy + arm + 1);
                hLine(g, cx - arm, cx + arm + 1, cy);
            }
            default -> {
            }
        }
    }

    private static void gridLines(GuiGraphicsExtractor g, int rx, int ry, int rw, int rh, double first, double second) {
        for (double f : new double[]{first, second}) {
            vLine(g, rx + (int) Math.round(rw * f), ry, ry + rh);
            hLine(g, rx, rx + rw, ry + (int) Math.round(rh * f));
        }
    }

    /** A thin light line with a dark edge, so it shows on bright snow and dark caves alike. */
    private static void vLine(GuiGraphicsExtractor g, int x, int y1, int y2) {
        GalleryCompat.fill(g, x + 1, y1, x + 2, y2, 0x60000000);
        GalleryCompat.fill(g, x, y1, x + 1, y2, 0xA0FFFFFF);
    }

    private static void hLine(GuiGraphicsExtractor g, int x1, int x2, int y) {
        GalleryCompat.fill(g, x1, y + 1, x2, y + 2, 0x60000000);
        GalleryCompat.fill(g, x1, y, x2, y + 1, 0xA0FFFFFF);
    }

    /** The grid and, for a few seconds after entering photo mode or closing its options, the control hints. */
    public static void renderHud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (!active || BigCapture.capturing || GalleryCompat.currentScreen(mc) != null) return;
        renderGrid(g);
        boolean hints = System.currentTimeMillis() < hintUntil;
        List<String> lines = new ArrayList<>();
        if (hints) {
            List<String> all = controlLines();
            lines.addAll(all.subList(1, all.size()));
        }
        String st = status();
        if (st != null) lines.add("§e" + st);
        drawControls(g, mc.font, hints ? controlLines().get(0) : null, lines, 0);
    }

    /**
     * The control hints box, bottom left. Photo mode and its options screen both draw it here, so the lines stay
     * exactly where they are when the options open; only the title line above them (shown in photo mode itself)
     * goes away. Not drawn when its top would reach above minTop (the options column).
     */
    static void drawControls(GuiGraphicsExtractor g, Font font, String title, List<String> lines, int minTop) {
        if (lines.isEmpty() && title == null) return;
        int w = title != null ? font.width(title) : 0;
        for (String l : lines) w = Math.max(w, font.width(l));
        int top = g.guiHeight() - lines.size() * 11 - 8; // the first line under the title
        int boxTop = (title != null ? top - 11 : top) - 4;
        if (boxTop < minTop) return;
        GalleryCompat.fill(g, 4, boxTop, 10 + w + 6, g.guiHeight() - 4, 0xA0000000);
        if (title != null) GalleryCompat.text(g, font, title, 10, top - 11, 0xFFFFFFFF, true);
        for (String l : lines) {
            GalleryCompat.text(g, font, l, 10, top, 0xFFDDDDDD, true);
            top += 11;
        }
    }

    static List<String> controlLines() {
        Options o = Minecraft.getInstance().options;
        List<String> lines = new ArrayList<>();
        lines.add("§6Photo mode§r  §7(" + (isometric() ? "Isometric" : projection.label) + ")"
                + (motion != Motion.FREE ? "  §a" + motion.label.toLowerCase(java.util.Locale.ROOT) : "")
                + (controlPlayer ? "  §bmoving you" : "") + (locked ? "  §ccamera locked" : ""));
        String zoom = isometric() || projection != Projection.PERSPECTIVE ? "zoom" : "change the field of view";
        String lock = key(Shutterbug.photoLockKey), you = key(Shutterbug.photoControlKey);
        // what the keys and mouse do now
        if (controlPlayer) {
            lines.add("You move and look as usual, the camera stays where it is");
        } else if (locked) {
            lines.add("The camera is locked: keys, mouse and scrolling don't move it");
        } else if (orbiting()) {
            lines.add(key(o.keyUp) + "/" + key(o.keyDown) + " closer/further, "
                    + (isometric() ? "" : key(o.keyLeft) + "/" + key(o.keyRight) + " around, ")
                    + key(o.keyJump) + "/" + key(o.keyShift) + " raise/lower the middle");
        } else {
            lines.add(key(o.keyUp) + key(o.keyLeft) + key(o.keyDown) + key(o.keyRight) + " move, " + key(o.keyJump) + "/"
                    + key(o.keyShift) + " up/down, hold " + key(o.keySprint) + " to move faster");
        }
        if (locked) {
            lines.add("Scrolling is off while the camera is locked");
        } else {
            lines.add((controlPlayer ? "Scroll to " + zoom
                    : isometric() ? "Swipe the mouse sideways to turn a quarter, scroll to zoom"
                    : motion == Motion.FACE_YOU ? "The camera keeps facing you, scroll to " + zoom
                    : orbiting() ? "Mouse to circle around, scroll to " + zoom
                    : "Mouse to look, scroll to " + zoom) + ", Alt + scroll to tilt");
        }
        // the two switches
        lines.add(you + (controlPlayer ? " to move the camera again, " : " to move yourself, ")
                + lock + (locked ? " to unlock the camera" : " to lock the camera"));
        lines.add("Esc for options, " + key(o.keyScreenshot) + " to take a screenshot, "
                + key(Shutterbug.photoModeKey) + " to leave");
        return lines;
    }

    private static String key(KeyMapping k) {
        return k == null ? "?" : k.getTranslatedKeyMessage().getString();
    }

    private static void overlay(Minecraft mc, String text, boolean error) {
        if (mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.setOverlayMessage(Component.literal(text).withStyle(error ? ChatFormatting.RED : ChatFormatting.WHITE), false);
        }
    }

    /** "Photo mode, perspective, 70° field of view" for the screenshot's details. */
    public static String describe() {
        return switch (projection) {
            case PERSPECTIVE -> String.format(java.util.Locale.ROOT, "Photo mode, perspective, %.0f° field of view", fov);
            case ORTHOGRAPHIC -> String.format(java.util.Locale.ROOT, "Photo mode, %s, %.0f blocks wide",
                    isometricAngle ? "isometric" : "orthographic", orthoWidth);
        };
    }
}
