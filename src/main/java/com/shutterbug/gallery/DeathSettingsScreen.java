package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/** Automatic death screenshots: the worlds/servers where they are taken, the delay, and which deaths count. */
public class DeathSettingsScreen extends WorldListScreen {

    public DeathSettingsScreen(Screen parent) {
        super("Automatic Death Screenshots", parent);
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new DeathSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected List<String> worlds() {
        return cfg().deathWorlds;
    }

    @Override
    protected void initOptions() {
        ModConfig cfg = cfg();
        int half = (listW - 4) / 2;
        int maxTicks = ModConfig.MAX_ADVANCEMENT_DELAY_TICKS;
        SettingsScreen.Slider delay = this.addRenderableWidget(new SettingsScreen.Slider(listX, OPTIONS_Y, half,
                Math.min(1.0, cfg.deathDelayTicks / (double) maxTicks),
                v -> "Delay: " + String.format(Locale.ROOT, "%.1f", Math.round(v * maxTicks) / 20.0) + " s",
                v -> {
                    cfg.deathDelayTicks = (int) Math.round(v * maxTicks);
                    cfg.save();
                }, maxTicks / 2)); // a tenth of a second per notch
        delay.setTooltip(Tips.of("Wait this long after you die before the screenshot is taken"));
        this.addRenderableWidget(Button.builder(Component.literal("Global Death Types..."),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.deaths(this, null)))
                .tooltip(Tips.of(
                        "Which kinds of death get a screenshot in every world without its own types, "
                                + "and whether the death screen is in the picture"))
                .bounds(listX + half + 4, OPTIONS_Y, listW - half - 4, 20).build());
    }

    @Override
    protected void addRowButtons(String world, int right, int y) {
        this.addRenderableWidget(Button.builder(Component.literal("Types"),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.deaths(this, world)))
                .tooltip(Tips.of("Which kinds of death get a screenshot in " + world))
                .bounds(right - 50, y, 50, 20).build());
    }

    @Override
    protected int rowButtonsWidth() {
        return 60 + 3 + 50;
    }

    @Override
    protected String rowDetail(String world) {
        return TypeFilterScreen.detail(cfg().deathWorldTypesOff.get(world), com.shutterbug.DeathType.values().length);
    }

    @Override
    protected String[] description() {
        return new String[]{
                "A screenshot is taken automatically when you die",
                "in the worlds and servers listed below."
        };
    }

    @Override
    protected String listHeading() {
        return "Worlds";
    }

    @Override
    protected String emptyText() {
        return "No worlds yet - automatic death screenshots are off.";
    }

    @Override
    protected String clearHeading() {
        return "Clear the list?";
    }

    @Override
    protected List<String> clearLines() {
        return List.of("No world will take automatic death screenshots", "until you add one again.");
    }

    @Override
    protected void save() {
        cfg().save();
    }
}
