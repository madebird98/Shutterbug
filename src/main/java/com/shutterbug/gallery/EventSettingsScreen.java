package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.EventType;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/** Automatic event screenshots: the worlds/servers, the delay, and which events (globally or per world). */
public class EventSettingsScreen extends WorldListScreen {

    public EventSettingsScreen(Screen parent) {
        super("Automatic Event Screenshots", parent);
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new EventSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected List<String> worlds() {
        return cfg().eventWorlds;
    }

    @Override
    protected void initOptions() {
        ModConfig cfg = cfg();
        int half = (listW - 4) / 2;
        int maxTicks = ModConfig.MAX_ADVANCEMENT_DELAY_TICKS;
        SettingsScreen.Slider delay = this.addRenderableWidget(new SettingsScreen.Slider(listX, OPTIONS_Y, half,
                Math.min(1.0, cfg.eventDelayTicks / (double) maxTicks),
                v -> "Delay: " + String.format(Locale.ROOT, "%.1f", Math.round(v * maxTicks) / 20.0) + " s",
                v -> {
                    cfg.eventDelayTicks = (int) Math.round(v * maxTicks);
                    cfg.save();
                }, maxTicks / 2)); // a tenth of a second per notch
        delay.setTooltip(Tips.of("Wait this long after the event before the screenshot is taken"));
        this.addRenderableWidget(Button.builder(Component.literal("Global Event Types..."),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.events(this, null)))
                .tooltip(Tips.of(
                        "Which events take a screenshot in every world without its own types"))
                .bounds(listX + half + 4, OPTIONS_Y, listW - half - 4, 20).build());
    }

    @Override
    protected void addRowButtons(String world, int right, int y) {
        this.addRenderableWidget(Button.builder(Component.literal("Types"),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.events(this, world)))
                .tooltip(Tips.of("Which events take a screenshot in " + world))
                .bounds(right - 50, y, 50, 20).build());
    }

    @Override
    protected int rowButtonsWidth() {
        return 60 + 3 + 50;
    }

    @Override
    protected String rowDetail(String world) {
        return TypeFilterScreen.detail(cfg().eventWorldTypesOff.get(world), EventType.values().length);
    }

    @Override
    protected String[] description() {
        return new String[]{
                "A screenshot is taken automatically for a new dimension or biome, a boss",
                "defeated or a raid won, in the worlds and servers listed below."
        };
    }

    @Override
    protected String listHeading() {
        return "Worlds";
    }

    @Override
    protected String emptyText() {
        return "No worlds yet - automatic event screenshots are off.";
    }

    @Override
    protected String clearHeading() {
        return "Clear the list?";
    }

    @Override
    protected List<String> clearLines() {
        return List.of("No world will take automatic event screenshots", "until you add one again.");
    }

    @Override
    protected void save() {
        cfg().save();
    }
}
