package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.capture.BigCapture;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Settings for high-resolution screenshots and 360 degree panoramas. Every change is saved straight away. */
public class CaptureSettingsScreen extends Screen {
    private static final int[][] PRESETS = {{1920, 1080}, {2560, 1440}, {3840, 2160}, {5120, 2880}, {7680, 4320}};
    private static final String[] PRESET_NAMES = {"1080p", "1440p", "4K", "5K", "8K"};

    private final Screen parent;
    private Button presetButton;
    private EditBox widthBox;
    private EditBox heightBox;
    private Button smoothButton;
    private Button delayButton;
    private Button hudButton;
    private Button handButton;
    private Button normalHudButton;
    private Button normalHandButton;
    private Button panoramaButton;
    private Button facesButton;
    private boolean updating;
    private int maxSize;
    private int top;

    public CaptureSettingsScreen(Screen parent) {
        super(Component.literal("Screenshot Capture"));
        this.parent = parent;
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new CaptureSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected void init() {
        maxSize = BigCapture.maxTextureSize();
        ModConfig cfg = cfg();
        int w = Math.min(400, this.width - 20);
        int x = this.width / 2 - w / 2;
        int half = (w - 4) / 2;
        top = Math.max(24, (this.height - 30 - 196) / 2);

        // ---- normal screenshots (F2)
        int y = top + 12;
        normalHudButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().screenshotShowHud = !cfg().screenshotShowHud;
                    save();
                })
                .tooltip(Tips.of(
                        "Include the hotbar, health, crosshair, chat and the rest of the HUD in normal screenshots"))
                .bounds(x, y, half, 20).build());
        normalHandButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().screenshotShowHand = !cfg().screenshotShowHand;
                    save();
                })
                .tooltip(Tips.of("Include your hand and the item you are holding in normal screenshots"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());

        // ---- high-res
        y = top + 50;
        presetButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> nextPreset())
                .tooltip(Tips.of("Common sizes. Type any width and height on the right for your own."))
                .bounds(x, y, half, 20).build());
        int boxW = (w - half - 4 - 14) / 2;
        widthBox = box(x + half + 4, y, boxW, cfg.hugeWidth, "Width");
        heightBox = box(x + half + 4 + boxW + 14, y, boxW, cfg.hugeHeight, "Height");
        y += 24;
        smoothButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().hugeSmooth = !cfg().hugeSmooth;
                    save();
                })
                .tooltip(Tips.of(
                        "Renders at twice the width and height and scales down: smoother edges, but 4 times the work. "
                                + "Skipped when that would be too big for your graphics card."))
                .bounds(x, y, half, 20).build());
        delayButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().captureDelay = (cfg().captureDelay + 1) % ModConfig.CAPTURE_DELAYS.length;
                    save();
                })
                .tooltip(Tips.of(
                        "Wait a few seconds after the key press, with a countdown, to get into position"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());
        y += 24;
        hudButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().hugeShowHud = !cfg().hugeShowHud;
                    save();
                })
                .tooltip(Tips.of(
                        "Include the hotbar, health, crosshair and the rest of the HUD, scaled up to fit the picture"))
                .bounds(x, y, half, 20).build());
        handButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().hugeShowHand = !cfg().hugeShowHand;
                    save();
                })
                .tooltip(Tips.of("Include your hand and the item you are holding"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());
        y = top + 150;

        // ---- panoramas
        panoramaButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().panoramaSize = (cfg().panoramaSize + 1) % ModConfig.PANORAMA_WIDTHS.length;
                    save();
                })
                .tooltip(Tips.of(
                        "Size of the finished 360 degree picture. Bigger is sharper when you look around."))
                .bounds(x, y, half, 20).build());
        facesButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().panoramaFaces = !cfg().panoramaFaces;
                    save();
                })
                .tooltip(Tips.of(
                        "Also keep the six separate views (panorama_0 to panorama_5.png), the format a resource pack "
                                + "uses for the title screen background"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 100, this.height - 28, 200, 20).build());
        updateLabels();
    }

    private EditBox box(int x, int y, int w, int value, String name) {
        EditBox box = new EditBox(this.font, x + 1, y + 1, w - 2, 18, Component.literal(name));
        box.setMaxLength(5);
        box.setValue(String.valueOf(value));
        box.setResponder(s -> {
            if (!updating) typed();
        });
        return this.addRenderableWidget(box);
    }

    private void typed() {
        int w = parse(widthBox.getValue()), h = parse(heightBox.getValue());
        if (w >= ModConfig.MIN_HUGE_SIZE && h >= ModConfig.MIN_HUGE_SIZE) {
            cfg().hugeWidth = Math.min(ModConfig.MAX_HUGE_SIZE, w);
            cfg().hugeHeight = Math.min(ModConfig.MAX_HUGE_SIZE, h);
            cfg().save();
        }
        updateLabels();
    }

    private static int parse(String s) {
        try {
            return s.isEmpty() ? 0 : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private int presetIndex() {
        for (int i = 0; i < PRESETS.length; i++) {
            if (PRESETS[i][0] == cfg().hugeWidth && PRESETS[i][1] == cfg().hugeHeight) return i;
        }
        return -1;
    }

    private void nextPreset() {
        int next = (presetIndex() + 1) % PRESETS.length;
        cfg().hugeWidth = PRESETS[next][0];
        cfg().hugeHeight = PRESETS[next][1];
        updating = true;
        widthBox.setValue(String.valueOf(cfg().hugeWidth));
        heightBox.setValue(String.valueOf(cfg().hugeHeight));
        updating = false;
        save();
    }

    private void save() {
        cfg().save();
        updateLabels();
    }

    private void updateLabels() {
        ModConfig cfg = cfg();
        int p = presetIndex();
        presetButton.setMessage(Component.literal("Size: " + (p >= 0 ? PRESET_NAMES[p] : "Custom")));
        smoothButton.setMessage(Component.literal("Smooth edges: " + (cfg.hugeSmooth ? "On" : "Off")));
        int delay = ModConfig.CAPTURE_DELAYS[cfg.captureDelay];
        delayButton.setMessage(Component.literal("Delay: " + (delay == 0 ? "None" : delay + " s")));
        normalHudButton.setMessage(Component.literal("Hotbar & HUD: " + (cfg.screenshotShowHud ? "On" : "Off")));
        normalHandButton.setMessage(Component.literal("Hand: " + (cfg.screenshotShowHand ? "On" : "Off")));
        hudButton.setMessage(Component.literal("Hotbar & HUD: " + (cfg.hugeShowHud ? "On" : "Off")));
        handButton.setMessage(Component.literal("Hand: " + (cfg.hugeShowHand ? "On" : "Off")));
        int pw = ModConfig.PANORAMA_WIDTHS[cfg.panoramaSize];
        panoramaButton.setMessage(Component.literal("Panorama: " + pw + " x " + pw / 2));
        facesButton.setMessage(Component.literal("Six separate views: " + (cfg.panoramaFaces ? "On" : "Off")));
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    private Minecraft mc() {
        return this.minecraft;
    }

    private static String keyName(KeyMapping key) {
        return key != null ? key.getTranslatedKeyMessage().getString() : "?";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        super.extractRenderState(g);
        int cx = this.width / 2;
        int maxW = this.width - 20;
        int w = Math.min(400, this.width - 20);
        int x = cx - w / 2;
        ModConfig cfg = cfg();
        GalleryCompat.centeredText(g, this.font, this.title.getString(), cx, 10, 0xFFFFFFFF, true);

        GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, "Screenshots  §7[" + keyName(mc().options.keyScreenshot)
                + "]  - clean screenshot [" + keyName(Shutterbug.cleanKey) + "] never shows them", w),
                x, top, 0xFFFFFFFF, true);
        GalleryCompat.text(g, this.font, "High-res screenshot  §7[" + keyName(Shutterbug.highResKey) + "]",
                x, top + 38, 0xFFFFFFFF, true);
        // the size line: megapixels, or why it will not work
        int bw = cfg.hugeWidth, bh = cfg.hugeHeight;
        String size;
        if (bw > maxSize || bh > maxSize) {
            size = "§cToo big: your graphics card goes up to " + maxSize + " x " + maxSize;
        } else if ((long) bw * bh > BigCapture.MAX_PIXELS) {
            size = "§cToo big: at most " + BigCapture.MAX_PIXELS / 1_000_000 + " million pixels";
        } else {
            boolean smoothFits = bw * 2 <= maxSize && bh * 2 <= maxSize && 4L * bw * bh <= BigCapture.MAX_PIXELS;
            size = "§7" + bw + " x " + bh + " = " + String.format("%.1f", bw * (double) bh / 1_000_000) + " megapixels"
                    + (cfg.hugeSmooth && !smoothFits ? ", §etoo big for smooth edges" : "");
        }
        int y = top + 122;
        GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, size, w), x, y, 0xFFFFFFFF, false);

        GalleryCompat.text(g, this.font, "Panorama (360°)  §7[" + keyName(Shutterbug.panoramaKey) + "]",
                x, top + 138, 0xFFFFFFFF, true);
        int noteY = top + 176;
        java.util.List<String> notes = Fmt.wrap(this.font, "Panoramas never show the HUD or hand and are saved in "
                + "screenshots/panorama. Open one in the gallery to look around in it. Change keys in Options > Controls.", w);
        for (int i = 0; i < notes.size(); i++) {
            GalleryCompat.text(g, this.font, notes.get(i), x, noteY + i * 11, 0xFF909090, false);
        }
    }
}
