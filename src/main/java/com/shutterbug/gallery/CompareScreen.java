package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Two screenshots compared: one over the other with a divider you drag across (before | after), or side by side.
 * Made for build progress shot from the same photo mode preset, where the pictures line up exactly.
 */
public class CompareScreen extends Screen {
    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static final int PAD = 8;
    private static final int TOP = 30;
    private static final int BOTTOM = 32;

    private final Screen parent;
    private final ScreenshotEntry[] entries = new ScreenshotEntry[2];
    private final Identifier[] textures = new Identifier[2];
    private final int[] w = new int[2], h = new int[2];
    private final String[] errors = new String[2];
    private double divider = 0.5;  // 0..1 across the picture
    private boolean sideBySide;
    private boolean dragging;
    private Button modeButton;

    public CompareScreen(Screen parent, ScreenshotEntry before, ScreenshotEntry after) {
        super(Component.literal("Compare"));
        this.parent = parent;
        // the older one on the left
        boolean swap = before.modified > after.modified;
        entries[0] = swap ? after : before;
        entries[1] = swap ? before : after;
        for (int i = 0; i < 2; i++) load(i);
    }

    private void load(int i) {
        ScreenshotEntry e = entries[i];
        Minecraft mc = Minecraft.getInstance();
        SystemActions.async(() -> {
            NativeImage image = null;
            try {
                image = NativeImage.read(Files.readAllBytes(e.path));
            } catch (Throwable t) {
                errors[i] = "Could not load " + e.fileName;
            }
            final NativeImage img = image;
            mc.execute(() -> {
                if (img == null) return;
                if (this.minecraft != null && GalleryCompat.currentScreen(this.minecraft) != this) {
                    img.close(); // closed before it loaded
                    return;
                }
                w[i] = img.getWidth();
                h[i] = img.getHeight();
                Identifier id = GalleryCompat.id("compare/" + COUNTER.incrementAndGet());
                GalleryCompat.registerTexture(id, img, !MetadataIndex.pixelShot(e));
                textures[i] = id;
            });
        });
    }

    @Override
    protected void init() {
        modeButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    sideBySide = !sideBySide;
                    updateLabels();
                })
                .tooltip(Tips.of("Divider: drag across one picture laid over the other.\n"
                        + "Side by side: both next to each other."))
                .bounds(this.width / 2 - 154, this.height - 26, 150, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 + 4, this.height - 26, 150, 20).build());
        updateLabels();
    }

    private void updateLabels() {
        modeButton.setMessage(Component.literal(sideBySide ? "View: Side by Side" : "View: Divider"));
    }

    /** {x, y, w, h} of picture i fitted into the box. */
    private int[] fit(int i, int bx, int by, int bw, int bh) {
        double s = Math.min(bw / (double) w[i], bh / (double) h[i]);
        int dw = Math.max(1, (int) Math.round(w[i] * s)), dh = Math.max(1, (int) Math.round(h[i] * s));
        return new int[]{bx + (bw - dw) / 2, by + (bh - dh) / 2, dw, dh};
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        super.extractRenderState(g);
        int bx = PAD, by = TOP, bw = this.width - 2 * PAD, bh = this.height - TOP - BOTTOM;
        GalleryCompat.fill(g, 0, by - 2, this.width, by + bh + 2, 0xFF0B0B0B);
        GalleryCompat.centeredText(g, this.font, this.title.getString(), this.width / 2, 8, 0xFFFFFFFF, true);

        if (textures[0] == null || textures[1] == null) {
            String msg = errors[0] != null ? errors[0] : errors[1] != null ? errors[1] : "Loading...";
            GalleryCompat.centeredText(g, this.font, msg, this.width / 2, by + bh / 2 - 4, 0xFFFFFFFF, true);
            return;
        }
        if (sideBySide) {
            int half = (bw - 6) / 2;
            for (int i = 0; i < 2; i++) {
                int[] r = fit(i, bx + i * (half + 6), by, half, bh);
                GalleryCompat.blit(g, textures[i], r[0], r[1], r[2], r[3], w[i], h[i]);
                label(g, entries[i].fileName, r[0] + 3, r[1] + 3, r[0] + r[2] - 3);
            }
            return;
        }
        // the first picture decides the frame; the second is fitted into the same box
        int[] a = fit(0, bx, by, bw, bh);
        int[] b = fit(1, bx, by, bw, bh);
        int cut = a[0] + (int) Math.round(a[2] * divider);
        GalleryCompat.enableScissor(g, bx, by, cut, by + bh);
        GalleryCompat.blit(g, textures[0], a[0], a[1], a[2], a[3], w[0], h[0]);
        GalleryCompat.disableScissor(g);
        GalleryCompat.enableScissor(g, cut, by, bx + bw, by + bh);
        GalleryCompat.blit(g, textures[1], b[0], b[1], b[2], b[3], w[1], h[1]);
        GalleryCompat.disableScissor(g);
        GalleryCompat.nextLayer(g);
        GalleryCompat.fill(g, cut - 1, by, cut + 1, by + bh, 0xFFFFFFFF);
        GalleryCompat.fill(g, cut - 5, by + bh / 2 - 12, cut + 5, by + bh / 2 + 12, 0xFFFFFFFF);
        label(g, entries[0].fileName, a[0] + 3, a[1] + 3, cut - 6);
        String right = entries[1].fileName;
        int rw = this.font.width(right);
        int rx = Math.max(cut + 6, b[0] + b[2] - rw - 3);
        label(g, right, rx, b[1] + 3, b[0] + b[2] - 3);
        if (w[0] * h[1] != w[1] * h[0]) {
            GalleryCompat.centeredText(g, this.font, "§7The pictures have different shapes, so they don't line up exactly",
                    this.width / 2, by + bh - 12, 0xFFFFFFFF, true);
        }
    }

    private void label(GuiGraphicsExtractor g, String text, int x, int y, int maxX) {
        if (maxX - x < 20) return;
        String s = this.font.plainSubstrByWidth(text, maxX - x - 4);
        GalleryCompat.fill(g, x - 2, y - 2, x + this.font.width(s) + 2, y + 10, 0xA0000000);
        GalleryCompat.text(g, this.font, s, x, y, 0xFFFFFFFF, false);
    }

    private void moveDivider(double mouseX) {
        if (textures[0] == null) return;
        int[] a = fit(0, PAD, TOP, this.width - 2 * PAD, this.height - TOP - BOTTOM);
        divider = Math.max(0, Math.min(1, (mouseX - a[0]) / a[2]));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        double my = GalleryCompat.mouseY(event);
        if (!sideBySide && GalleryCompat.isLeftClick(event) && my >= TOP && my < this.height - BOTTOM) {
            dragging = true;
            moveDivider(GalleryCompat.mouseX(event));
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging) {
            moveDivider(GalleryCompat.mouseX(event));
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = false;
        return super.mouseReleased(event);
    }

    @Override
    public void removed() {
        for (int i = 0; i < 2; i++) {
            if (textures[i] != null) {
                GalleryCompat.releaseTexture(textures[i]);
                textures[i] = null;
            }
        }
        super.removed();
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }
}
