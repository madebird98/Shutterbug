package com.shutterbug.gallery;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * The small gallery icon on the title screen and pause menu.
 *
 * Compatibility rule: we only ever position our own button. It is normally added inside vanilla's own
 * layout code (see PauseScreenMixin / TitleScreenMixin), so vanilla centres it with its neighbours and
 * other mods see it as part of the vanilla menu. If those hooks ever stop matching (a Minecraft update),
 * the AFTER_INIT fallback below drops it into a free spot next to the vanilla icons instead.
 */
public final class MenuButtons {
    private static final Logger LOGGER = LoggerFactory.getLogger("shutterbug");
    private static final String LABEL = "Screenshot Gallery";
    private static final int SIZE = 20;
    private static final int SPACING = 4;

    private MenuButtons() {}

    public static SpriteIconButton createGalleryButton() {
        return SpriteIconButton.builder(Component.literal(LABEL), b -> GalleryScreen.open(Minecraft.getInstance()), true)
                .width(SIZE)
                .sprite(GalleryCompat.id("icon/gallery"), 15, 15)
                .withTootip()
                .build();
    }

    private static boolean isGalleryButton(AbstractWidget w) {
        return w instanceof SpriteIconButton && LABEL.equals(w.getMessage().getString());
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof TitleScreen) {
                fallback(screen, "options.accessibility");
                logRow(screen, "options.accessibility");
            } else if (screen instanceof PauseScreen) {
                fallback(screen, "menu.playerReporting");
            }
        });
    }

    /** Title screen: called from vanilla init with the slot vanilla's own row maths gave us (see TitleScreenMixin). */
    public static void addTitleIcon(Screen screen, int x, int y) {
        List<AbstractWidget> widgets = Screens.getWidgets(screen);
        if (hasGalleryButton(widgets)) {
            return;
        }
        place(widgets, x, y);
    }

    /** Only used when the layout hooks did not add the button. Never moves other widgets. */
    private static void fallback(Screen screen, String anchorKey) {
        List<AbstractWidget> widgets = Screens.getWidgets(screen);
        if (hasGalleryButton(widgets)) {
            return;
        }
        AbstractWidget anchor = find(widgets, anchorKey);
        if (anchor == null) {
            return; // e.g. the pause menu opened with F3+Esc, which has no buttons
        }
        int y = anchor.getY();
        // try to the right of the anchor first, then to the left of it
        for (int x = anchor.getX() + anchor.getWidth() + SPACING; x + SIZE <= screen.width; x += SIZE + SPACING) {
            if (!overlapsAny(widgets, x, y)) {
                place(widgets, x, y);
                return;
            }
        }
        for (int x = anchor.getX() - SIZE - SPACING; x >= 0; x -= SIZE + SPACING) {
            if (!overlapsAny(widgets, x, y)) {
                place(widgets, x, y);
                return;
            }
        }
    }

    /** Debug log of the icon row, to check centring when other mods add icons too. */
    private static void logRow(Screen screen, String anchorKey) {
        if (!LOGGER.isDebugEnabled()) return;
        List<AbstractWidget> widgets = Screens.getWidgets(screen);
        AbstractWidget anchor = find(widgets, anchorKey);
        if (anchor == null) return;
        int left = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        StringBuilder row = new StringBuilder();
        for (AbstractWidget w : widgets) {
            if (w.getY() == anchor.getY() && w.getWidth() <= 24) {
                left = Math.min(left, w.getX());
                right = Math.max(right, w.getX() + w.getWidth());
                row.append(' ').append(w.getMessage().getString()).append('@').append(w.getX());
            }
        }
        LOGGER.debug("Icon row on {}: centre {} vs screen centre {} -{}",
                screen.getClass().getSimpleName(), (left + right) / 2.0, screen.width / 2.0, row);
    }

    private static void place(List<AbstractWidget> widgets, int x, int y) {
        SpriteIconButton gallery = createGalleryButton();
        gallery.setPosition(x, y);
        widgets.add(gallery);
    }

    private static boolean hasGalleryButton(List<AbstractWidget> widgets) {
        for (AbstractWidget w : widgets) {
            if (isGalleryButton(w)) return true;
        }
        return false;
    }

    private static AbstractWidget find(List<AbstractWidget> widgets, String key) {
        for (AbstractWidget w : widgets) {
            if (w.getMessage().getContents() instanceof TranslatableContents t && t.getKey().equals(key)) {
                return w;
            }
        }
        return null;
    }

    /** Would a SIZE x SIZE button at (x, y) touch any existing widget (with a 2px gap)? */
    private static boolean overlapsAny(List<AbstractWidget> widgets, int x, int y) {
        for (AbstractWidget w : widgets) {
            if (!w.isVisible()) continue;
            boolean apartX = x + SIZE + 2 <= w.getX() || w.getX() + w.getWidth() + 2 <= x;
            boolean apartY = y + SIZE + 2 <= w.getY() || w.getY() + w.getHeight() + 2 <= y;
            if (!apartX && !apartY) return true;
        }
        return false;
    }
}
