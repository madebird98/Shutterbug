package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.metadata.MetadataField;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * What goes into screenshot metadata. Two modes:
 * <ul>
 *   <li>global (world == null): the master switch and one switch per field</li>
 *   <li>one world/server: the same switches, but each can follow the global setting (grey) or be set
 *       differently for this world (yellow). Clicking flips the value; flipping back to the global value
 *       removes the override again.</li>
 * </ul>
 */
public class MetadataSettingsScreen extends Screen {
    private static final int TOP = 40;
    private static final int GRID_TOP = 66;
    private static final int ROW_H = 22;
    private static final int GAP = 4;
    private static final int FOOTER_H = 34;
    private static final String GLOBAL_COLOR = "§7";
    private static final String OVERRIDE_COLOR = "§e";

    private final Screen parent;
    private final String world; // null = global settings
    private int firstRow;
    private int gridX;
    private int gridW;
    private int cols;

    public MetadataSettingsScreen(Screen parent) {
        this(parent, null);
    }

    public MetadataSettingsScreen(Screen parent, String world) {
        super(Component.literal(world == null ? "Screenshot Metadata" : "Metadata: " + world));
        this.parent = parent;
        this.world = world;
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new MetadataSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    private ModConfig.WorldMetadata override() {
        return cfg().worldMetadata(world);
    }

    @Override
    protected void init() {
        ModConfig cfg = cfg();
        gridW = Math.min(468, this.width - 20);
        gridX = (this.width - gridW) / 2;
        cols = gridW >= 440 ? 3 : 2;
        int half = (gridW - GAP) / 2;

        // top row: master switch + overrides / reset
        if (world == null) {
            this.addRenderableWidget(Button.builder(
                            Component.literal("Embed metadata: " + onOff(cfg.metadataEnabled)), b -> {
                                cfg.metadataEnabled = !cfg.metadataEnabled;
                                save();
                            })
                    .tooltip(Tips.of(
                            "Write the switched-on details below into every new screenshot. "
                                    + "Anyone you send the original PNG file to can read them."))
                    .bounds(gridX, TOP, half, 20).build());
            int n = cfg.metadataWorlds.size();
            this.addRenderableWidget(Button.builder(
                            Component.literal("World & Server Settings... (" + n + ")"),
                            b -> GalleryCompat.setScreen(this.minecraft, new MetadataWorldsScreen(this)))
                    .tooltip(Tips.of(
                            "Give a world or server its own settings, e.g. no coordinates on a public server"))
                    .bounds(gridX + half + GAP, TOP, half, 20).build());
        } else {
            ModConfig.WorldMetadata o = override();
            boolean value = cfg.metadataEnabledFor(world);
            String color = o.enabled == null ? GLOBAL_COLOR : OVERRIDE_COLOR;
            String source = o.enabled == null ? " (global)" : " (this world)";
            this.addRenderableWidget(Button.builder(
                            Component.literal(color + "Metadata here: " + onOff(value) + source), b -> {
                                boolean flipped = !cfg.metadataEnabledFor(world);
                                o.enabled = flipped == cfg.metadataEnabled ? null : flipped;
                                save();
                            })
                    .tooltip(Tips.of("Global setting: " + onOff(cfg.metadataEnabled)))
                    .bounds(gridX, TOP, half, 20).build());
            Button reset = this.addRenderableWidget(Button.builder(Component.literal("Reset to Global"), b -> {
                        o.enabled = null;
                        o.fields.clear();
                        save();
                    })
                    .tooltip(Tips.of("Use the global settings for everything in this world"))
                    .bounds(gridX + half + GAP, TOP, half, 20).build());
            reset.active = !o.isEmpty();
        }

        // field grid
        MetadataField[] fields = MetadataField.values();
        int totalRows = (fields.length + cols - 1) / cols;
        int rows = visibleRows();
        firstRow = Math.max(0, Math.min(firstRow, totalRows - rows));
        int colW = (gridW - GAP * (cols - 1)) / cols;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int i = (firstRow + r) * cols + c;
                if (i >= fields.length) break;
                MetadataField f = fields[i];
                this.addRenderableWidget(Button.builder(Component.literal(fieldLabel(f)), b -> toggle(f))
                        .tooltip(Tips.of(fieldTooltip(f)))
                        .bounds(gridX + c * (colW + GAP), GRID_TOP + r * ROW_H, colW, 20).build());
            }
        }

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 100, this.height - 28, 200, 20).build());
    }

    private static String onOff(boolean b) {
        return b ? "On" : "Off";
    }

    private int totalRows() {
        return (MetadataField.values().length + cols - 1) / cols;
    }

    private int visibleRows() {
        int fit = Math.max(1, (this.height - FOOTER_H - GRID_TOP - 24) / ROW_H);
        return Math.min(totalRows(), fit);
    }

    private String fieldLabel(MetadataField f) {
        if (world == null) {
            return f.label + ": " + onOff(cfg().globalField(f));
        }
        boolean overridden = override().fields.containsKey(f.name());
        return (overridden ? OVERRIDE_COLOR : GLOBAL_COLOR) + f.label + ": " + onOff(cfg().fieldEnabledFor(world, f));
    }

    private String fieldTooltip(MetadataField f) {
        if (world == null) return f.description;
        return f.description + "\nGlobal setting: " + onOff(cfg().globalField(f));
    }

    private void toggle(MetadataField f) {
        ModConfig cfg = cfg();
        if (world == null) {
            boolean next = !cfg.globalField(f);
            if (next) cfg.metadataFields.remove(f.name()); // on is the default
            else cfg.metadataFields.put(f.name(), false);
        } else {
            boolean next = !cfg.fieldEnabledFor(world, f);
            if (next == cfg.globalField(f)) override().fields.remove(f.name());
            else override().fields.put(f.name(), next);
        }
        save();
    }

    private void save() {
        cfg().save();
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseY >= GRID_TOP && scrollY != 0 && totalRows() > visibleRows()) {
            int before = firstRow;
            firstRow -= (int) Math.signum(scrollY);
            firstRow = Math.max(0, Math.min(firstRow, totalRows() - visibleRows()));
            if (firstRow != before) rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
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
        GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, this.title.getString(), this.width - 20),
                cx, 10, 0xFFFFFFFF, true);
        String desc = world == null
                ? "What new screenshots remember about where and when they were taken (shown under Info in the viewer)."
                : "Grey follows the global setting, yellow is set for this world only. Click to switch.";
        GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, desc, this.width - 20), cx, 24, 0xFFAAAAAA, false);

        int rows = visibleRows();
        int below = GRID_TOP + rows * ROW_H + 2;
        List<String> notes = new java.util.ArrayList<>();
        if (totalRows() > rows) {
            notes.add("Scroll for more (" + (firstRow + rows) + "/" + totalRows() + " rows)");
        }
        boolean active = world == null ? cfg().metadataEnabled : cfg().metadataEnabledFor(world);
        if (!active) {
            notes.add(world == null
                    ? "Metadata is off: these only apply in worlds where it is switched on."
                    : "Metadata is off in this world, so none of these are written.");
        }
        for (int i = 0; i < notes.size(); i++) {
            GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, notes.get(i), this.width - 20),
                    cx, below + i * 10, 0xFF808080, false);
        }
    }
}
