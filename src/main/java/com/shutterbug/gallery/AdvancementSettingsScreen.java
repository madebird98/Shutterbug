package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * Automatic advancement screenshots: the world/server whitelist and the delay.
 * Same data as the /shutterbug whitelist and /shutterbug delay commands, which keep working.
 */
public class AdvancementSettingsScreen extends WorldListScreen {

    public AdvancementSettingsScreen(Screen parent) {
        super("Automatic Advancement Screenshots", parent);
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    @Override
    protected List<String> worlds() {
        return cfg().whitelistedWorlds;
    }

    @Override
    protected void initOptions() {
        ModConfig cfg = cfg();
        int maxTicks = ModConfig.MAX_ADVANCEMENT_DELAY_TICKS;
        int half = (listW - 4) / 2;
        SettingsScreen.Slider delay = this.addRenderableWidget(new SettingsScreen.Slider(listX, OPTIONS_Y, half,
                Math.min(1.0, cfg.advancementScreenshotDelayTicks / (double) maxTicks),
                v -> "Delay: "
                        + String.format(Locale.ROOT, "%.1f", Math.round(v * maxTicks) / 20.0) + " s",
                v -> {
                    cfg.advancementScreenshotDelayTicks = (int) Math.round(v * maxTicks);
                    cfg.save();
                }, maxTicks / 2)); // a tenth of a second per notch
        delay.setTooltip(Tips.of(
                "Wait this long after the advancement pops up, so the toast is in the screenshot"));
        this.addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("Global Rarities..."),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.advancements(this, null)))
                .tooltip(Tips.of(
                        "Which kinds of advancement (normal, goal, challenge) get a screenshot "
                                + "in every world without its own rarities"))
                .bounds(listX + half + 4, OPTIONS_Y, listW - half - 4, 20).build());
    }

    @Override
    protected void addRowButtons(String world, int right, int y) {
        this.addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("Rarities"),
                        b -> GalleryCompat.setScreen(this.minecraft, TypeFilterScreen.advancements(this, world)))
                .tooltip(Tips.of("Which kinds of advancement get a screenshot in " + world))
                .bounds(right - 56, y, 56, 20).build());
    }

    @Override
    protected int rowButtonsWidth() {
        return 60 + 3 + 56;
    }

    @Override
    protected String rowDetail(String world) {
        return TypeFilterScreen.detail(cfg().advancementWorldTypesOff.get(world), TypeFilterScreen.ADVANCEMENT_TYPES.size());
    }

    @Override
    protected String[] description() {
        return new String[]{
                "A screenshot is taken automatically when you earn an advancement",
                "in the worlds and servers listed below."
        };
    }

    @Override
    protected String listHeading() {
        return "Whitelisted";
    }

    @Override
    protected String emptyText() {
        return "No worlds yet - automatic advancement screenshots are off.";
    }

    @Override
    protected String clearHeading() {
        return "Clear the whitelist?";
    }

    @Override
    protected List<String> clearLines() {
        return List.of("No world will take automatic advancement screenshots", "until you add one again.");
    }

    @Override
    protected void save() {
        cfg().save();
    }
}
