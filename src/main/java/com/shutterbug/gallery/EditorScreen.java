package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextInputManager;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.metadata.FileWrite;
import com.shutterbug.metadata.MetadataField;
import com.shutterbug.metadata.PngText;
import com.shutterbug.metadata.ScreenshotMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Screenshot editor: crop, and draw freehand lines, rectangles, ellipses, arrows and text in any colour.
 * Saves over the original or as a copy next to it; PNG metadata (coordinates, day, ...) is carried over.
 *
 * Opened from the viewer (Edit button / E), the gallery's right-click menu and the chat message's [Edit] link.
 * Mouse wheel zooms, right or middle drag pans, Ctrl+Z / Ctrl+Y undo and redo.
 */
public class EditorScreen extends Screen {
    /** Called on the main thread after a successful save. Returns the screen to show next (null = the parent). */
    public interface SaveHandler {
        Screen saved(Path file, boolean overwrote);
    }

    enum Tool {
        CROP("Crop", "C", InputConstants.KEY_C, null,
                "Drag to choose the area to keep, drag the handles to adjust it"),
        PEN("Draw", "P", InputConstants.KEY_P, Annotation.Kind.PEN, "Drag to draw freehand"),
        RECT("Square", "R", InputConstants.KEY_R, Annotation.Kind.RECT, "Drag to draw a rectangle, hold Shift for a square"),
        ELLIPSE("Circle", "O", InputConstants.KEY_O, Annotation.Kind.ELLIPSE, "Drag to draw an ellipse, hold Shift for a circle"),
        ARROW("Arrow", "A", InputConstants.KEY_A, Annotation.Kind.ARROW, "Drag from the tail to the tip, hold Shift to snap the angle"),
        TEXT("Text", "T", InputConstants.KEY_T, Annotation.Kind.TEXT,
                "Click to type, click a text to change it, drag it to move. Enter: new line, Esc: done"),
        BLUR("Blur", "B", InputConstants.KEY_B, Annotation.Kind.BLUR,
                "Drag over names, chat or coordinates to hide them (pixelates the area), hold Shift for a square");

        final String label;
        final String keyName;
        final int key;
        final Annotation.Kind kind;
        final String hint;

        Tool(String label, String keyName, int key, Annotation.Kind kind, String hint) {
            this.label = label;
            this.keyName = keyName;
            this.key = key;
            this.kind = kind;
            this.hint = hint;
        }
    }

    /**
     * One undoable change: a shape added (at the end of the list) and/or one taken out (a text that was changed or
     * emptied), or a crop change.
     */
    private record Step(Annotation added, Annotation removed, int removedIndex, int[] cropBefore, int[] cropAfter) {
        static Step shape(Annotation a) {
            return new Step(a, null, -1, null, null);
        }

        static Step crop(int[] before, int[] after) {
            return new Step(null, null, -1, before, after);
        }

        boolean isCrop() {
            return added == null && removed == null;
        }
    }

    private enum CropDrag { NONE, NEW, MOVE, N, S, E, W, NE, NW, SE, SW }

    private static final int TOP_H = 24;
    private static final int BOTTOM_H = 28;
    private static final int PAD = 6;
    private static final int MARGIN = 6;
    private static final int MIN_CROP = 8;
    private static final double MAX_SCREEN_PX_PER_IMAGE_PX = 32.0;
    private static final double ZOOM_STEP = 1.25;
    private static final AtomicInteger TEXTURE_COUNTER = new AtomicInteger();
    private static final String NAV_HINT = "Scroll: zoom, right-drag: pan";

    private final Screen parent;
    private final Path file;
    private final SaveHandler onSaved;

    // image
    private EditorCanvas canvas;
    private final ColorAdjust adjust = new ColorAdjust();
    private boolean adjustOpen;
    private boolean adjustPending;
    private long adjustAppliedAt;
    private Button adjustButton;
    private int adjustX0, adjustY0, adjustX1, adjustY1; // the panel, when open
    private Button presetButton;
    private DropdownMenu presetMenu; // the adjustment preset list, while open
    /** The panel's sliders: drawn after the picture (widgets are drawn first, the picture area would cover them). */
    private final List<net.minecraft.client.gui.components.AbstractWidget> adjustWidgets = new java.util.ArrayList<>();

    private void drawAdjustPanel(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (!adjustOpen || adjustWidgets.isEmpty()) return;
        GalleryCompat.nextLayer(g);
        GalleryCompat.fill(g, adjustX0, adjustY0, adjustX1, adjustY1, 0xD0000000);
        GalleryCompat.outline(g, adjustX0, adjustY0, adjustX1 - adjustX0, adjustY1 - adjustY0, 0xFF404040);
        for (net.minecraft.client.gui.components.AbstractWidget w : adjustWidgets) w.extractRenderState(g);
    }
    private NativeImage display;
    private GuiTexture texture;
    private Identifier textureId;
    private List<PngText.Chunk> originalText = List.of();
    private int imgW;
    private int imgH;
    private boolean loading = true;
    private String loadError;

    // edits
    private final List<Annotation> shapes = new ArrayList<>();
    private final Deque<Step> undo = new ArrayDeque<>();
    private final Deque<Step> redo = new ArrayDeque<>();
    private int cropX;
    private int cropY;
    private int cropW;
    private int cropH;
    private Annotation drawing;
    private boolean previewDirty;

    // text being typed (a copy; the shape it replaces, if any, is taken out of the list meanwhile)
    private Annotation textEdit;
    private Annotation textOriginal;
    private int textOriginalIndex = -1;
    private int caret;
    private boolean movingText;
    private float moveOffX;
    private float moveOffY;
    private long caretBlinkStart;

    // view
    private Tool tool = Tool.PEN;
    private double zoom = 1.0;
    private double panX;
    private double panY;

    // interaction
    private CropDrag cropDrag = CropDrag.NONE;
    private int[] cropAtPress;
    private double pressIX;
    private double pressIY;
    private boolean panning;
    private boolean shiftHeld;
    private ColorPicker picker;
    private boolean pickerOpen;

    // state
    private int color;
    private int strokeWidth;
    private int textSize;
    private int textStyle;
    private int blurSize;
    private boolean saving;
    private Screen saveDialog; // the "Replace the original?" dialog, kept up while it saves
    private boolean keepAlive; // set while one of our own dialogs is on top
    private boolean disposed;
    private boolean textInputOn; // see updateTextInput
    private String status;
    private long statusUntil;

    // widgets
    private final Map<Tool, Button> toolButtons = new EnumMap<>(Tool.class);
    private Button colorButton;
    private SettingsScreen.Slider widthSlider;
    private Button styleButton;
    private Button undoButton;
    private Button redoButton;
    private Button resetButton;
    private Button saveCopyButton;
    private Button overwriteButton;
    private int statusMinX;
    private int statusMaxX;

    public EditorScreen(Screen parent, Path file, SaveHandler onSaved) {
        super(Component.literal("Edit Screenshot"));
        this.parent = parent;
        this.file = file;
        this.onSaved = onSaved;
        ModConfig cfg = Shutterbug.config;
        this.color = cfg != null ? cfg.editorColor : 0xFF3B30;
        this.strokeWidth = cfg != null ? cfg.editorStrokeWidth : 6;
        this.textSize = cfg != null ? cfg.editorTextSize : 40;
        this.textStyle = cfg != null ? cfg.editorTextStyle : TextRaster.OUTLINE;
        this.blurSize = cfg != null ? cfg.editorBlurSize : 16;
        startLoad();
    }

    public static void open(Minecraft mc, Path file, Screen parent, SaveHandler onSaved) {
        GalleryCompat.setScreen(mc, new EditorScreen(parent, file, onSaved));
    }

    // ================================================================== loading / disposal

    private void startLoad() {
        final Minecraft mc = Minecraft.getInstance();
        SystemActions.async(() -> {
            int[] pixels = null;
            int w = 0;
            int h = 0;
            List<PngText.Chunk> text = List.of();
            NativeImage disp = null;
            String error = null;
            try {
                byte[] bytes = Files.readAllBytes(file);
                text = PngText.textChunks(bytes);
                try (NativeImage img = NativeImage.read(bytes)) {
                    w = img.getWidth();
                    h = img.getHeight();
                    pixels = img.getPixels();
                }
                disp = new NativeImage(w, h, false);
                GalleryCompat.writeArgb(disp, pixels, w, 0, 0, w, h);
            } catch (Throwable t) {
                error = "Could not load image";
                if (disp != null) disp.close();
                disp = null;
            }
            final int[] fp = pixels;
            final int fw = w;
            final int fh = h;
            final List<PngText.Chunk> ft = text;
            final NativeImage fd = disp;
            final String fe = error;
            mc.execute(() -> onLoaded(fp, fw, fh, ft, fd, fe));
        });
    }

    private void onLoaded(int[] pixels, int w, int h, List<PngText.Chunk> text, NativeImage disp, String error) {
        if (disposed) {
            if (disp != null) disp.close();
            return;
        }
        loading = false;
        if (error != null || disp == null) {
            loadError = error != null ? error : "Could not load image";
            return;
        }
        try {
            imgW = w;
            imgH = h;
            originalText = text;
            canvas = new EditorCanvas(pixels, w, h);
            canvas.flush((a, s, x0, y0, x1, y1) -> { }); // the display image already holds these pixels
            display = disp;
            textureId = GalleryCompat.id("editor/" + TEXTURE_COUNTER.incrementAndGet());
            texture = GalleryCompat.registerDynamicTexture(textureId, disp, !MetadataIndex.pixelShot(file));
            cropX = 0;
            cropY = 0;
            cropW = w;
            cropH = h;
        } catch (Throwable t) {
            loadError = "Could not open the editor for this image";
            canvas = null;
        }
        updateButtons();
    }

    /** Frees the texture and remembers the colour / size. Safe to call more than once. */
    private void dispose() {
        if (disposed) return;
        disposed = true;
        if (textureId != null) {
            GalleryCompat.releaseTexture(textureId); // also frees the NativeImage
            textureId = null;
            texture = null;
            display = null;
        }
        if (picker != null) {
            picker.close();
            picker = null;
        }
        ModConfig cfg = Shutterbug.config;
        if (cfg != null) {
            cfg.editorColor = color;
            cfg.editorStrokeWidth = strokeWidth;
            cfg.editorTextSize = textSize;
            cfg.editorTextStyle = textStyle;
            cfg.editorBlurSize = blurSize;
            cfg.save();
        }
    }

    /**
     * The game window only sends typed characters while text input is switched on, and the game only switches it
     * on for its own text boxes. The text tool and the hex field are drawn by the editor, so it does it itself.
     */
    private void updateTextInput() {
        boolean want = !disposed && (textEdit != null || pickerOpen && picker != null && picker.hexFocused());
        if (want == textInputOn || this.minecraft == null) return;
        textInputOn = want;
        TextInputManager input = this.minecraft.textInputManager();
        if (want) {
            input.startTextInput(this);
        } else {
            input.stopTextInput(this);
        }
    }

    @Override
    public void removed() {
        if (textInputOn) {
            // switched back on by the next frame if we come back from a dialog
            textInputOn = false;
            this.minecraft.textInputManager().stopTextInput(this);
        }
        if (!keepAlive) {
            dispose();
        }
        keepAlive = false;
        super.removed();
    }

    /** Opens one of our dialogs on top without throwing the editor's state away. */
    private void showDialog(Screen dialog) {
        keepAlive = true;
        GalleryCompat.setScreen(this.minecraft, dialog);
    }

    /** Where to go when leaving the editor without saving. */
    private Screen leaveTarget() {
        return parent != null ? parent : DialogScreen.toGame();
    }

    @Override
    public void onClose() {
        if (saving) return;
        if (pickerOpen) {
            closePicker();
            return;
        }
        if (!hasChanges()) {
            dispose();
            GalleryCompat.setScreen(this.minecraft, parent);
            return;
        }
        showDialog(DialogScreen.confirm(this, "Discard your changes?",
                List.of(file.getFileName().toString(), "Your edits have not been saved."), "Discard", input -> {
                    dispose();
                    return leaveTarget();
                }));
    }

    // ================================================================== widgets

    @Override
    protected void init() {
        toolButtons.clear();
        int y = 2;
        int x = PAD;
        boolean textTool = tool == Tool.TEXT;
        int styleW = textTool ? 74 : 0;
        int fixed = PAD * 2 + 20 /* close */ + 6 + 20 /* colour */ + 6 + 70 /* size slider (min) */ + 6
                + (textTool ? styleW + 4 : 0);
        int toolW = Math.max(26, Math.min(48, (this.width - fixed - 4 * 2) / Tool.values().length));
        for (Tool t : Tool.values()) {
            Button b = this.addRenderableWidget(Button.builder(Component.literal(t.label), btn -> selectTool(t))
                    .tooltip(Tips.of(t.label + " (" + t.keyName + ")"))
                    .bounds(x, y, toolW, 20).build());
            toolButtons.put(t, b);
            x += toolW + 2;
        }
        x += 4;
        colorButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> togglePicker())
                .tooltip(Tips.of("Colour: wheel, presets or hex code"))
                .bounds(x, y, 20, 20).build());
        x += 26;
        int closeX = this.width - PAD - 20;
        int sliderW = Math.max(50, Math.min(110, closeX - 6 - x - (textTool ? styleW + 4 : 0)));
        if (textTool) {
            int range = ModConfig.MAX_TEXT_SIZE - ModConfig.MIN_TEXT_SIZE;
            widthSlider = this.addRenderableWidget(new SettingsScreen.Slider(x, y, sliderW,
                    (textSize - ModConfig.MIN_TEXT_SIZE) / (double) range,
                    v -> "Text size: " + textSizeFor(v),
                    v -> textSize = textSizeFor(v), range));
            widthSlider.setTooltip(Tips.of("Letter size, in image pixels"));
            x += sliderW + 4;
            styleButton = this.addRenderableWidget(Button.builder(
                            Component.literal("Style: " + TextRaster.STYLE_NAMES[textStyle]), b -> cycleTextStyle())
                    .tooltip(Tips.of(
                            "Plain letters, letters with an outline, or letters on a background box"))
                    .bounds(x, y, styleW, 20).build());
        } else if (tool == Tool.BLUR) {
            int range = ModConfig.MAX_BLUR_SIZE - ModConfig.MIN_BLUR_SIZE;
            widthSlider = this.addRenderableWidget(new SettingsScreen.Slider(x, y, sliderW,
                    (blurSize - ModConfig.MIN_BLUR_SIZE) / (double) range,
                    v -> "Blur: " + blurSizeFor(v),
                    v -> blurSize = blurSizeFor(v), range));
            widthSlider.setTooltip(Tips.of(
                    "Size of the blocks, in image pixels. Bigger hides more"));
            styleButton = null;
        } else {
            int range = ModConfig.MAX_STROKE_WIDTH - ModConfig.MIN_STROKE_WIDTH;
            widthSlider = this.addRenderableWidget(new SettingsScreen.Slider(x, y, sliderW,
                    (strokeWidth - ModConfig.MIN_STROKE_WIDTH) / (double) range,
                    v -> "Size: " + widthFor(v),
                    v -> strokeWidth = widthFor(v), range));
            widthSlider.setTooltip(Tips.of("Line thickness, in image pixels"));
            styleButton = null;
        }
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> onClose())
                .tooltip(Tips.of("Close (Esc)"))
                .bounds(closeX, y, 20, 20).build());

        // bottom bar
        int by = this.height - BOTTOM_H + 4;
        int bx = PAD;
        undoButton = this.addRenderableWidget(Button.builder(Component.literal("Undo"), b -> undo())
                .tooltip(Tips.of("Undo (Ctrl+Z)"))
                .bounds(bx, by, 40, 20).build());
        bx += 43;
        redoButton = this.addRenderableWidget(Button.builder(Component.literal("Redo"), b -> redo())
                .tooltip(Tips.of("Redo (Ctrl+Y)"))
                .bounds(bx, by, 40, 20).build());
        bx += 43;
        resetButton = this.addRenderableWidget(Button.builder(Component.literal("Reset"), b -> confirmReset())
                .tooltip(Tips.of("Remove all edits and start over"))
                .bounds(bx, by, 44, 20).build());
        bx += 47;
        adjustButton = this.addRenderableWidget(Button.builder(Component.literal("Adjust"), b -> {
                    adjustOpen = !adjustOpen;
                    rebuildWidgets();
                })
                .tooltip(Tips.of("Brightness, contrast, saturation, warmth and vignette, and presets for them"))
                .bounds(bx, by, 50, 20).build());
        bx += 50;
        statusMinX = bx + 6;

        adjustWidgets.clear();
        presetMenu = null;
        presetButton = null;
        if (adjustOpen) {
            int pw = 170, rows = 7;
            adjustX0 = PAD;
            adjustX1 = PAD + pw + 8;
            adjustY1 = by - 6;
            adjustY0 = adjustY1 - rows * 22 - 8;
            int sy = adjustY0 + 4;
            // presets: a dropdown (built-in and your own), Save for your own, and delete for the one picked
            int delW = 20, saveW = 40;
            int dropW = pw - saveW - delW - 6;
            presetButton = this.addWidget(Button.builder(Component.literal(presetLabel()), b -> togglePresetMenu())
                    .tooltip(Tips.of(presetTooltip()))
                    .bounds(adjustX0 + 4, sy, dropW, 20).build());
            adjustWidgets.add(presetButton);
            adjustWidgets.add(this.addWidget(Button.builder(Component.literal("Save"), b -> savePreset())
                    .tooltip(Tips.of("Save these five sliders as a preset of your own, to use on other screenshots"))
                    .bounds(adjustX0 + 4 + dropW + 3, sy, saveW, 20).build()));
            ModConfig.AdjustPreset own = matchingOwnPreset();
            Button delete = this.addWidget(Button.builder(Component.literal("✕"), b -> deletePreset())
                    .tooltip(Tips.of(own != null ? "Delete your preset \"" + own.name + "\""
                            : "Delete one of your own presets: pick it first"))
                    .bounds(adjustX0 + 4 + pw - delW, sy, delW, 20).build());
            delete.active = own != null;
            adjustWidgets.add(delete);
            sy += 22;
            sy = adjustSlider(sy, "Brightness", -100, 100, () -> adjust.brightness, v -> adjust.brightness = v);
            sy = adjustSlider(sy, "Contrast", -100, 100, () -> adjust.contrast, v -> adjust.contrast = v);
            sy = adjustSlider(sy, "Saturation", -100, 100, () -> adjust.saturation, v -> adjust.saturation = v);
            sy = adjustSlider(sy, "Warmth", -100, 100, () -> adjust.warmth, v -> adjust.warmth = v);
            sy = adjustSlider(sy, "Vignette", 0, 100, () -> adjust.vignette, v -> adjust.vignette = v);
            adjustWidgets.add(this.addWidget(Button.builder(Component.literal("Reset Colors"), b -> {
                        adjust.reset();
                        adjustPending = true;
                        rebuildWidgets();
                    })
                    .bounds(adjustX0 + 4, sy, pw, 20).build()));
        }

        int saveW = 72;
        int rx = this.width - PAD - saveW;
        overwriteButton = this.addRenderableWidget(Button.builder(Component.literal("Save"), b -> saveOverwrite())
                .tooltip(Tips.of("Replace the original file with the edited image"))
                .bounds(rx, by, saveW, 20).build());
        // wide enough for its label with some room on both sides
        int copyW = Math.max(saveW, this.font.width("Save as Copy") + 20);
        rx -= 3 + copyW;
        saveCopyButton = this.addRenderableWidget(Button.builder(Component.literal("Save as Copy"), b -> startSave(false))
                .tooltip(Tips.of("Keep the original and save the edit next to it (Ctrl+S)"))
                .bounds(rx, by, copyW, 20).build());
        statusMaxX = rx - 6;

        if (pickerOpen && picker != null) {
            picker.layout(colorButton.getX(), TOP_H + 2, this.width, this.height);
        }
        clampPan();
        updateButtons();
    }

    private int adjustSlider(int y, String name, int min, int max, java.util.function.IntSupplier get,
                             java.util.function.IntConsumer set) {
        int range = max - min;
        SettingsScreen.Slider slider = this.addWidget(new SettingsScreen.Slider(adjustX0 + 4, y, 170,
                (get.getAsInt() - min) / (double) range,
                v -> name + ": " + signed(min + (int) Math.round(v * range), min < 0),
                v -> {
                    int value = min + (int) Math.round(v * range);
                    if (Math.abs(value) <= 2 && min < 0) value = 0; // easy to get back to zero
                    set.accept(value);
                    adjustPending = true;
                    updateButtons();
                    if (presetButton != null) presetButton.setMessage(Component.literal(presetLabel()));
                }, range / 5)); // 5 per notch (dragging snaps near zero, so 1 per notch would stick there)
        slider.setTooltip(Tips.of(name + ". Changes the photo under your drawings."));
        adjustWidgets.add(slider);
        return y + 22;
    }

    private static String presetValues(int brightness, int contrast, int saturation, int warmth, int vignette) {
        return "§7Brightness " + signed(brightness, true) + ", contrast " + signed(contrast, true)
                + ", saturation " + signed(saturation, true) + ", warmth " + signed(warmth, true)
                + ", vignette " + vignette;
    }

    // ------------------------------------------------------------------ adjustment presets

    private static List<ModConfig.AdjustPreset> ownPresets() {
        return Shutterbug.config != null ? Shutterbug.config.editorAdjustPresets : List.of();
    }

    /** The built-in preset the sliders are set to right now, or null. */
    private ColorAdjust.Preset matchingBuiltIn() {
        for (ColorAdjust.Preset p : ColorAdjust.Preset.values()) {
            if (adjust.matches(p.brightness, p.contrast, p.saturation, p.warmth, p.vignette)) return p;
        }
        return null;
    }

    /** Your own preset the sliders are set to right now, or null. */
    private ModConfig.AdjustPreset matchingOwnPreset() {
        for (ModConfig.AdjustPreset p : ownPresets()) {
            if (adjust.matches(p.brightness, p.contrast, p.saturation, p.warmth, p.vignette)) return p;
        }
        return null;
    }

    private String presetLabel() {
        ModConfig.AdjustPreset own = matchingOwnPreset();
        ColorAdjust.Preset builtIn = own == null ? matchingBuiltIn() : null;
        String name = own != null ? own.name : builtIn != null ? builtIn.label
                : adjust.isNeutral() ? "None" : "Custom";
        return "Preset: " + name + DropdownMenu.ARROW;
    }

    private String presetTooltip() {
        ModConfig.AdjustPreset own = matchingOwnPreset();
        ColorAdjust.Preset builtIn = own == null ? matchingBuiltIn() : null;
        String head = "Starting points for the sliders: each one sets all five.";
        if (own != null) return head + "\n" + own.name + " (yours)\n"
                + presetValues(own.brightness, own.contrast, own.saturation, own.warmth, own.vignette);
        if (builtIn != null) return head + "\n" + builtIn.label + ": " + builtIn.description + "\n"
                + presetValues(builtIn.brightness, builtIn.contrast, builtIn.saturation, builtIn.warmth, builtIn.vignette);
        return head;
    }

    private void togglePresetMenu() {
        if (presetMenu != null) {
            presetMenu = null;
            return;
        }
        List<DropdownMenu.Option> options = new ArrayList<>();
        List<Runnable> picks = new ArrayList<>();
        ColorAdjust.Preset builtInNow = matchingBuiltIn();
        ModConfig.AdjustPreset ownNow = matchingOwnPreset();
        int selected = -1;
        for (ColorAdjust.Preset p : ColorAdjust.Preset.values()) {
            if (p == builtInNow && ownNow == null) selected = options.size();
            options.add(new DropdownMenu.Option(p.label, null, 0));
            picks.add(() -> adjust.set(p));
        }
        for (ModConfig.AdjustPreset p : ownPresets()) {
            if (p == ownNow) selected = options.size();
            options.add(new DropdownMenu.Option(p.name, "yours", 0, 0xFFFFD040));
            picks.add(() -> adjust.set(p.brightness, p.contrast, p.saturation, p.warmth, p.vignette));
        }
        presetMenu = new DropdownMenu(presetButton, options, selected, i -> {
            presetMenu = null;
            picks.get(i).run();
            adjustPending = true;
            rebuildWidgets();
        });
        presetMenu.layout(this.font, this.width, TOP_H, this.height - 4);
    }

    private void savePreset() {
        presetMenu = null;
        ModConfig.AdjustPreset own = matchingOwnPreset();
        showDialog(DialogScreen.prompt(this, "Save Adjustment Preset", own != null ? own.name : "", "Save",
                name -> {
                    String n = name.trim();
                    if (n.isEmpty()) return "Type a name";
                    if (n.length() > 32) return "At most 32 letters";
                    for (ColorAdjust.Preset p : ColorAdjust.Preset.values()) {
                        if (p.label.equalsIgnoreCase(n)) return "That's the name of a built-in preset";
                    }
                    return null;
                },
                name -> {
                    if (Shutterbug.config == null) return null;
                    String n = name.trim();
                    List<ModConfig.AdjustPreset> list = Shutterbug.config.editorAdjustPresets;
                    list.removeIf(p -> p.name.equalsIgnoreCase(n)); // the same name replaces it
                    ModConfig.AdjustPreset p = new ModConfig.AdjustPreset();
                    p.name = n;
                    p.brightness = adjust.brightness;
                    p.contrast = adjust.contrast;
                    p.saturation = adjust.saturation;
                    p.warmth = adjust.warmth;
                    p.vignette = adjust.vignette;
                    list.add(p);
                    Shutterbug.config.save();
                    return null; // back to the editor
                }));
    }

    private void deletePreset() {
        presetMenu = null;
        ModConfig.AdjustPreset own = matchingOwnPreset();
        if (own == null || Shutterbug.config == null) return;
        Shutterbug.config.editorAdjustPresets.remove(own);
        Shutterbug.config.save();
        rebuildWidgets();
    }

    private static String signed(int v, boolean showPlus) {
        return showPlus && v > 0 ? "+" + v : String.valueOf(v);
    }

    private static int widthFor(double v) {
        int range = ModConfig.MAX_STROKE_WIDTH - ModConfig.MIN_STROKE_WIDTH;
        return ModConfig.MIN_STROKE_WIDTH + (int) Math.round(v * range);
    }

    private static int blurSizeFor(double v) {
        int range = ModConfig.MAX_BLUR_SIZE - ModConfig.MIN_BLUR_SIZE;
        return ModConfig.MIN_BLUR_SIZE + (int) Math.round(v * range);
    }

    private static int textSizeFor(double v) {
        int range = ModConfig.MAX_TEXT_SIZE - ModConfig.MIN_TEXT_SIZE;
        return ModConfig.MIN_TEXT_SIZE + (int) Math.round(v * range);
    }

    private void cycleTextStyle() {
        textStyle = (textStyle + 1) % TextRaster.STYLE_NAMES.length;
        if (styleButton != null) {
            styleButton.setMessage(Component.literal("Style: " + TextRaster.STYLE_NAMES[textStyle]));
        }
    }

    private boolean ready() {
        return canvas != null && !saving;
    }

    private boolean cropIsFull() {
        return cropX == 0 && cropY == 0 && cropW == imgW && cropH == imgH;
    }

    private boolean hasChanges() {
        return canvas != null && (!shapes.isEmpty() || !cropIsFull() || (textEdit != null && textEdit.isVisible())
                || textOriginal != null || !adjust.isNeutral());
    }

    private void updateButtons() {
        if (undoButton == null) return;
        boolean ready = ready();
        for (Button b : toolButtons.values()) b.active = ready;
        widthSlider.active = ready;
        if (styleButton != null) styleButton.active = ready;
        colorButton.active = !saving;
        undoButton.active = ready && (!undo.isEmpty() || textEdit != null) && drawing == null;
        redoButton.active = ready && !redo.isEmpty() && drawing == null;
        resetButton.active = ready && hasChanges();
        saveCopyButton.active = ready && hasChanges();
        overwriteButton.active = ready && hasChanges();
    }

    private void setStatus(String message, boolean error) {
        status = (error ? "§c" : "§a") + message;
        statusUntil = System.currentTimeMillis() + 4000;
    }

    // ================================================================== tools, colour, history

    private void selectTool(Tool t) {
        if (t == tool) return;
        cancelDrawing();
        boolean regionChanges = (tool == Tool.CROP) != (t == Tool.CROP);
        boolean toolbarChanges = (tool == Tool.TEXT) != (t == Tool.TEXT) || (tool == Tool.BLUR) != (t == Tool.BLUR);
        tool = t;
        if (regionChanges) {
            zoom = 1.0;
            panX = 0;
            panY = 0;
        }
        if (t == Tool.TEXT) TextRaster.warmUp();
        if (toolbarChanges) rebuildWidgets(); // the size slider changes meaning, the style button comes or goes
    }

    private void togglePicker() {
        if (pickerOpen) {
            closePicker();
            return;
        }
        ModConfig cfg = Shutterbug.config;
        List<Integer> recent = cfg != null ? cfg.editorRecentColors : new ArrayList<>();
        if (picker == null) {
            picker = new ColorPicker(color, recent, c -> color = c);
        } else {
            picker.setColor(color, false);
        }
        pickerOpen = true;
        picker.layout(colorButton.getX(), TOP_H + 2, this.width, this.height);
    }

    private void closePicker() {
        pickerOpen = false;
    }

    private void rememberColor(int rgb) {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null) return;
        for (int preset : ColorPicker.PRESETS) {
            if (preset == rgb) return; // presets are always there anyway
        }
        cfg.editorRecentColors.remove(Integer.valueOf(rgb));
        cfg.editorRecentColors.add(0, rgb);
        while (cfg.editorRecentColors.size() > ModConfig.MAX_RECENT_COLORS) {
            cfg.editorRecentColors.remove(cfg.editorRecentColors.size() - 1);
        }
    }

    private void cancelDrawing() {
        commitText();
        if (drawing != null) {
            drawing = null;
            if (canvas != null) canvas.preview(null);
        }
        if (cropDrag != CropDrag.NONE) {
            applyCrop(cropAtPress);
            cropDrag = CropDrag.NONE;
        }
        updateButtons();
    }

    private void undo() {
        if (!ready() || drawing != null || cropDrag != CropDrag.NONE) return;
        if (textEdit != null) {
            // undo while typing throws the typing away
            cancelText();
            return;
        }
        Step s = undo.pollLast();
        if (s == null) return;
        if (s.isCrop()) {
            applyCrop(s.cropBefore());
        } else {
            if (s.added() != null) shapes.remove(shapes.size() - 1);
            if (s.removed() != null) shapes.add(s.removedIndex(), s.removed());
            canvas.rebuild(shapes);
        }
        redo.addLast(s);
        updateButtons();
    }

    private void redo() {
        if (!ready() || drawing != null || cropDrag != CropDrag.NONE || textEdit != null) return;
        Step s = redo.pollLast();
        if (s == null) return;
        if (s.isCrop()) {
            applyCrop(s.cropAfter());
        } else if (s.removed() == null) {
            shapes.add(s.added());
            canvas.commit(s.added());
        } else {
            shapes.remove(s.removedIndex());
            if (s.added() != null) shapes.add(s.added());
            canvas.rebuild(shapes);
        }
        undo.addLast(s);
        updateButtons();
    }

    // ================================================================== text

    /** A new, empty text box with its top-left corner at the given image point. */
    private void startText(float ix, float iy) {
        Annotation a = new Annotation(Annotation.Kind.TEXT, color, strokeWidth, ix, iy);
        a.fontSize = textSize;
        a.textStyle = textStyle;
        textEdit = a;
        textOriginal = null;
        textOriginalIndex = -1;
        caret = 0;
        caretBlinkStart = System.currentTimeMillis();
        previewDirty = true;
        updateButtons();
    }

    /** Takes a finished text out of the picture and lets the player change it. */
    private void editText(int index) {
        Annotation original = shapes.remove(index);
        canvas.rebuild(shapes);
        textOriginal = original;
        textOriginalIndex = index;
        textEdit = original.copyText();
        caret = textEdit.text.length();
        caretBlinkStart = System.currentTimeMillis();
        // the toolbar shows this text's colour, size and style
        color = original.rgb;
        boolean toolbar = textSize != Math.round(original.fontSize) || textStyle != original.textStyle;
        textSize = Math.round(original.fontSize);
        textStyle = original.textStyle;
        if (picker != null) picker.setColor(color, false);
        if (toolbar) rebuildWidgets();
        previewDirty = true;
        updateButtons();
    }

    /** The topmost finished text under an image point, or -1. */
    private int textAt(float ix, float iy) {
        for (int i = shapes.size() - 1; i >= 0; i--) {
            Annotation a = shapes.get(i);
            if (a.kind == Annotation.Kind.TEXT && a.textContains(ix, iy)) return i;
        }
        return -1;
    }

    /** Finishes the text being typed: keeps it, or removes it if it was emptied. */
    private void commitText() {
        if (textEdit == null) return;
        Annotation t = textEdit;
        Annotation original = textOriginal;
        int index = textOriginalIndex;
        textEdit = null;
        textOriginal = null;
        textOriginalIndex = -1;
        movingText = false;
        canvas.preview(null);
        if (original != null && t.sameText(original)) {
            // nothing changed: put the original back where it was
            shapes.add(index, original);
            canvas.rebuild(shapes);
        } else if (t.isVisible()) {
            shapes.add(t);
            canvas.commit(t);
            undo.addLast(new Step(t, original, index, null, null));
            redo.clear();
            rememberColor(t.rgb);
        } else if (original != null) {
            // an existing text was emptied: that deletes it
            undo.addLast(new Step(null, original, index, null, null));
            redo.clear();
        }
        updateButtons();
    }

    /** Throws the typing away; a text that was being changed goes back as it was. */
    private void cancelText() {
        if (textEdit == null) return;
        textEdit = null;
        movingText = false;
        canvas.preview(null);
        if (textOriginal != null) {
            shapes.add(textOriginalIndex, textOriginal);
            canvas.rebuild(shapes);
        }
        textOriginal = null;
        textOriginalIndex = -1;
        updateButtons();
    }

    private void insertText(String s) {
        if (textEdit == null || s.isEmpty()) return;
        String t = textEdit.text;
        textEdit.text = t.substring(0, caret) + s + t.substring(caret);
        caret += s.length();
        textChanged();
    }

    private void textChanged() {
        caretBlinkStart = System.currentTimeMillis();
        previewDirty = true;
        updateButtons();
    }

    /** Keys while typing. Returns true if the key was used. */
    private boolean textKey(int key, boolean ctrl, boolean shift) {
        String t = textEdit.text;
        switch (key) {
            case InputConstants.KEY_ESCAPE -> commitText();
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                if (ctrl) commitText();
                else insertText("\n");
            }
            case InputConstants.KEY_BACKSPACE -> {
                if (caret > 0) {
                    int from = ctrl ? wordStart(t, caret) : t.offsetByCodePoints(caret, -1);
                    textEdit.text = t.substring(0, from) + t.substring(caret);
                    caret = from;
                    textChanged();
                }
            }
            case InputConstants.KEY_DELETE -> {
                if (caret < t.length()) {
                    int to = t.offsetByCodePoints(caret, 1);
                    textEdit.text = t.substring(0, caret) + t.substring(to);
                    textChanged();
                }
            }
            case InputConstants.KEY_LEFT -> {
                if (caret > 0) caret = t.offsetByCodePoints(caret, -1);
                caretBlinkStart = System.currentTimeMillis();
            }
            case InputConstants.KEY_RIGHT -> {
                if (caret < t.length()) caret = t.offsetByCodePoints(caret, 1);
                caretBlinkStart = System.currentTimeMillis();
            }
            case InputConstants.KEY_HOME -> {
                caret = t.lastIndexOf('\n', caret - 1) + 1;
                caretBlinkStart = System.currentTimeMillis();
            }
            case InputConstants.KEY_END -> {
                int end = t.indexOf('\n', caret);
                caret = end < 0 ? t.length() : end;
                caretBlinkStart = System.currentTimeMillis();
            }
            case InputConstants.KEY_UP, InputConstants.KEY_DOWN -> {
                caret = verticalMove(t, caret, key == InputConstants.KEY_UP);
                caretBlinkStart = System.currentTimeMillis();
            }
            case InputConstants.KEY_V -> {
                if (!ctrl) return isEditorShortcut(key);
                String clip = GalleryCompat.clipboard(this.minecraft);
                if (clip != null) {
                    insertText(clip.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ')
                            .codePoints().filter(c -> c == '\n' || c >= 32 && c != 127)
                            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                            .toString());
                }
            }
            case InputConstants.KEY_Z -> {
                if (!ctrl) return isEditorShortcut(key);
                cancelText();
            }
            case InputConstants.KEY_S -> {
                if (!ctrl) return isEditorShortcut(key);
                startSave(false);
            }
            default -> {
                // letters arrive through charTyped; just keep them from switching tools or zooming
                return isEditorShortcut(key) || ctrl;
            }
        }
        return true;
    }

    private boolean isEditorShortcut(int key) {
        for (Tool t : Tool.values()) {
            if (t.key == key) return true;
        }
        return switch (key) {
            case InputConstants.KEY_F, InputConstants.KEY_0, InputConstants.KEY_EQUALS, InputConstants.KEY_ADD,
                 InputConstants.KEY_MINUS, GalleryCompat.KEY_NUMPAD_SUBTRACT -> true;
            default -> false;
        };
    }

    private static int wordStart(String t, int from) {
        int i = from;
        while (i > 0 && Character.isWhitespace(t.charAt(i - 1)) && t.charAt(i - 1) != '\n') i--;
        while (i > 0 && !Character.isWhitespace(t.charAt(i - 1))) i--;
        return i == from ? from - 1 : i;
    }

    /** Same column (in characters) on the line above or below. */
    private static int verticalMove(String t, int caret, boolean up) {
        int lineStart = t.lastIndexOf('\n', caret - 1) + 1;
        int column = caret - lineStart;
        if (up) {
            if (lineStart == 0) return 0;
            int prevStart = t.lastIndexOf('\n', lineStart - 2) + 1;
            return Math.min(prevStart + column, lineStart - 1);
        }
        int next = t.indexOf('\n', caret);
        if (next < 0) return t.length();
        int nextEnd = t.indexOf('\n', next + 1);
        if (nextEnd < 0) nextEnd = t.length();
        return Math.min(next + 1 + column, nextEnd);
    }

    private void confirmReset() {
        if (!ready() || !hasChanges()) return;
        showDialog(DialogScreen.confirm(this, "Start over?",
                List.of("All crops and drawings will be removed."), "Reset", input -> {
                    textEdit = null;
                    textOriginal = null;
                    textOriginalIndex = -1;
                    movingText = false;
                    shapes.clear();
                    undo.clear();
                    redo.clear();
                    applyCrop(new int[]{0, 0, imgW, imgH});
                    adjust.reset();
                    canvas.adjust(adjust, shapes);
                    updateButtons();
                    return this;
                }));
    }

    private int[] cropRect() {
        return new int[]{cropX, cropY, cropW, cropH};
    }

    private void applyCrop(int[] c) {
        if (c == null) return;
        boolean changed = c[0] != cropX || c[1] != cropY || c[2] != cropW || c[3] != cropH;
        cropX = c[0];
        cropY = c[1];
        cropW = c[2];
        cropH = c[3];
        if (changed && tool != Tool.CROP) {
            zoom = 1.0; // the visible area changed
            panX = 0;
            panY = 0;
        }
    }

    // ================================================================== saving

    private void saveOverwrite() {
        if (!ready() || !hasChanges()) return;
        DialogScreen[] dialog = new DialogScreen[1];
        dialog[0] = DialogScreen.confirm(this, "Replace the original?",
                List.of(file.getFileName().toString(), "The original image will be overwritten.", "This cannot be undone."),
                "Replace", input -> {
                    startSave(true);
                    if (!saving) return this;
                    // stay on the dialog until the file is written, then go straight to the result
                    saveDialog = dialog[0];
                    return dialog[0];
                });
        showDialog(dialog[0]);
    }

    private Path copyTarget() {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : ".png";
        Path candidate = file.resolveSibling(base + "_edited" + ext);
        for (int i = 2; Files.exists(candidate); i++) {
            candidate = file.resolveSibling(base + "_edited_" + i + ext);
        }
        return candidate;
    }

    private void startSave(boolean overwrite) {
        if (!ready() || !hasChanges()) return;
        cancelDrawing();
        saving = true;
        closePicker();
        status = "§eSaving...";
        statusUntil = Long.MAX_VALUE;
        updateButtons();

        final int[] pixels = canvas.committed();
        final EditorCanvas source = canvas;
        final int stride = imgW;
        final int cx = cropX, cy = cropY, cw = cropW, ch = cropH;
        final List<PngText.Chunk> text = originalText;
        final Path target = overwrite ? file : copyTarget();
        // the "Edited" date follows the global metadata settings (date & time on/off, timezone on/off)
        ModConfig cfg = Shutterbug.config;
        final String editedStamp = cfg == null ? ScreenshotMetadata.now(true)
                : cfg.metadataEnabled && cfg.globalField(MetadataField.CREATION_TIME)
                ? ScreenshotMetadata.now(cfg.globalField(MetadataField.TIMEZONE)) : null;
        final Minecraft mc = this.minecraft;
        SystemActions.async(() -> {
            String error = null;
            try {
                int[] out = new int[cw * ch];
                for (int row = 0; row < ch; row++) {
                    System.arraycopy(pixels, (cy + row) * stride + cx, out, row * cw, cw);
                }
                boolean png = SystemActions.isPng(target);
                boolean alpha = png && source.hasAlpha();
                BufferedImage image = new BufferedImage(cw, ch, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                image.setRGB(0, 0, cw, ch, out, 0, cw);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(cw * ch);
                if (!ImageIO.write(image, png ? "png" : "jpg", bytes)) {
                    throw new IOException("no image writer");
                }
                byte[] data = bytes.toByteArray();
                if (png) {
                    // keep the original's metadata and note that the image was edited
                    List<PngText.Chunk> chunks = new ArrayList<>();
                    for (PngText.Chunk c : text) {
                        if (!c.keyword().equals(ScreenshotMetadata.EDITED)) chunks.add(c);
                    }
                    if (editedStamp != null) chunks.add(PngText.textChunk(ScreenshotMetadata.EDITED, editedStamp));
                    data = PngText.withText(data, chunks);
                }
                FileWrite.replace(target, data);
            } catch (Throwable t) {
                error = "Save failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
            final String err = error;
            mc.execute(() -> onSaveDone(target, overwrite, err));
        });
    }

    private void onSaveDone(Path target, boolean overwrite, String error) {
        saving = false;
        Screen current = GalleryCompat.currentScreen(this.minecraft);
        boolean onDialog = saveDialog != null && current == saveDialog;
        saveDialog = null;
        if (error != null) {
            setStatus(error, true);
            updateButtons();
            if (onDialog && !disposed) GalleryCompat.setScreen(this.minecraft, this);
            return;
        }
        boolean wasShowing = !disposed && (current == this || onDialog);
        dispose();
        Screen next = onSaved != null ? onSaved.saved(target, overwrite) : null;
        if (wasShowing) {
            GalleryCompat.setScreen(this.minecraft, next != null ? next : parent);
        }
    }

    // ================================================================== view transform

    private int viewTop() {
        return TOP_H;
    }

    private int viewBottom() {
        return this.height - BOTTOM_H;
    }

    private boolean inViewport(double my) {
        return my >= viewTop() && my < viewBottom();
    }

    /** The part of the image on screen: everything while cropping, otherwise just the crop. */
    private int regionX() { return tool == Tool.CROP ? 0 : cropX; }
    private int regionY() { return tool == Tool.CROP ? 0 : cropY; }
    private int regionW() { return tool == Tool.CROP ? imgW : cropW; }
    private int regionH() { return tool == Tool.CROP ? imgH : cropH; }

    private double fitScale() {
        double availW = Math.max(16, this.width - MARGIN * 2);
        double availH = Math.max(16, viewBottom() - viewTop() - MARGIN * 2);
        return Math.min(availW / Math.max(1, regionW()), availH / Math.max(1, regionH()));
    }

    private double scale() {
        return fitScale() * zoom;
    }

    private double maxZoom() {
        double screenPx = fitScale() * GalleryCompat.guiScale(this.minecraft);
        return Math.max(1.0, MAX_SCREEN_PX_PER_IMAGE_PX / screenPx);
    }

    private double centerX() {
        return this.width / 2.0;
    }

    private double centerY() {
        return (viewTop() + viewBottom()) / 2.0;
    }

    private double originX() {
        return centerX() + panX - regionW() * scale() / 2.0;
    }

    private double originY() {
        return centerY() + panY - regionH() * scale() / 2.0;
    }

    private double toImageX(double sx) { return regionX() + (sx - originX()) / scale(); }
    private double toImageY(double sy) { return regionY() + (sy - originY()) / scale(); }
    private int toScreenX(double ix) { return (int) Math.round(originX() + (ix - regionX()) * scale()); }
    private int toScreenY(double iy) { return (int) Math.round(originY() + (iy - regionY()) * scale()); }

    private void clampPan() {
        if (canvas == null || zoom <= 1.0001) {
            panX = 0;
            panY = 0;
            zoom = Math.max(1.0, zoom);
            return;
        }
        double s = scale();
        double overflowX = Math.max(0, (regionW() * s - this.width) / 2.0 + MARGIN);
        double overflowY = Math.max(0, (regionH() * s - (viewBottom() - viewTop())) / 2.0 + MARGIN);
        panX = Math.max(-overflowX, Math.min(overflowX, panX));
        panY = Math.max(-overflowY, Math.min(overflowY, panY));
    }

    private void zoomAt(double factor, double mx, double my) {
        if (canvas == null) return;
        double old = scale();
        double newZoom = Math.max(1.0, Math.min(maxZoom(), zoom * factor));
        double ratio = fitScale() * newZoom / old;
        double rx = mx - centerX();
        double ry = my - centerY();
        panX = rx - (rx - panX) * ratio;
        panY = ry - (ry - panY) * ratio;
        zoom = newZoom;
        clampPan();
    }

    // ================================================================== rendering

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        updateTextInput();
        super.extractRenderState(g);

        if (canvas != null && texture != null) {
            if (textEdit != null && (textEdit.rgb != color || textEdit.fontSize != textSize || textEdit.textStyle != textStyle)) {
                // colour, size and style apply to the text being typed straight away
                textEdit.rgb = color;
                textEdit.fontSize = textSize;
                textEdit.textStyle = textStyle;
                previewDirty = true;
            }
            if (adjustPending && System.currentTimeMillis() - adjustAppliedAt > 60) {
                adjustPending = false;
                adjustAppliedAt = System.currentTimeMillis();
                canvas.adjust(adjust, shapes);
                previewDirty = true;
            }
            if (previewDirty) {
                previewDirty = false;
                canvas.preview(drawing != null ? drawing : textEdit);
            }
            if (canvas.flush((argb, s, x0, y0, x1, y1) -> GalleryCompat.writeArgb(display, argb, s, x0, y0, x1, y1))) {
                GalleryCompat.upload(texture);
            }
        }

        int top = viewTop();
        int bottom = viewBottom();
        GalleryCompat.fill(g, 0, top, this.width, bottom, 0xFF0B0B0B);
        GalleryCompat.fill(g, 0, top - 1, this.width, top, 0xFF000000);
        GalleryCompat.fill(g, 0, bottom, this.width, bottom + 1, 0xFF000000);

        if (canvas == null || textureId == null) {
            String msg = loadError != null ? loadError : loading ? "Loading..." : "";
            GalleryCompat.centeredText(g, this.font, msg, this.width / 2, (top + bottom) / 2 - 4,
                    loadError != null ? 0xFFFF6666 : 0xFFFFFFFF, true);
        } else {
            drawImage(g, top, bottom);
            String hint = tool.hint + "  -  " + NAV_HINT;
            GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, hint, this.width - PAD * 2 - 44),
                    PAD, bottom - 11, 0xFFCCCCCC, true);
            String z = Math.round(scale() * GalleryCompat.guiScale(this.minecraft) * 100) + "%";
            GalleryCompat.text(g, this.font, z, this.width - PAD - this.font.width(z), bottom - 11, 0xFFAAAAAA, true);
        }

        drawBottomStatus(g);
        drawToolbarDecorations(g);
        drawAdjustPanel(g, mouseX, mouseY, delta);
        if (presetMenu != null && adjustOpen) {
            GalleryCompat.nextLayer(g);
            presetMenu.render(g, this.font, mouseX, mouseY);
        }

        if (pickerOpen && picker != null) {
            GalleryCompat.nextLayer(g);
            picker.render(g, this.font);
        }
    }

    private void drawImage(GuiGraphicsExtractor g, int top, int bottom) {
        int ix0 = toScreenX(0);
        int iy0 = toScreenY(0);
        int ix1 = toScreenX(imgW);
        int iy1 = toScreenY(imgH);

        if (tool == Tool.CROP) {
            GalleryCompat.enableScissor(g, 0, top, this.width, bottom);
            GalleryCompat.blit(g, textureId, ix0, iy0, Math.max(1, ix1 - ix0), Math.max(1, iy1 - iy0), imgW, imgH);
            drawCropOverlay(g, top, bottom);
            GalleryCompat.disableScissor(g);
            return;
        }
        // only the cropped part is visible
        int sx0 = Math.max(0, toScreenX(cropX));
        int sy0 = Math.max(top, toScreenY(cropY));
        int sx1 = Math.min(this.width, toScreenX(cropX + cropW));
        int sy1 = Math.min(bottom, toScreenY(cropY + cropH));
        if (sx1 <= sx0 || sy1 <= sy0) return;
        GalleryCompat.enableScissor(g, sx0, sy0, sx1, sy1);
        GalleryCompat.blit(g, textureId, ix0, iy0, Math.max(1, ix1 - ix0), Math.max(1, iy1 - iy0), imgW, imgH);
        GalleryCompat.disableScissor(g);
        drawTextEditing(g, top, bottom);
    }

    /** Frame and blinking caret around the text being typed. */
    private void drawTextEditing(GuiGraphicsExtractor g, int top, int bottom) {
        if (textEdit == null) return;
        GalleryCompat.enableScissor(g, 0, top, this.width, bottom);
        float[] b = textEdit.textBounds();
        int x0 = toScreenX(b[0]) - 2;
        int y0 = toScreenY(b[1]) - 2;
        int x1 = toScreenX(b[0] + b[2]) + 2;
        int y1 = toScreenY(b[1] + b[3]) + 2;
        GalleryCompat.outline(g, x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2, 0x90000000);
        GalleryCompat.outline(g, x0, y0, x1 - x0, y1 - y0, 0xD0FFFFFF);
        if ((System.currentTimeMillis() - caretBlinkStart) % 1000 < 550) {
            float[] c = textEdit.caretAt(caret);
            int cx = toScreenX(c[0]);
            int cy0 = toScreenY(c[1]);
            int cy1 = Math.max(cy0 + 4, toScreenY(c[1] + c[2]));
            GalleryCompat.fill(g, cx - 1, cy0, cx + 2, cy1, 0xFF000000);
            GalleryCompat.fill(g, cx, cy0, cx + 1, cy1, 0xFFFFFFFF);
        }
        GalleryCompat.disableScissor(g);
        if (textEdit.isVisible() && textEdit.textFailed()) {
            setStatus("Text could not be drawn on this system", true);
        }
    }

    private void drawCropOverlay(GuiGraphicsExtractor g, int top, int bottom) {
        int x0 = toScreenX(cropX);
        int y0 = toScreenY(cropY);
        int x1 = toScreenX(cropX + cropW);
        int y1 = toScreenY(cropY + cropH);
        int shade = 0xA0000000;
        fillClamped(g, 0, top, this.width, y0, shade, top, bottom);
        fillClamped(g, 0, y1, this.width, bottom, shade, top, bottom);
        fillClamped(g, 0, y0, x0, y1, shade, top, bottom);
        fillClamped(g, x1, y0, this.width, y1, shade, top, bottom);

        // rule of thirds
        int w = x1 - x0;
        int h = y1 - y0;
        for (int i = 1; i <= 2; i++) {
            int lx = x0 + w * i / 3;
            int ly = y0 + h * i / 3;
            fillClamped(g, lx, y0, lx + 1, y1, 0x60FFFFFF, top, bottom);
            fillClamped(g, x0, ly, x1, ly + 1, 0x60FFFFFF, top, bottom);
        }
        GalleryCompat.outline(g, x0 - 1, y0 - 1, w + 2, h + 2, 0xFFFFFFFF);

        int[][] handles = {{x0, y0}, {x1, y0}, {x0, y1}, {x1, y1},
                {(x0 + x1) / 2, y0}, {(x0 + x1) / 2, y1}, {x0, (y0 + y1) / 2}, {x1, (y0 + y1) / 2}};
        for (int[] hp : handles) {
            GalleryCompat.fill(g, hp[0] - 3, hp[1] - 3, hp[0] + 3, hp[1] + 3, 0xFF000000);
            GalleryCompat.fill(g, hp[0] - 2, hp[1] - 2, hp[0] + 2, hp[1] + 2, 0xFFFFFFFF);
        }

        String size = cropW + " x " + cropH;
        int tw = this.font.width(size) + 6;
        int lx = Math.max(2, Math.min(x0 + 4, this.width - tw - 2));
        int ly = Math.max(top + 2, y0 + 4);
        GalleryCompat.fill(g, lx, ly, lx + tw, ly + 11, 0xC0000000);
        GalleryCompat.text(g, this.font, size, lx + 3, ly + 2, 0xFFFFFFFF, false);
    }

    /** fill() swaps reversed corners, which would paint the wrong area, so empty rectangles are skipped. */
    private static void fillClamped(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color, int top, int bottom) {
        y0 = Math.max(top, y0);
        y1 = Math.min(bottom, y1);
        if (x1 > x0 && y1 > y0) GalleryCompat.fill(g, x0, y0, x1, y1, color);
    }

    private void drawBottomStatus(GuiGraphicsExtractor g) {
        String text;
        if (status != null && System.currentTimeMillis() < statusUntil) {
            text = status;
        } else {
            status = null;
            text = file.getFileName().toString();
            if (canvas != null) {
                text += "  (" + (cropIsFull() ? imgW + " x " + imgH : "cropped to " + cropW + " x " + cropH) + ")";
            }
        }
        int y = this.height - BOTTOM_H + 10;
        int maxW = Math.max(0, statusMaxX - statusMinX);
        String shown = Fmt.ellipsize(this.font, text, maxW);
        int x = statusMinX + Math.max(0, (maxW - this.font.width(shown)) / 2);
        GalleryCompat.text(g, this.font, shown, x, y, 0xFFCCCCCC, true);
    }

    private void drawToolbarDecorations(GuiGraphicsExtractor g) {
        Button active = toolButtons.get(tool);
        if (active != null) {
            GalleryCompat.outline(g, active.getX() - 1, active.getY() - 1, active.getWidth() + 2, active.getHeight() + 2, 0xFFFFD040);
            GalleryCompat.fill(g, active.getX() + 2, active.getY() + active.getHeight() - 3,
                    active.getX() + active.getWidth() - 2, active.getY() + active.getHeight() - 1, 0xFFFFD040);
        }
        if (colorButton != null) {
            int x = colorButton.getX();
            int y = colorButton.getY();
            GalleryCompat.fill(g, x + 4, y + 4, x + 16, y + 16, 0xFF000000 | color);
            GalleryCompat.outline(g, x + 3, y + 3, 14, 14, pickerOpen ? 0xFFFFFFFF : 0xFF000000);
        }
    }

    // ================================================================== mouse

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = GalleryCompat.mouseX(event);
        double my = GalleryCompat.mouseY(event);

        if (presetMenu != null) {
            if (presetButton != null && presetButton.isMouseOver(mx, my)) {
                presetMenu = null; // its own button closes it
                return true;
            }
            if (GalleryCompat.isLeftClick(event) && presetMenu.click(mx, my)) return true;
            presetMenu = null; // a click anywhere else closes it
            return true;
        }
        if (pickerOpen && picker != null) {
            if (colorButton.isMouseOver(mx, my)) {
                return super.mouseClicked(event, doubleClick); // toggles it closed
            }
            if (GalleryCompat.isLeftClick(event) && picker.mouseClicked(mx, my)) {
                return true;
            }
            if (picker.contains(mx, my)) {
                return true;
            }
            closePicker();
            return true;
        }

        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (adjustOpen && mx >= adjustX0 && mx < adjustX1 && my >= adjustY0 && my < adjustY1) {
            return true;
        }
        if (!inViewport(my) || !ready()) {
            return false;
        }
        if (GalleryCompat.isRightClick(event) || GalleryCompat.isMiddleClick(event)) {
            panning = true;
            return true;
        }
        if (!GalleryCompat.isLeftClick(event) || drawing != null || cropDrag != CropDrag.NONE) {
            return false;
        }
        shiftHeld |= GalleryCompat.shift(GalleryCompat.mods(event));
        float ix = (float) toImageX(mx);
        float iy = (float) toImageY(my);
        if (textEdit != null) {
            if (textEdit.textContains(ix, iy)) {
                startMovingText(ix, iy);
                return true;
            }
            boolean hadText = textEdit.isVisible();
            commitText();
            if (hadText) return true; // a click elsewhere just finishes the text
        }
        if (tool == Tool.TEXT) {
            int hit = textAt(ix, iy);
            if (hit >= 0) {
                editText(hit);
                startMovingText(ix, iy);
            } else {
                startText(ix, iy);
            }
            return true;
        }
        if (tool == Tool.CROP) {
            startCropDrag(mx, my);
        } else {
            drawing = new Annotation(tool.kind, color, tool == Tool.BLUR ? blurSize : strokeWidth,
                    (float) toImageX(mx), (float) toImageY(my));
            drawing.constrain = shiftHeld;
            previewDirty = true;
            updateButtons();
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double mx = GalleryCompat.mouseX(event);
        double my = GalleryCompat.mouseY(event);
        if (pickerOpen && picker != null && picker.mouseDragged(mx, my)) {
            return true;
        }
        if (panning) {
            panX += dx;
            panY += dy;
            clampPan();
            return true;
        }
        if (movingText && textEdit != null) {
            textEdit.moveTo((float) toImageX(mx) - moveOffX, (float) toImageY(my) - moveOffY);
            previewDirty = true;
            return true;
        }
        if (drawing != null) {
            drawing.dragTo((float) toImageX(mx), (float) toImageY(my));
            drawing.constrain = shiftHeld;
            previewDirty = true;
            return true;
        }
        if (cropDrag != CropDrag.NONE) {
            dragCrop(mx, my);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (pickerOpen && picker != null && picker.mouseReleased()) {
            return true;
        }
        if (panning && (GalleryCompat.isRightClick(event) || GalleryCompat.isMiddleClick(event))) {
            panning = false;
            return true;
        }
        if (GalleryCompat.isLeftClick(event)) {
            if (movingText) {
                movingText = false;
                return true;
            }
            if (drawing != null) {
                finishDrawing();
                return true;
            }
            if (cropDrag != CropDrag.NONE) {
                finishCrop();
                return true;
            }
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (presetMenu != null) {
            if (presetMenu.contains(mouseX, mouseY)) presetMenu.scrollBy(scrollY);
            return true;
        }
        if (pickerOpen && picker != null && picker.contains(mouseX, mouseY)) {
            return true;
        }
        if (super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) {
            return true;
        }
        if (inViewport(mouseY) && scrollY != 0) {
            zoomAt(Math.pow(ZOOM_STEP, scrollY), mouseX, mouseY); // one notch = one +/- step
            return true;
        }
        return false;
    }

    private void startMovingText(float ix, float iy) {
        movingText = true;
        moveOffX = ix - textEdit.x();
        moveOffY = iy - textEdit.y();
    }

    private void finishDrawing() {
        Annotation done = drawing;
        drawing = null;
        previewDirty = false;
        if (done.isVisible()) {
            canvas.commit(done);
            shapes.add(done);
            undo.addLast(Step.shape(done));
            redo.clear();
            rememberColor(done.rgb);
        } else {
            canvas.preview(null);
        }
        updateButtons();
    }

    // ================================================================== crop dragging

    private void startCropDrag(double mx, double my) {
        cropAtPress = cropRect();
        pressIX = toImageX(mx);
        pressIY = toImageY(my);
        cropDrag = cropHit(mx, my);
        if (cropDrag == CropDrag.NEW) {
            int ix = clampX(pressIX);
            int iy = clampY(pressIY);
            applyCrop(new int[]{ix, iy, 0, 0});
        }
        updateButtons();
    }

    private CropDrag cropHit(double mx, double my) {
        int x0 = toScreenX(cropX);
        int y0 = toScreenY(cropY);
        int x1 = toScreenX(cropX + cropW);
        int y1 = toScreenY(cropY + cropH);
        int r = 5;
        boolean nearL = Math.abs(mx - x0) <= r, nearR = Math.abs(mx - x1) <= r;
        boolean nearT = Math.abs(my - y0) <= r, nearB = Math.abs(my - y1) <= r;
        boolean inX = mx > x0 - r && mx < x1 + r, inY = my > y0 - r && my < y1 + r;
        if (nearT && nearL) return CropDrag.NW;
        if (nearT && nearR) return CropDrag.NE;
        if (nearB && nearL) return CropDrag.SW;
        if (nearB && nearR) return CropDrag.SE;
        if (nearT && inX) return CropDrag.N;
        if (nearB && inX) return CropDrag.S;
        if (nearL && inY) return CropDrag.W;
        if (nearR && inY) return CropDrag.E;
        if (mx > x0 && mx < x1 && my > y0 && my < y1) return CropDrag.MOVE;
        return CropDrag.NEW;
    }

    private int clampX(double ix) {
        return (int) Math.max(0, Math.min(imgW, Math.round(ix)));
    }

    private int clampY(double iy) {
        return (int) Math.max(0, Math.min(imgH, Math.round(iy)));
    }

    private void dragCrop(double mx, double my) {
        double ix = toImageX(mx);
        double iy = toImageY(my);
        int[] b = cropAtPress;
        int left = b[0], topY = b[1], right = b[0] + b[2], bottomY = b[1] + b[3];
        switch (cropDrag) {
            case NEW -> {
                int ax = clampX(pressIX), ay = clampY(pressIY);
                int cx = clampX(ix), cy = clampY(iy);
                left = Math.min(ax, cx);
                right = Math.max(ax, cx);
                topY = Math.min(ay, cy);
                bottomY = Math.max(ay, cy);
            }
            case MOVE -> {
                int nx = (int) Math.round(b[0] + ix - pressIX);
                int ny = (int) Math.round(b[1] + iy - pressIY);
                nx = Math.max(0, Math.min(imgW - b[2], nx));
                ny = Math.max(0, Math.min(imgH - b[3], ny));
                left = nx;
                topY = ny;
                right = nx + b[2];
                bottomY = ny + b[3];
            }
            default -> {
                CropDrag d = cropDrag;
                if (d == CropDrag.W || d == CropDrag.NW || d == CropDrag.SW) left = Math.min(clampX(ix), right - MIN_CROP);
                if (d == CropDrag.E || d == CropDrag.NE || d == CropDrag.SE) right = Math.max(clampX(ix), left + MIN_CROP);
                if (d == CropDrag.N || d == CropDrag.NW || d == CropDrag.NE) topY = Math.min(clampY(iy), bottomY - MIN_CROP);
                if (d == CropDrag.S || d == CropDrag.SW || d == CropDrag.SE) bottomY = Math.max(clampY(iy), topY + MIN_CROP);
                left = Math.max(0, left);
                topY = Math.max(0, topY);
                right = Math.min(imgW, right);
                bottomY = Math.min(imgH, bottomY);
            }
        }
        applyCrop(new int[]{left, topY, right - left, bottomY - topY});
    }

    private void finishCrop() {
        cropDrag = CropDrag.NONE;
        int[] before = cropAtPress;
        if (cropW < MIN_CROP || cropH < MIN_CROP) {
            // a click without a real drag: keep what was there
            applyCrop(before);
        } else {
            int[] after = cropRect();
            if (before[0] != after[0] || before[1] != after[1] || before[2] != after[2] || before[3] != after[3]) {
                undo.addLast(Step.crop(before, after));
                redo.clear();
            }
        }
        updateButtons();
    }

    // ================================================================== keyboard

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = GalleryCompat.key(event);
        int mods = GalleryCompat.mods(event);
        if (GalleryCompat.isShiftKey(key)) {
            setShift(true);
        }
        if (pickerOpen && picker != null && picker.keyPressed(key, mods)) {
            return true;
        }
        boolean ctrl = GalleryCompat.ctrl(mods);
        boolean shift = GalleryCompat.shift(mods);
        if (textEdit != null && !(pickerOpen && key == InputConstants.KEY_ESCAPE) && textKey(key, ctrl, shift)) {
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && presetMenu != null) {
            presetMenu = null;
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (pickerOpen) {
                closePicker();
                return true;
            }
            if (drawing != null || cropDrag != CropDrag.NONE) {
                cancelDrawing();
                return true;
            }
            onClose();
            return true;
        }
        if (ctrl) {
            switch (key) {
                case InputConstants.KEY_Z -> {
                    if (shift) redo();
                    else undo();
                    return true;
                }
                case InputConstants.KEY_Y -> {
                    redo();
                    return true;
                }
                case InputConstants.KEY_S -> {
                    startSave(false);
                    return true;
                }
                default -> { }
            }
            return super.keyPressed(event);
        }
        if (ready()) {
            for (Tool t : Tool.values()) {
                if (t.key == key) {
                    selectTool(t);
                    return true;
                }
            }
        }
        switch (key) {
            case InputConstants.KEY_F, InputConstants.KEY_0 -> {
                zoom = 1.0;
                clampPan();
                return true;
            }
            case InputConstants.KEY_EQUALS, InputConstants.KEY_ADD -> {
                zoomAt(ZOOM_STEP, centerX(), centerY());
                return true;
            }
            case InputConstants.KEY_MINUS, GalleryCompat.KEY_NUMPAD_SUBTRACT -> {
                zoomAt(1 / ZOOM_STEP, centerX(), centerY());
                return true;
            }
            default -> { }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (GalleryCompat.isShiftKey(GalleryCompat.key(event))) {
            setShift(false);
        }
        return super.keyReleased(event);
    }

    private void setShift(boolean down) {
        shiftHeld = down;
        if (drawing != null && drawing.constrain != down) {
            drawing.constrain = down;
            previewDirty = true;
        }
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (pickerOpen && picker != null && picker.charTyped(event.codepoint())) {
            return true;
        }
        int cp = event.codepoint();
        if (textEdit != null) {
            if (cp >= 32 && cp != 127 && Character.isValidCodePoint(cp)) {
                insertText(new String(Character.toChars(cp)));
            }
            return true;
        }
        return super.charTyped(event);
    }
}
