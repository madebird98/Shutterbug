package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.mojang.blaze3d.platform.InputConstants;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where screenshots are saved (F2 and advancement screenshots) and where the gallery looks for them.
 * Empty = the game's own "screenshots" folder. Nothing is changed until Done.
 */
public class FolderSettingsScreen extends Screen {
    private final Screen parent;
    private EditBox pathBox;
    private Button doneButton;
    private String value;          // what is in the box (kept across resizes)
    private String statusText = "";
    private int statusColor = 0xFFAAAAAA;
    private String error;          // shown after a failed Done
    private int boxY;

    public FolderSettingsScreen(Screen parent) {
        super(Component.literal("Screenshot Folder"));
        this.parent = parent;
        ModConfig cfg = Shutterbug.config;
        this.value = cfg != null && cfg.screenshotDirectory != null ? cfg.screenshotDirectory : "";
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new FolderSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    /** Short text for the settings button. */
    public static String summary() {
        ModConfig cfg = Shutterbug.config;
        return cfg == null || ScreenshotScanner.parseDir(cfg.screenshotDirectory) == null ? "Default" : "Custom";
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int w = Math.min(420, this.width - 40);
        int x = cx - w / 2;
        boxY = 64;

        pathBox = new EditBox(this.font, x, boxY, w, 18, Component.literal("Folder"));
        pathBox.setMaxLength(1024);
        pathBox.setValue(value);
        pathBox.setHint(Component.literal("§8" + ScreenshotScanner.defaultScreenshotsDir()));
        pathBox.setResponder(s -> {
            value = s;
            error = null;
            validate();
        });
        this.addRenderableWidget(pathBox);
        this.setFocused(pathBox);

        int by = boxY + 24;
        int bw = (w - 8) / 3;
        this.addRenderableWidget(Button.builder(Component.literal("Browse..."), b -> browse())
                .tooltip(Tips.of("Choose a folder in a file window"))
                .bounds(x, by, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Use Default"), b -> pathBox.setValue(""))
                .tooltip(Tips.of("Save in the game's own screenshots folder:\n"
                        + ScreenshotScanner.defaultScreenshotsDir()))
                .bounds(x + bw + 4, by, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Open Folder"), b -> openFolder())
                .tooltip(Tips.of("Show this folder in your file manager"))
                .bounds(x + 2 * (bw + 4), by, w - 2 * (bw + 4), 20).build());

        doneButton = this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> apply())
                .bounds(cx - 104, this.height - 28, 100, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose())
                .bounds(cx + 4, this.height - 28, 100, 20).build());
        validate();
    }

    /** The folder the box describes; the default folder when it is empty. Null if the text is not a path. */
    private Path target() {
        if (value == null || value.isBlank()) return ScreenshotScanner.defaultScreenshotsDir();
        return ScreenshotScanner.parseDir(value);
    }

    private void validate() {
        Path p = target();
        boolean ok = true;
        if (p == null) {
            statusText = "§cThat is not a valid folder path";
            ok = false;
        } else if (Files.isRegularFile(p)) {
            statusText = "§cThat is a file, not a folder";
            ok = false;
        } else if (Files.isDirectory(p)) {
            statusText = "§aFolder found";
        } else {
            statusText = "§eThis folder does not exist yet - it will be created";
        }
        statusColor = 0xFFFFFFFF;
        if (doneButton != null) doneButton.active = ok;
    }

    private void browse() {
        Path start = target();
        while (start != null && !Files.isDirectory(start)) start = start.getParent();
        boolean shown = FolderPicker.pick(this.minecraft, start, picked -> {
            if (picked != null && pathBox != null) {
                pathBox.setValue(picked.toString());
            }
        });
        if (!shown) {
            error = "The folder window could not be opened here - type or paste the path instead.";
        }
    }

    private void openFolder() {
        Path p = target();
        if (p == null) return;
        Path existing = p;
        while (existing != null && !Files.isDirectory(existing)) existing = existing.getParent();
        if (existing == null) return;
        final Path folder = existing;
        SystemActions.async(() -> SystemActions.open(folder));
    }

    private void apply() {
        Path p = target();
        if (p == null) return;
        try {
            Files.createDirectories(p);
            if (!Files.isWritable(p)) {
                error = "Minecraft is not allowed to write to that folder.";
                return;
            }
        } catch (Exception e) {
            error = "Could not create that folder: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            return;
        }
        ModConfig cfg = Shutterbug.config;
        if (cfg != null) {
            boolean isDefault = p.equals(ScreenshotScanner.defaultScreenshotsDir());
            cfg.screenshotDirectory = isDefault ? null : p.toString();
            cfg.save();
        }
        onClose();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = GalleryCompat.key(event);
        if ((key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) && doneButton.active) {
            apply();
            return true;
        }
        return super.keyPressed(event);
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
        int cx = this.width / 2;
        int maxW = this.width - 20;
        GalleryCompat.centeredText(g, this.font, this.title.getString(), cx, 12, 0xFFFFFFFF, true);
        GalleryCompat.centeredText(g, this.font,
                Fmt.ellipsize(this.font, "Where new screenshots are saved and where the gallery looks for them.", maxW),
                cx, 28, 0xFFAAAAAA, false);
        GalleryCompat.centeredText(g, this.font,
                Fmt.ellipsize(this.font, "Leave it empty to use the game's own screenshots folder.", maxW),
                cx, 40, 0xFFAAAAAA, false);

        int y = boxY + 52;
        Path p = target();
        if (p != null) {
            GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, "Saving to: " + p, maxW),
                    cx, y, 0xFFDDDDDD, false);
        }
        y += 12;
        GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, statusText, maxW), cx, y, statusColor, false);
        y += 12;
        if (error != null) {
            GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, "§c" + error, maxW), cx, y, 0xFFFFFFFF, false);
            y += 12;
        }
        y += 6;
        GalleryCompat.centeredText(g, this.font,
                Fmt.ellipsize(this.font, "Screenshots you already took stay where they are.", maxW), cx, y, 0xFF808080, false);
        GalleryCompat.centeredText(g, this.font,
                Fmt.ellipsize(this.font, "Move them into the new folder to see them in the gallery.", maxW), cx, y + 10, 0xFF808080, false);
    }
}
