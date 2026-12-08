package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * In-game settings, in three tabs: Screenshots (capture, chat message, clipboard, preview), Automatic (advancement,
 * death and event screenshots) and Files &amp; Uploads (details saved in screenshots, folder, uploads). Opened from the
 * gallery's Settings button, Mod Menu's config button, or /shutterbug config. Every change is saved straight away.
 */
public class SettingsScreen extends Screen {
    private static final int ROW_H = 24;
    private static final int BUTTON_W = 210;
    private static final int TAB_W = 110;
    private static final int HEADING_H = 14;

    private enum Tab {
        SCREENSHOTS("Screenshots", "Taking screenshots and what happens right after"),
        AUTOMATIC("Automatic", "Screenshots taken by themselves, in the worlds you choose"),
        FILES("Files & Uploads", "What is saved in each screenshot, where they go, and uploading");

        final String label;
        final String description;

        Tab(String label, String description) {
            this.label = label;
            this.description = description;
        }
    }

    /** The tab last looked at, while the game runs. */
    private static Tab lastTab = Tab.SCREENSHOTS;

    private final Screen parent;
    private Tab tab = lastTab;
    private int descriptionY;
    private int previewHeadingX = -1, previewHeadingY;

    private Button chatButton;
    private Button copyButton;
    private Button chatShotButton;
    private Button tooltipSizeButton;
    private Button soundButton;
    private Button trashButton;
    private Button previewButton;
    private Button cornerButton;
    private Button sizeButton;
    private Slider durationSlider;

    public SettingsScreen(Screen parent) {
        super(Component.literal("Shutterbug Settings"));
        this.parent = parent;
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new SettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected void init() {
        chatButton = copyButton = chatShotButton = tooltipSizeButton = soundButton = trashButton = previewButton = cornerButton = sizeButton = null;
        durationSlider = null;
        previewHeadingX = -1;

        // the tabs; the open one is greyed out
        Tab[] tabs = Tab.values();
        int tabsX = this.width / 2 - (tabs.length * TAB_W + (tabs.length - 1) * 4) / 2;
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            Button b = this.addRenderableWidget(Button.builder(Component.literal(t.label), btn -> {
                tab = t;
                lastTab = t;
                rebuildWidgets();
            }).bounds(tabsX + i * (TAB_W + 4), 28, TAB_W, 20).build());
            b.active = t != tab;
        }
        descriptionY = 54;
        int top = descriptionY + 18;

        switch (tab) {
            case SCREENSHOTS -> initScreenshots(top);
            case AUTOMATIC -> initAutomatic(top);
            case FILES -> initFiles(top);
        }

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 100, this.height - 28, 200, 20).build());
        updateLabels();
    }

    // ------------------------------------------------------------------ Screenshots tab

    private void initScreenshots(int top) {
        ModConfig cfg = cfg();
        // capture, chat and clipboard, then the preview: one column, or two side by side when the window is short
        int oneColumnH = 11 * ROW_H + HEADING_H + 6;
        // two columns get narrower buttons on small windows (1280 x 720 at GUI scale 3) rather than running off the
        // bottom of the screen in one column
        boolean twoColumns = top + oneColumnH > this.height - 34 && (this.width - 24) / 2 >= 150;
        int bw = twoColumns ? Math.min(BUTTON_W, (this.width - 24) / 2) : BUTTON_W;
        int x = twoColumns ? this.width / 2 - bw - 4 : this.width / 2 - bw / 2;
        int y = top;

        this.addRenderableWidget(Button.builder(Component.literal("Screenshot Capture..."),
                        b -> GalleryCompat.setScreen(this.minecraft, new CaptureSettingsScreen(this)))
                .tooltip(Tips.of(
                        "Hotbar and hand in screenshots, clean screenshots, screenshots bigger than your screen, "
                                + "and 360 degree panoramas you can look around in"))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        soundButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            var choices = com.shutterbug.capture.ShutterSound.Choice.values();
            cfg.shutterSound = (cfg.shutterSound + 1) % choices.length;
            save();
            com.shutterbug.capture.ShutterSound.play(choices[cfg.shutterSound]); // hear the one picked
        }).tooltip(Tips.of(
                "The sound a screenshot makes once it is saved, as its preview comes up. Click to hear each one. "
                        + "Its volume is the Interface slider in Options > Music & Sounds."))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        chatButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.enhancedChatMessage = !cfg.enhancedChatMessage;
            save();
        }).tooltip(Tips.of(
                "Replace the vanilla \"Saved screenshot\" chat line with one that has Copy, Delete, View, Edit, Folder and Upload links"))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        copyButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.copyOnCapture = !cfg.copyOnCapture;
            save();
        }).tooltip(Tips.of(
                "Put every new screenshot on the clipboard, ready to paste into Discord or anywhere else"))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        chatShotButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.chatShotButton = (cfg.chatShotButton + 1) % com.shutterbug.capture.ChatShot.ButtonPlace.values().length;
            save();
        }).tooltip(Tips.of(
                "Where the Screenshot Chat button goes in the chat window, so it doesn't cover another mod's "
                        + "button. Hidden leaves only the Screenshot Chat key (F12 by default, in Controls)."))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        tooltipSizeButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.tooltipShotScale = cfg.tooltipShotScale % 4 + 1;
            save();
        }).tooltip(Tips.of(
                "How big tooltip screenshots are saved: as on screen, or 2, 3 or 4 times bigger with sharp pixels, "
                        + "so they are easy to read when shared. Point at an item in an inventory and press the "
                        + "Screenshot Chat / Tooltip key (F12 by default) to take one."))
                .bounds(x, y, bw, 20).build());
        y += ROW_H + 6;

        if (twoColumns) {
            x = this.width / 2 + 4;
            y = top;
        }
        previewHeadingX = x;
        previewHeadingY = y + 2;
        y += HEADING_H;

        previewButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.previewEnabled = !cfg.previewEnabled;
            save();
        }).tooltip(Tips.of("Show a small picture of each new screenshot for a moment"))
                .bounds(x, y, bw, 20).build());
        y += ROW_H;

        cornerButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.previewCorner = cfg.previewCorner.next();
            save();
        }).bounds(x, y, bw, 20).build());
        y += ROW_H;

        sizeButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.previewSize = (cfg.previewSize + 1) % ScreenshotPreview.WIDTHS.length;
            save();
        }).bounds(x, y, bw, 20).build());
        y += ROW_H;

        int minS = ModConfig.MIN_PREVIEW_SECONDS;
        int maxS = ModConfig.MAX_PREVIEW_SECONDS;
        durationSlider = this.addRenderableWidget(new Slider(x, y, bw,
                (cfg.previewDurationSeconds - minS) / (double) (maxS - minS),
                v -> "Preview duration: " + (minS + (int) Math.round(v * (maxS - minS))) + " s",
                v -> {
                    cfg.previewDurationSeconds = minS + (int) Math.round(v * (maxS - minS));
                    cfg.save();
                }, maxS - minS));
        y += ROW_H;

        this.addRenderableWidget(Button.builder(Component.literal("Test Preview"), b -> testPreview())
                .tooltip(Tips.of("Show the preview for your newest screenshot"))
                .bounds(x, y, bw, 20).build());
    }

    // ------------------------------------------------------------------ Automatic tab

    private void initAutomatic(int top) {
        int x = this.width / 2 - BUTTON_W / 2;
        int y = top;
        page(x, y, "Advancement Screenshots...", () -> new AdvancementSettingsScreen(this),
                "When you earn an advancement: the worlds, the delay, and which rarities (normal, goal, challenge)");
        y += ROW_H;
        page(x, y, "Death Screenshots...", () -> new DeathSettingsScreen(this),
                "When you die: the worlds, the delay, which kinds of death, and whether the death screen is in it");
        y += ROW_H;
        page(x, y, "Event Screenshots...", () -> new EventSettingsScreen(this),
                "A new dimension or biome, a boss defeated or a raid won: the worlds, the delay and which events");
    }

    // ------------------------------------------------------------------ Files & Uploads tab

    private void initFiles(int top) {
        int x = this.width / 2 - BUTTON_W / 2;
        int y = top;
        page(x, y, "Screenshot Metadata...", () -> new MetadataSettingsScreen(this),
                "Coordinates, in-game day and time, seed and more saved inside each screenshot, "
                        + "and the worlds/servers where that is turned off");
        y += ROW_H;
        page(x, y, "Screenshot Folder...", () -> new FolderSettingsScreen(this),
                "Where screenshots are saved and where the gallery looks for them:\n" + ScreenshotScanner.screenshotsDir());
        y += ROW_H;
        trashButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg().deleteToTrash = !cfg().deleteToTrash;
            save();
        }).tooltip(Tips.of(
                "What deleting a screenshot in the gallery, the viewer or the chat message does.\n"
                        + SystemActions.trashName() + ": it goes to the " + SystemActions.trashName()
                        + ", where you can restore it.\n"
                        + "Deleted for good: it is gone right away and can't be brought back."))
                .bounds(x, y, BUTTON_W, 20).build());
        y += ROW_H;
        page(x, y, "Uploads...", () -> new UploadSettingsScreen(this),
                "Upload screenshots to Catbox, Litterbox, ImgBB or Imgur, and how each one works");
    }

    /** A button that opens another settings page. */
    private void page(int x, int y, String label, java.util.function.Supplier<Screen> page, String tooltip) {
        this.addRenderableWidget(Button.builder(Component.literal(label), b -> GalleryCompat.setScreen(this.minecraft, page.get()))
                .tooltip(Tips.of(tooltip))
                .bounds(x, y, BUTTON_W, 20).build());
    }

    private void save() {
        cfg().save();
        updateLabels();
    }

    private void updateLabels() {
        ModConfig cfg = cfg();
        if (chatButton != null) {
            chatButton.setMessage(Component.literal("Chat message: " + (cfg.enhancedChatMessage ? "With links" : "Vanilla")));
        }
        if (copyButton != null) {
            copyButton.setMessage(Component.literal("Copy new screenshots: " + (cfg.copyOnCapture ? "On" : "Off")));
        }
        if (trashButton != null) {
            trashButton.setMessage(Component.literal("Deleted screenshots: "
                    + (cfg.deleteToTrash ? SystemActions.trashName() : "Deleted for good")));
        }
        if (chatShotButton != null) {
            chatShotButton.setMessage(Component.literal("Chat screenshot button: "
                    + com.shutterbug.capture.ChatShot.buttonPlace().label));
        }
        if (soundButton != null) {
            soundButton.setMessage(Component.literal("Screenshot sound: " + com.shutterbug.capture.ShutterSound.choice().label));
        }
        if (tooltipSizeButton != null) {
            tooltipSizeButton.setMessage(Component.literal("Tooltip screenshot size: "
                    + (cfg.tooltipShotScale <= 1 ? "As on screen" : cfg.tooltipShotScale + "x")));
        }
        if (previewButton != null) {
            previewButton.setMessage(Component.literal("Screenshot preview: " + (cfg.previewEnabled ? "On" : "Off")));
            cornerButton.setMessage(Component.literal("Preview position: " + cfg.previewCorner.label));
            sizeButton.setMessage(Component.literal("Preview size: " + ScreenshotPreview.SIZE_NAMES[cfg.previewSize]));
            cornerButton.active = cfg.previewEnabled;
            sizeButton.active = cfg.previewEnabled;
            durationSlider.active = cfg.previewEnabled;
        }
    }

    private void testPreview() {
        if (!cfg().previewEnabled) {
            return;
        }
        Minecraft mc = this.minecraft;
        SystemActions.async(() -> {
            ScreenshotScanner.Result result = ScreenshotScanner.scan(ScreenshotScanner.screenshotsDir());
            Path newest = result.entries.stream()
                    .max(Comparator.comparingLong(e -> e.modified))
                    .map(e -> e.path)
                    .orElse(null);
            if (newest != null) {
                mc.execute(() -> ScreenshotPreview.show(newest));
            }
        });
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        super.extractRenderState(g);
        GalleryCompat.centeredText(g, this.font, this.title.getString(), this.width / 2, 12, 0xFFFFFFFF, true);
        GalleryCompat.centeredText(g, this.font, tab.description, this.width / 2, descriptionY, 0xFFAAAAAA, false);
        if (previewHeadingX >= 0) {
            GalleryCompat.text(g, this.font, "Preview", previewHeadingX + 2, previewHeadingY, 0xFFDDDDDD, false);
        }
    }

    /**
     * A 0..1 slider whose label and effect come from two small functions. The mouse wheel over it moves it one
     * step per notch: steps is how many steps the whole slider has (one per value it can show).
     */
    static final class Slider extends AbstractSliderButton {
        private final DoubleFunction<String> label;
        private final DoubleConsumer apply;
        private final int steps;

        Slider(int x, int y, int w, double value, DoubleFunction<String> label, DoubleConsumer apply) {
            this(x, y, w, value, label, apply, 100);
        }

        Slider(int x, int y, int w, double value, DoubleFunction<String> label, DoubleConsumer apply, int steps) {
            super(x, y, w, 20, Component.empty(), Math.max(0, Math.min(1, value)));
            this.label = label;
            this.apply = apply;
            this.steps = Math.max(1, steps);
            updateMessage();
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (!this.active || !this.visible || scrollY == 0) return false;
            double next = Math.max(0, Math.min(1, (Math.round(this.value * steps) + Math.signum(scrollY)) / steps));
            if (next != this.value) {
                this.value = next;
                applyValue();
                updateMessage();
            }
            return true;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(label.apply(this.value)));
        }

        @Override
        protected void applyValue() {
            apply.accept(this.value);
        }
    }
}
