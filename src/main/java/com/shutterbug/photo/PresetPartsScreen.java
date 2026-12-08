package com.shutterbug.photo;

import com.shutterbug.Tips;

import com.shutterbug.gallery.GalleryCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.EnumSet;

/** What new photo mode presets hold: a toggle per part, and quick choices for the usual mixes. */
public class PresetPartsScreen extends Screen {
    private static final int W = 240;
    private static final int ROW = 22;
    private final Screen parent;
    private int boxX, boxTop, boxBottom;

    public PresetPartsScreen(Screen parent) {
        super(Component.literal("What to Save"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int w = Math.min(W, this.width - 20);
        int third = (w - 8) / 3;
        int half = (w - 4) / 2;
        boxX = this.width / 2 - w / 2;
        boxTop = Math.max(10, this.height / 2 - 90);
        int y = boxTop + 18;

        quick(boxX, y, third, "Everything", EnumSet.allOf(PhotoMode.PresetPart.class),
                "The position and every setting");
        quick(boxX + third + 4, y, third, "Position", EnumSet.copyOf(PhotoMode.CAMERA_PARTS),
                "Only the camera: where it is and the way it looks, with its view, zoom and tilt. "
                        + "Loading it leaves the time, weather, scene and frame as they are.");
        quick(boxX + 2 * (third + 4), y, w - 2 * (third + 4), "Settings",
                EnumSet.complementOf(EnumSet.copyOf(PhotoMode.CAMERA_PARTS)),
                "The time, weather, scene and frame, without the camera: a look to use anywhere, wherever the "
                        + "camera is");
        y += ROW + 6;

        PhotoMode.PresetPart[] parts = PhotoMode.PresetPart.values();
        for (int i = 0; i < parts.length; i++) {
            PhotoMode.PresetPart part = parts[i];
            int bx = boxX + (i % 2) * (half + 4);
            int bw = i % 2 == 0 ? half : w - half - 4;
            this.addRenderableWidget(Button.builder(Component.literal(label(part)), b -> {
                        EnumSet<PhotoMode.PresetPart> now = PhotoMode.partsToSave();
                        if (!now.remove(part)) {
                            now.add(part);
                            // a position is only the same shot with the view, zoom and tilt it was saved with
                            if (part == PhotoMode.PresetPart.POSITION) now.addAll(PhotoMode.CAMERA_PARTS);
                        }
                        PhotoMode.setPartsToSave(now);
                        rebuildWidgets();
                    })
                    .tooltip(Tips.of(part == PhotoMode.PresetPart.POSITION
                            ? part.description + ". Turning it on also turns on View, Zoom and Tilt (they can still be turned off)."
                            : part.description))
                    .bounds(bx, y + (i / 2) * ROW, bw, 20).build());
        }
        y += (parts.length + 1) / 2 * ROW;
        boxBottom = y + 2;

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 75, Math.min(this.height - 24, y + 8), 150, 20).build());
    }

    private void quick(int x, int y, int w, String label, EnumSet<PhotoMode.PresetPart> parts, String tooltip) {
        this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
                    PhotoMode.setPartsToSave(parts);
                    rebuildWidgets();
                })
                .tooltip(Tips.of(tooltip))
                .bounds(x, y, w, 20).build());
    }

    private static String label(PhotoMode.PresetPart part) {
        return part.label + ": " + (PhotoMode.partsToSave().contains(part) ? "Saved" : "Not saved");
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        // the view stays visible
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        int w = Math.min(W, this.width - 20);
        GalleryCompat.fill(g, boxX - 6, boxTop - 6, boxX + w + 6, boxBottom + 2, 0xA0000000);
        GalleryCompat.centeredText(g, this.font, "§6" + this.title.getString(), this.width / 2, boxTop, 0xFFFFFFFF, true);
        super.extractRenderState(g);
    }
}
