package com.shutterbug.photo;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.gallery.GalleryCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * Photo mode presets: save photo mode as it is under a name, load it again later, or delete it. What a preset
 * holds is up to you (What to Save): the camera's position, the view, zoom, tilt, time, weather, the scene and the
 * frame, in any mix. Build progress can be shot from exactly the same place every time, or a look used anywhere.
 * A preset with a position in one place belongs to that world and dimension; one that follows you, or has no
 * position, shows everywhere.
 */
public class PresetsScreen extends Screen {
    private static final int W = 300;
    private static final int ROW = 22;
    private final Screen parent;
    private EditBox nameBox;
    private String typed = "";
    private int first; // scroll position, in rows
    private int listTop, rows, boxX, boxTop, boxBottom;
    /** How the next preset keeps its position; remembered while the game runs. */
    private static PhotoMode.SpotAnchor anchor = PhotoMode.SpotAnchor.PLACE;

    public PresetsScreen(Screen parent) {
        super(Component.literal("Presets"));
        this.parent = parent;
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected void init() {
        int w = Math.min(W, this.width - 20);
        int half = (w - 4) / 2;
        boxX = this.width / 2 - w / 2;
        boxTop = 20;
        int y = boxTop + 22;
        EnumSet<PhotoMode.PresetPart> parts = PhotoMode.partsToSave();

        int saveW = 70;
        nameBox = new EditBox(this.font, boxX + 1, y + 1, w - saveW - 6, 18, Component.literal("Preset name"));
        nameBox.setMaxLength(48);
        nameBox.setHint(Component.literal("Name for this preset..."));
        nameBox.setValue(typed);
        nameBox.setResponder(s -> typed = s);
        this.addRenderableWidget(nameBox);
        Button save = this.addRenderableWidget(Button.builder(Component.literal("Save"), b -> save())
                .tooltip(Tips.of("Saves photo mode as it is now:\n" + partLines(parts)))
                .bounds(boxX + w - saveW, y, saveW, 20).build());
        save.active = !parts.isEmpty();
        y += ROW;

        this.addRenderableWidget(Button.builder(Component.literal("What to Save: " + summary(parts)),
                        b -> GalleryCompat.setScreen(this.minecraft, new PresetPartsScreen(this)))
                .tooltip(Tips.of(
                        "Choose what new presets hold: everything, only the position, only the settings, or any mix"))
                .bounds(boxX, y, half, 20).build());
        Button anchorButton = this.addRenderableWidget(Button.builder(Component.literal(anchorLabel()), b -> {
                    anchor = PhotoMode.SpotAnchor.values()[(anchor.ordinal() + 1) % PhotoMode.SpotAnchor.values().length];
                    b.setMessage(Component.literal(anchorLabel()));
                })
                .tooltip(Tips.of(
                        "How a saved position is kept:\n"
                                + "This place: it stays where it is, in this world and dimension.\n"
                                + "Follows you: the camera keeps the same offset from you, wherever you stand, "
                                + "in any world.\n"
                                + "Follows & turns: the offset and the direction also turn with the way you face, "
                                + "so a shot of you from the front stays one."))
                .bounds(boxX + half + 4, y, w - half - 4, 20).build());
        anchorButton.active = parts.contains(PhotoMode.PresetPart.POSITION);
        y += ROW + 8;

        listTop = y;
        List<ModConfig.CameraSpot> spots = PhotoMode.spotsHere(this.minecraft);
        rows = Math.max(1, (this.height - 52 - listTop) / ROW); // room for "scroll for more" and Done
        first = Math.max(0, Math.min(first, spots.size() - rows));
        for (int i = 0; i < rows && first + i < spots.size(); i++) {
            ModConfig.CameraSpot spot = spots.get(first + i);
            int ry = listTop + i * ROW;
            this.addRenderableWidget(Button.builder(Component.literal("Load"), b -> {
                        PhotoMode.goTo(this.minecraft, spot);
                        PhotoMode.showStatus("Preset: " + spot.name, 2500);
                        GalleryCompat.setScreen(this.minecraft, null);
                    })
                    .tooltip(Tips.of(describe(spot)))
                    .bounds(boxX + w - 104, ry, 50, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("Delete"), b -> {
                        cfg().photoSpots.remove(spot);
                        cfg().save();
                        rebuildWidgets();
                    })
                    .bounds(boxX + w - 50, ry, 50, 20).build());
        }
        boxBottom = listTop + Math.max(1, Math.min(rows, spots.size())) * ROW + 4;

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 75, this.height - 28, 150, 20).build());
    }

    private static String anchorLabel() {
        return "Position: " + anchor.label;
    }

    /** "Everything", "Position only", "Settings only", "Nothing" or "5 of 8". */
    static String summary(EnumSet<PhotoMode.PresetPart> parts) {
        int all = PhotoMode.PresetPart.values().length;
        if (parts.size() == all) return "Everything";
        if (parts.isEmpty()) return "Nothing";
        if (parts.equals(PhotoMode.CAMERA_PARTS) || parts.equals(EnumSet.of(PhotoMode.PresetPart.POSITION))) {
            return "Position only";
        }
        if (parts.equals(EnumSet.complementOf(EnumSet.copyOf(PhotoMode.CAMERA_PARTS)))) return "Settings only";
        return parts.size() + " of " + all;
    }

    private static String partLines(EnumSet<PhotoMode.PresetPart> parts) {
        List<String> lines = new ArrayList<>();
        for (PhotoMode.PresetPart p : parts) lines.add("§7" + p.label + ": " + p.description);
        return lines.isEmpty() ? "§7nothing (choose something in What to Save)" : String.join("\n", lines);
    }

    /** One line per part the preset holds, with its values. */
    private static String describe(ModConfig.CameraSpot s) {
        EnumSet<PhotoMode.PresetPart> parts = PhotoMode.partsOf(s);
        List<String> lines = new ArrayList<>();
        for (PhotoMode.PresetPart p : parts) {
            String value = switch (p) {
                case POSITION -> position(s);
                case VIEW -> s.isometric || "ISOMETRIC".equals(s.projection) ? "Isometric"
                        : "ORTHOGRAPHIC".equals(s.projection) ? "Orthographic" : "Perspective";
                case ZOOM -> "ORTHOGRAPHIC".equals(s.projection) || "ISOMETRIC".equals(s.projection)
                        ? String.format(Locale.ROOT, "%.0f blocks wide", s.orthoWidth)
                        : String.format(Locale.ROOT, "%.0f° field of view", s.fov);
                case TILT -> String.format(Locale.ROOT, "%.0f°", s.roll);
                case TIME -> s.timeOfDay >= 0 ? PhotoModeScreen.clock(s.timeOfDay) : "the world's own";
                case WEATHER -> PhotoMode.Weather.values()[Math.max(0, Math.min(3, s.weather))].label;
                case SCENE -> scene(s);
                case FRAME -> PhotoMode.Aspect.values()[Math.max(0, Math.min(PhotoMode.Aspect.values().length - 1, s.frame))].label
                        + ", grid " + PhotoMode.Grid.values()[Math.max(0, Math.min(PhotoMode.Grid.values().length - 1, s.grid))].label.toLowerCase(Locale.ROOT);
            };
            lines.add(p.label + ": §7" + value);
        }
        return String.join("\n", lines);
    }

    private static String position(ModConfig.CameraSpot s) {
        if (!s.relative) return String.format(Locale.ROOT, "%.0f, %.0f, %.0f", s.x, s.y, s.z);
        if (!s.turnWithPlayer) return String.format(Locale.ROOT, "%+.0f, %+.0f, %+.0f from you", s.x, s.y, s.z);
        // the offset is measured from the way you face: +z is in front of you, -x is to your right
        return String.format(Locale.ROOT, "%s, %s, %s, turning with you",
                amount(s.z, "in front", "behind"), amount(-s.x, "right", "left"), amount(s.y, "up", "down"));
    }

    private static String scene(ModConfig.CameraSpot s) {
        List<String> bits = new ArrayList<>();
        bits.add("brightness " + (s.brightness >= 0 ? String.format(Locale.ROOT, "%.0f%%", s.brightness * 100) : "game"));
        if (s.hideFog) bits.add("no fog");
        if (s.hideClouds) bits.add("no clouds");
        if (s.hideNameTags) bits.add("no name tags");
        List<String> hidden = new ArrayList<>();
        if (s.hideSelf) hidden.add("you");
        if (s.hidePlayers) hidden.add("players");
        if (s.hideMobs) hidden.add("mobs");
        if (s.hideItems) hidden.add("items");
        if (!hidden.isEmpty()) bits.add("hiding " + String.join(", ", hidden));
        return String.join(", ", bits);
    }

    private static String amount(double v, String plus, String minus) {
        return String.format(Locale.ROOT, "%.0f %s", Math.abs(v), v >= 0 ? plus : minus);
    }

    private void save() {
        EnumSet<PhotoMode.PresetPart> parts = PhotoMode.partsToSave();
        if (parts.isEmpty()) return;
        String name = typed.trim();
        List<ModConfig.CameraSpot> here = PhotoMode.spotsHere(this.minecraft);
        if (name.isEmpty()) name = "Preset " + (here.size() + 1);
        ModConfig.CameraSpot spot = PhotoMode.snapshot(this.minecraft, name, anchor, parts);
        if (spot == null) return;
        // the same name here replaces the old preset
        final String n = name;
        cfg().photoSpots.removeIf(s -> s.name.equalsIgnoreCase(n) && here.contains(s));
        cfg().photoSpots.add(spot);
        cfg().save();
        typed = "";
        first = Integer.MAX_VALUE; // scroll to the new one
        rebuildWidgets();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (nameBox != null && nameBox.isFocused() && GalleryCompat.isEnter(GalleryCompat.key(event))) {
            save();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0) return false;
        first = Math.max(0, first - (int) Math.signum(scrollY));
        rebuildWidgets();
        return true;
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
        List<ModConfig.CameraSpot> spots = PhotoMode.spotsHere(this.minecraft);
        if (spots.isEmpty()) {
            GalleryCompat.text(g, this.font, "§7No presets saved here yet.", boxX + 2, listTop + 6, 0xFFFFFFFF, false);
            return;
        }
        for (int i = 0; i < rows && first + i < spots.size(); i++) {
            ModConfig.CameraSpot s = spots.get(first + i);
            int ry = listTop + i * ROW;
            String tag = tag(s);
            int tagW = tag.isEmpty() ? 0 : this.font.width(tag);
            String name = this.font.plainSubstrByWidth(s.name, Math.max(20, w - 112 - tagW));
            GalleryCompat.text(g, this.font, name + tag, boxX + 2, ry + 6, 0xFFFFFFFF, true);
        }
        if (first + rows < spots.size()) {
            GalleryCompat.centeredText(g, this.font, "§7scroll for more", this.width / 2, boxBottom + 4, 0xFFFFFFFF, true);
        }
    }

    /** A grey note after the name: what kind of preset it is, when that isn't the usual everything-here one. */
    private static String tag(ModConfig.CameraSpot s) {
        EnumSet<PhotoMode.PresetPart> parts = PhotoMode.partsOf(s);
        if (!parts.contains(PhotoMode.PresetPart.POSITION)) return " §8(settings)";
        if (PhotoMode.CAMERA_PARTS.containsAll(parts)) return s.relative ? " §8(position, follows you)" : " §8(position only)";
        if (s.relative) return s.turnWithPlayer ? " §8(follows, turns)" : " §8(follows you)";
        return "";
    }
}
