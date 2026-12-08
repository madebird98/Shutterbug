package com.shutterbug.photo;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.capture.BigCapture;
import com.shutterbug.gallery.GalleryCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Photo mode's options, opened with Esc while in photo mode: the camera in a narrow column on the left; the time of
 * day, the scene, the frame and taking the picture in one on the right (below the first one on narrow windows).
 * How the scene looks (brightness, fog, weather, entities...) is on its own page. No background is drawn, so the
 * shot stays visible while you change it.
 */
public class PhotoModeScreen extends Screen {
    private static final int COLUMN_W = 180;
    private static final int ROW = 22;
    private int panelBottom;        // left column
    private int rightX = -1;        // right column, or -1 when everything is in the left one
    private int rightBottom;
    private final List<Slider> sliders = new java.util.ArrayList<>();

    public PhotoModeScreen() {
        super(Component.literal("Photo Mode"));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected void init() {
        int x = 10;
        int y = 26;
        int half = (COLUMN_W - 4) / 2;
        PhotoMode.Projection projection = PhotoMode.projection();
        boolean ortho = projection != PhotoMode.Projection.PERSPECTIVE;

        // ---- the camera (left column)
        this.addRenderableWidget(Button.builder(Component.literal("View: " + projection.label), b -> {
                    PhotoMode.cycleProjection(this.minecraft);
                    this.rebuildWidgets();
                })
                .tooltip(Tips.of(
                        "Perspective: like your own eyes.\n"
                                + "Orthographic: no perspective, parallel lines stay parallel."))
                .bounds(x, y, COLUMN_W, 20).build());
        y += ROW;

        if (ortho) {
            this.addRenderableWidget(Button.builder(Component.literal(isometricLabel()), b -> {
                        PhotoMode.setIsometricAngle(!PhotoMode.isometricAngle());
                        b.setMessage(Component.literal(isometricLabel()));
                    })
                    .tooltip(Tips.of(
                            "Locks the view to the isometric angle, like a map or a diorama: 35° down on a diagonal. "
                                    + "Swipe the mouse sideways to turn it a quarter round."))
                    .bounds(x, y, COLUMN_W, 20).build());
            y += ROW;
        }

        // Each slider shows the current value (also when the mouse wheel changed it) and moves one small step
        // per notch when scrolled over: 1 degree, 1 block, half a block per second, 8 blocks.
        sliders.clear();
        if (!ortho) {
            addSlider(x, y, () -> Math.log(PhotoMode.fov() / PhotoMode.MIN_FOV) / Math.log(PhotoMode.MAX_FOV / PhotoMode.MIN_FOV),
                    () -> String.format(Locale.ROOT, "Field of view: %.0f°", PhotoMode.fov()),
                    s -> PhotoMode.setFov(fovAt(s)),
                    dir -> PhotoMode.setFov(Math.round(PhotoMode.fov()) + dir),
                    "Lower zooms in, higher shows more. Scroll anywhere for 5° steps, or over this slider for 1°.");
        } else {
            addSlider(x, y, () -> Math.log(PhotoMode.orthoWidth() / PhotoMode.MIN_ORTHO) / Math.log(PhotoMode.MAX_ORTHO / PhotoMode.MIN_ORTHO),
                    () -> String.format(Locale.ROOT, "Width: %.0f blocks", PhotoMode.orthoWidth()),
                    s -> PhotoMode.setOrthoWidth(widthAt(s)),
                    dir -> PhotoMode.setOrthoWidth(Math.round(PhotoMode.orthoWidth()) - dir),
                    "How many blocks fit across the picture. Scroll anywhere to zoom, or over this slider for 1 block.");
        }
        y += ROW;

        addSlider(x, y, () -> (PhotoMode.roll() + 90) / 180.0,
                () -> String.format(Locale.ROOT, "Tilt: %.0f°", PhotoMode.roll()),
                s -> PhotoMode.setRoll(rollAt(s)),
                dir -> PhotoMode.setRoll(Math.round(PhotoMode.roll()) + dir),
                "Tilts the camera sideways (a Dutch angle). Alt + scroll anywhere for 5° steps, or scroll over this slider for 1°.");
        y += ROW;

        addSlider(x, y, () -> Math.log(cfg().photoSpeed / ModConfig.MIN_PHOTO_SPEED) / Math.log(ModConfig.MAX_PHOTO_SPEED / ModConfig.MIN_PHOTO_SPEED),
                () -> String.format(Locale.ROOT, "Speed: %.1f blocks/s", cfg().photoSpeed),
                s -> cfg().photoSpeed = speedAt(s),
                dir -> cfg().photoSpeed = Math.max(ModConfig.MIN_PHOTO_SPEED,
                        Math.min(ModConfig.MAX_PHOTO_SPEED, Math.round(cfg().photoSpeed * 2) / 2f + dir * 0.5f)),
                "How fast the camera flies (and circles, in an orbit). Hold sprint to go four times as fast.");
        y += ROW;

        if (ortho) {
            addSlider(x, y, () -> cfg().photoOrthoBehind / (double) ModConfig.MAX_ORTHO_BEHIND,
                    () -> "Behind camera: " + cfg().photoOrthoBehind + " blocks",
                    s -> cfg().photoOrthoBehind = behindAt(s),
                    dir -> cfg().photoOrthoBehind = Math.max(0, Math.min(ModConfig.MAX_ORTHO_BEHIND,
                            cfg().photoOrthoBehind / 8 * 8 + dir * 8)),
                    "An orthographic view also shows what is this far behind the camera. "
                            + "Lower it if a hill or wall behind you covers the picture.");
            y += ROW;
        }

        this.addRenderableWidget(Button.builder(Component.literal(motionLabel()), b -> {
                    PhotoMode.cycleMotion(this.minecraft);
                    b.setMessage(Component.literal(motionLabel()));
                })
                .tooltip(Tips.of(
                        "Free: you fly the camera.\n"
                                + "Orbit a block: it circles what is in the middle of the view; the mouse and the "
                                + "movement keys go around it, closer and further.\n"
                                + "Orbit you: the same around you, and it follows you when you move yourself.\n"
                                + "Face you: it stays where it is and keeps turning to face you."))
                .bounds(x, y, COLUMN_W, 20).build());
        y += ROW;

        this.addRenderableWidget(Button.builder(Component.literal(controlLabel()), b -> {
                    PhotoMode.toggleControl(this.minecraft);
                    b.setMessage(Component.literal(controlLabel()));
                })
                .tooltip(Tips.of(
                        "Camera: the keys and mouse fly the camera.\n"
                                + "You: they move you as usual while the camera stays where it is, to walk into the "
                                + "shot and line it up.\n"
                                + Shutterbug.photoControlKey.getTranslatedKeyMessage().getString()
                                + " switches it in photo mode too."))
                .bounds(x, y, half, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal(lockLabel()), b -> {
                    PhotoMode.toggleLock(this.minecraft);
                    b.setMessage(Component.literal(lockLabel()));
                })
                .tooltip(Tips.of(
                        "Locks the camera so the movement keys, the mouse and scrolling can't nudge it. Presets, "
                                + "Back to You and these sliders still move it. "
                                + Shutterbug.photoLockKey.getTranslatedKeyMessage().getString()
                                + " locks and unlocks it in photo mode too."))
                .bounds(x + half + 4, y, COLUMN_W - half - 4, 20).build());
        y += ROW;

        this.addRenderableWidget(Button.builder(Component.literal("Presets..."),
                        b -> GalleryCompat.setScreen(this.minecraft, new PresetsScreen(this)))
                .tooltip(Tips.of(
                        "Save photo mode under a name and load it later: the camera's position, the view and the "
                                + "other settings, or only some of them. Good for shooting build progress from the "
                                + "same place, or a look you like."))
                .bounds(x, y, half, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Back to You"), b -> {
                    PhotoMode.resetCamera(this.minecraft);
                    this.rebuildWidgets();
                })
                .tooltip(Tips.of("Puts the camera back where you stand, looking where you look"))
                .bounds(x + half + 4, y, COLUMN_W - half - 4, 20).build());
        y += ROW;
        panelBottom = y;

        // ---- the scene and taking the picture (right column, or under the first one on narrow windows)
        if (this.width >= 2 * COLUMN_W + 60) {
            rightX = this.width - 10 - COLUMN_W;
            x = rightX;
            y = 26;
        } else {
            rightX = -1;
            y += 6;
        }

        // time of day: only how it looks here, the world's own time is not changed
        addSlider(x, y, () -> sliderForTime(PhotoMode.shownTimeOfDay(this.minecraft)),
                () -> "Time: " + clock(PhotoMode.shownTimeOfDay(this.minecraft))
                        + (PhotoMode.timeOfDay() < 0 ? " (world)" : ""),
                s -> PhotoMode.setTimeOfDay(timeForSlider(s)),
                dir -> PhotoMode.setTimeOfDay(Math.floorMod(
                        Math.round(PhotoMode.shownTimeOfDay(this.minecraft) / 250f) * 250 + dir * 250, 24000)),
                "Changes the time of day you see, for the photo only: the world's own time goes on as before, "
                        + "and on servers nobody else sees it. Scroll over it for 15 minute steps.");
        y += ROW;
        int third = (COLUMN_W - 8) / 3;
        String[][] presets = {{"Sunrise", "23000"}, {"Day", "1000"}, {"Noon", "6000"},
                {"Sunset", "12000"}, {"Night", "13000"}, {"Midnight", "18000"}};
        for (int i = 0; i < presets.length; i++) {
            int ticks = Integer.parseInt(presets[i][1]);
            int bx = x + (i % 3) * (third + 4);
            int bw = i % 3 == 2 ? COLUMN_W - 2 * (third + 4) : third;
            this.addRenderableWidget(Button.builder(Component.literal(presets[i][0]), b -> {
                        PhotoMode.setTimeOfDay(ticks);
                        refreshSliders();
                    })
                    .tooltip(Tips.of(presets[i][0] + " (" + clock(ticks) + ")"))
                    .bounds(bx, y + (i / 3) * ROW, bw, 20).build());
        }
        y += 2 * ROW;
        Button worldTime = this.addRenderableWidget(Button.builder(Component.literal("World Time"), b -> {
                    PhotoMode.setTimeOfDay(-1);
                    refreshSliders();
                })
                .tooltip(Tips.of("Back to the world's own time"))
                .bounds(x, y, half, 20).build());
        this.worldTimeButton = worldTime;
        worldTime.active = PhotoMode.timeOfDay() >= 0;
        this.addRenderableWidget(Button.builder(Component.literal("Scene..."),
                        b -> GalleryCompat.setScreen(this.minecraft, new PhotoSceneScreen(this)))
                .tooltip(Tips.of(
                        "Brightness, fog, clouds, weather, name tags, freezing the world, and leaving players, mobs "
                                + "or items out of the picture"))
                .bounds(x + half + 4, y, COLUMN_W - half - 4, 20).build());
        y += ROW + 6;

        this.addRenderableWidget(Button.builder(Component.literal(frameLabel()), b -> {
                    PhotoMode.cycleAspect();
                    b.setMessage(Component.literal(frameLabel()));
                })
                .tooltip(Tips.of(
                        "The shape of the picture. The view shows the frame, and screenshots are cropped to it.\n"
                                + "Full: the whole view\n"
                                + "16:9: widescreen\n"
                                + "3:2: like a camera photo\n"
                                + "4:3: classic\n"
                                + "1:1: square\n"
                                + "4:5: portrait\n"
                                + "9:16: tall, for a phone\n"
                                + "21:9: extra wide"))
                .bounds(x, y, half, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Grid: " + PhotoMode.grid().label), b -> {
                    PhotoMode.cycleGrid();
                    b.setMessage(Component.literal("Grid: " + PhotoMode.grid().label));
                })
                .tooltip(Tips.of(
                        "Guide lines inside the frame, never in the screenshot.\n"
                                + "Thirds: the rule of thirds\n"
                                + "Golden: the golden ratio\n"
                                + "Cross: a small cross in the middle"))
                .bounds(x + half + 4, y, COLUMN_W - half - 4, 20).build());
        y += ROW;

        this.addRenderableWidget(Button.builder(Component.literal(timerLabel()), b -> {
                    PhotoMode.cycleTimer();
                    b.setMessage(Component.literal(timerLabel()));
                })
                .tooltip(Tips.of(
                        "Waits this long before taking a photo mode screenshot (any of them: the key, these buttons, "
                                + "high-res), so you can get into place first"))
                .bounds(x, y, third, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Screenshot"), b -> {
                    BigCapture.request(this.minecraft, BigCapture.Kind.CLEAN);
                    onClose();
                })
                .tooltip(Tips.of("Takes a screenshot of this view (same as the screenshot key)"))
                .bounds(x + third + 4, y, third, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("High-Res"), b -> {
                    onClose();
                    BigCapture.request(this.minecraft, BigCapture.Kind.HIGH_RES);
                })
                .tooltip(Tips.of("Takes a high-res screenshot of this view, at the size from the capture settings"))
                .bounds(x + 2 * (third + 4), y, COLUMN_W - 2 * (third + 4), 20).build());
        y += ROW + 6;

        this.addRenderableWidget(Button.builder(Component.literal("Resume"), b -> onClose())
                .tooltip(Tips.of("Back to photo mode (or press Esc)"))
                .bounds(x, y, half, 20).build());
        // opened directly: Minecraft.pauseGame only opens the pause menu when no screen is open, and this one is
        this.addRenderableWidget(Button.builder(Component.literal("Game Menu"),
                        b -> GalleryCompat.setScreen(this.minecraft, new net.minecraft.client.gui.screens.PauseScreen(true)))
                .tooltip(Tips.of("The normal pause menu. Photo mode stays on."))
                .bounds(x + half + 4, y, COLUMN_W - half - 4, 20).build());
        y += ROW;
        this.addRenderableWidget(Button.builder(Component.literal("Leave Photo Mode"), b -> PhotoMode.exit(this.minecraft))
                .bounds(x, y, COLUMN_W, 20).build());
        y += ROW;
        if (rightX >= 0) {
            rightBottom = y;
        } else {
            panelBottom = y;
        }
    }

    private Button worldTimeButton;

    private void refreshSliders() {
        for (Slider slider : sliders) slider.refresh();
        if (worldTimeButton != null) worldTimeButton.active = PhotoMode.timeOfDay() >= 0;
    }

    /** The time slider runs from midnight to midnight; the game's day starts at 6:00 (tick 0). */
    private static double sliderForTime(int ticks) {
        return Math.floorMod(ticks - 18000, 24000) / 24000.0;
    }

    private static int timeForSlider(double s) {
        int ticks = (int) Math.round(s * 24000 / 50) * 50; // 3 minute steps while dragging
        return Math.floorMod(ticks + 18000, 24000);
    }

    /** "06:00" for tick 0. */
    static String clock(int ticks) {
        int t = Math.floorMod(ticks + 6000, 24000);
        return String.format(Locale.ROOT, "%02d:%02d", t / 1000, t % 1000 * 60 / 1000);
    }

    private static String controlLabel() {
        return "Move: " + (PhotoMode.controllingPlayer() ? "You" : "Camera");
    }

    private static String lockLabel() {
        return "Lock: " + (PhotoMode.locked() ? "On" : "Off");
    }

    private static String motionLabel() {
        return "Camera: " + PhotoMode.motion().label;
    }

    private static String frameLabel() {
        return "Frame: " + PhotoMode.aspect().label;
    }

    private static String timerLabel() {
        int s = PhotoMode.timerSeconds();
        return "Timer: " + (s == 0 ? "Off" : s + "s");
    }

    private static String isometricLabel() {
        return "Isometric angle: " + (PhotoMode.isometricAngle() ? "On" : "Off");
    }

    private static float fovAt(double s) {
        return (float) (PhotoMode.MIN_FOV * Math.pow(PhotoMode.MAX_FOV / PhotoMode.MIN_FOV, s));
    }

    private static float widthAt(double s) {
        return (float) (PhotoMode.MIN_ORTHO * Math.pow(PhotoMode.MAX_ORTHO / PhotoMode.MIN_ORTHO, s));
    }

    private static float rollAt(double s) {
        float r = (float) (s * 180 - 90);
        return Math.abs(r) < 1.5f ? 0f : r; // easy to get back to level
    }

    private static float speedAt(double s) {
        return (float) (ModConfig.MIN_PHOTO_SPEED * Math.pow(ModConfig.MAX_PHOTO_SPEED / ModConfig.MIN_PHOTO_SPEED, s));
    }

    private static int behindAt(double s) {
        return (int) Math.round(s * ModConfig.MAX_ORTHO_BEHIND / 8) * 8;
    }

    private void addSlider(int x, int y, DoubleSupplier position, Supplier<String> label, DoubleConsumer apply,
                           IntConsumer step, String tooltip) {
        Slider slider = this.addRenderableWidget(new Slider(x, y, COLUMN_W, position, label, apply, step));
        slider.setTooltip(Tips.of(tooltip));
        sliders.add(slider);
    }

    /**
     * Over a slider: one small step per notch (up raises it). Anywhere else: the same as in photo mode itself,
     * 5 degrees of field of view per notch, or of tilt with Alt held.
     */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0) return false;
        // the game multiplies by the scroll sensitivity setting; photo mode counts notches
        double sensitivity = this.minecraft.options.mouseWheelSensitivity().get();
        double notches = sensitivity > 0 ? scrollY / sensitivity : scrollY;
        for (Slider slider : sliders) {
            if (slider.isMouseOver(mouseX, mouseY)) {
                slider.step(notches > 0 ? 1 : -1);
                refreshSliders();
                return true;
            }
        }
        PhotoMode.scroll(notches, PhotoMode.altDown());
        refreshSliders();
        return true;
    }

    @Override
    public void removed() {
        cfg().save(); // speed and "behind camera" are remembered
        super.removed();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (Shutterbug.photoModeKey != null && Shutterbug.photoModeKey.matches(event)) {
            PhotoMode.exit(this.minecraft);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        PhotoMode.showHints();
        GalleryCompat.setScreen(this.minecraft, null);
    }

    @Override
    public boolean isPauseScreen() {
        return false; // the world keeps going unless it is frozen
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        // no blur or darkening: the shot stays visible
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        PhotoMode.renderGrid(g); // under the panel, so the framing can be judged while changing settings
        GalleryCompat.nextLayer(g);
        if (worldTimeButton != null) worldTimeButton.active = PhotoMode.timeOfDay() >= 0; // a drag sets it too
        GalleryCompat.fill(g, 4, 4, 10 + COLUMN_W + 6, panelBottom + 2, 0xA0000000);
        GalleryCompat.text(g, this.font, "§6" + this.title.getString(), 10, 12, 0xFFFFFFFF, true);
        if (rightX >= 0) {
            GalleryCompat.fill(g, rightX - 6, 4, this.width - 4, rightBottom + 2, 0xA0000000);
            GalleryCompat.text(g, this.font, "§6Scene and Capture", rightX, 12, 0xFFFFFFFF, true);
        }
        super.extractRenderState(g);

        // the controls, bottom left, where photo mode shows them too (without the title), and any message
        List<String> all = PhotoMode.controlLines();
        List<String> lines = new java.util.ArrayList<>(all.subList(1, all.size()));
        String status = PhotoMode.status();
        if (status != null) lines.add("§e" + status);
        PhotoMode.drawControls(g, this.font, null, lines, panelBottom + 2);
    }

    /**
     * A slider over one photo mode value. Its label always shows the value itself, and it can be set back from
     * the value (after the mouse wheel changed it) without applying anything.
     */
    static final class Slider extends AbstractSliderButton {
        private final DoubleSupplier position;   // the value, as a slider position 0..1
        private final Supplier<String> label;
        private final DoubleConsumer apply;      // slider position -> value
        private final IntConsumer step;          // one small step up (+1) or down (-1)

        Slider(int x, int y, int w, DoubleSupplier position, Supplier<String> label, DoubleConsumer apply, IntConsumer step) {
            super(x, y, w, 20, Component.empty(), clamp(position.getAsDouble()));
            this.position = position;
            this.label = label;
            this.apply = apply;
            this.step = step;
            updateMessage();
        }

        private static double clamp(double v) {
            return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v));
        }

        /** Back in line with the value, after it was changed somewhere else. */
        void refresh() {
            this.value = clamp(position.getAsDouble());
            updateMessage();
        }

        void step(int direction) {
            step.accept(direction);
            refresh();
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (!this.active || !this.visible || scrollY == 0) return false;
            step(scrollY > 0 ? 1 : -1);
            return true;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(label.get()));
        }

        @Override
        protected void applyValue() {
            apply.accept(this.value);
        }
    }
}
