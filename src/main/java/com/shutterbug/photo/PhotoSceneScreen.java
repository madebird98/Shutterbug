package com.shutterbug.photo;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.gallery.GalleryCompat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * How the scene looks in photo mode: brightness, fog, clouds, weather, name tags, freezing the world, and which
 * entities are left out of the picture. All of it is only on your screen; the world and the video settings stay
 * as they are. No background is drawn, so each change shows right away.
 */
public class PhotoSceneScreen extends Screen {
    private static final int W = 240;
    private static final int ROW = 22;
    private final Screen parent;
    private int boxX, boxTop, boxBottom, entitiesHeadingY;
    private PhotoModeScreen.Slider brightness;
    private Button gameBrightness;

    public PhotoSceneScreen(Screen parent) {
        super(Component.literal("Scene"));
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
        boxTop = Math.max(10, this.height / 2 - 112);
        int x = boxX, y = boxTop + 18;

        // brightness: up to 100% the game's own setting (Moody to Bright), above that night vision light
        brightness = this.addRenderableWidget(new PhotoModeScreen.Slider(x, y, w,
                () -> shownBrightness() / ModConfig.MAX_PHOTO_BRIGHTNESS,
                PhotoSceneScreen::brightnessLabel,
                s -> setBrightness((float) (Math.round(s * ModConfig.MAX_PHOTO_BRIGHTNESS * 20) / 20.0)),
                dir -> setBrightness(Math.round(shownBrightness() * 20 + dir) / 20f)));
        brightness.setTooltip(Tips.of(
                "How bright the scene is in photo mode.\n"
                        + "0% to 100%: the game's own Brightness setting, Moody to Bright\n"
                        + "Above 100%: dark places light up like with night vision, fully at 200%\n"
                        + "Scroll over it for 5% steps."));
        y += ROW;

        gameBrightness = this.addRenderableWidget(Button.builder(Component.literal("Game Brightness"), b -> {
                    cfg().photoBrightness = -1f;
                    cfg().save();
                    refresh();
                })
                .tooltip(Tips.of("Back to the brightness from your video settings"))
                .bounds(x, y, half, 20).build());
        toggle(x + half + 4, y, w - half - 4, c -> "Fog: " + (c.photoHideFog ? "Off" : "On"),
                c -> c.photoHideFog = !c.photoHideFog,
                "Fog in the distance, in rain, in the Nether and under water. Off shows far away things clearly, "
                        + "and the edge of your render distance as a sharp line. Shader packs draw their own fog.");
        y += ROW;

        toggle(x, y, half, c -> "Clouds: " + (c.photoHideClouds ? "Off" : "On"),
                c -> c.photoHideClouds = !c.photoHideClouds,
                "Hides the clouds in photo mode (also Better Clouds). Clouds drawn by a shader pack itself can't be "
                        + "switched off here.");
        this.addRenderableWidget(Button.builder(Component.literal("Weather: " + PhotoMode.weather().label), b -> {
                    PhotoMode.cycleWeather();
                    b.setMessage(Component.literal("Weather: " + PhotoMode.weather().label));
                })
                .tooltip(Tips.of(
                        "The weather you see (the world's own doesn't change).\n"
                                + "World: the world's own weather\n"
                                + "Clear: no rain\n"
                                + "Rain: rain, or snow where it's cold\n"
                                + "Thunder: a thunderstorm sky"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());
        y += ROW;

        toggle(x, y, half, c -> "Name tags: " + (c.photoHideNameTags ? "Off" : "On"),
                c -> c.photoHideNameTags = !c.photoHideNameTags,
                "Names above players (yours too), named mobs and armor stands, and the score under them");
        boolean canFreeze = PhotoMode.canFreeze(this.minecraft);
        Button freeze = this.addRenderableWidget(Button.builder(Component.literal(freezeLabel(canFreeze)), b -> {
                    cfg().photoFreeze = !cfg().photoFreeze;
                    cfg().save();
                    PhotoMode.syncFreeze(this.minecraft);
                    b.setMessage(Component.literal(freezeLabel(true)));
                })
                .tooltip(Tips.of(canFreeze
                        ? "Freezes the world: stops mobs, water, plants and time while you set up the shot (like /tick freeze)"
                        : "Freezing the world only works in singleplayer worlds that aren't open to LAN"))
                .bounds(x + half + 4, y, w - half - 4, 20).build());
        freeze.active = canFreeze;
        y += ROW + 4;

        // entities left out of the picture (nothing happens to them)
        entitiesHeadingY = y + 2;
        y += 14;
        toggle(x, y, half, c -> "You: " + shown(!c.photoHideSelf), c -> c.photoHideSelf = !c.photoHideSelf,
                "Your own player, seen from the photo camera");
        toggle(x + half + 4, y, w - half - 4, c -> "Players: " + shown(!c.photoHidePlayers),
                c -> c.photoHidePlayers = !c.photoHidePlayers, "Everyone else");
        y += ROW;
        toggle(x, y, half, c -> "Mobs: " + shown(!c.photoHideMobs), c -> c.photoHideMobs = !c.photoHideMobs,
                "Monsters, animals, villagers and other creatures");
        toggle(x + half + 4, y, w - half - 4, c -> "Items: " + shown(!c.photoHideItems),
                c -> c.photoHideItems = !c.photoHideItems, "Items on the ground and experience orbs");
        y += ROW;
        boxBottom = y + 2;

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 75, Math.min(this.height - 24, y + 8), 150, 20).build());
        refresh();
    }

    private void toggle(int x, int y, int w, Function<ModConfig, String> label, Consumer<ModConfig> flip, String tooltip) {
        this.addRenderableWidget(Button.builder(Component.literal(label.apply(cfg())), b -> {
                    flip.accept(cfg());
                    cfg().save();
                    b.setMessage(Component.literal(label.apply(cfg())));
                })
                .tooltip(Tips.of(tooltip))
                .bounds(x, y, w, 20).build());
    }

    private static String shown(boolean shown) {
        return shown ? "Shown" : "Hidden";
    }

    private static String freezeLabel(boolean canFreeze) {
        return "Freeze: " + (canFreeze && cfg().photoFreeze ? "On" : "Off");
    }

    /** The brightness on screen: photo mode's own, or the game's. */
    private float shownBrightness() {
        float b = cfg().photoBrightness;
        return b >= 0 ? b : this.minecraft.options.gamma().get().floatValue();
    }

    private static String brightnessLabel() {
        float b = cfg().photoBrightness;
        if (b < 0) return "Brightness: Game";
        String pct = String.format(Locale.ROOT, "%.0f%%", b * 100);
        return "Brightness: " + pct + (b == 0 ? " (Moody)" : b == 1 ? " (Bright)" : b >= ModConfig.MAX_PHOTO_BRIGHTNESS ? " (Full)" : "");
    }

    private void setBrightness(float value) {
        cfg().photoBrightness = Math.max(0, Math.min(ModConfig.MAX_PHOTO_BRIGHTNESS, value));
        refresh();
    }

    private void refresh() {
        if (brightness != null) brightness.refresh();
        if (gameBrightness != null) gameBrightness.active = cfg().photoBrightness >= 0;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0 && brightness != null && brightness.isMouseOver(mouseX, mouseY)) {
            brightness.step(scrollY > 0 ? 1 : -1);
            refresh();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        cfg().save(); // the brightness slider saves when the page closes
        super.removed();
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
        // the view stays visible, so each change shows right away
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        int w = Math.min(W, this.width - 20);
        if (gameBrightness != null) gameBrightness.active = cfg().photoBrightness >= 0; // a drag sets it too
        GalleryCompat.fill(g, boxX - 6, boxTop - 6, boxX + w + 6, boxBottom + 2, 0xA0000000);
        GalleryCompat.centeredText(g, this.font, "§6" + this.title.getString(), this.width / 2, boxTop, 0xFFFFFFFF, true);
        GalleryCompat.text(g, this.font, "§7Leave out of the picture", boxX + 2, entitiesHeadingY, 0xFFFFFFFF, false);
        super.extractRenderState(g);
    }
}
