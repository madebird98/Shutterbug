package com.shutterbug.capture;

import com.shutterbug.Tips;
import com.shutterbug.gallery.GalleryCompat;
import com.shutterbug.gallery.ScreenshotActions;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

/**
 * Chat screenshots: a picture of just the chat messages, from a button in the open chat window or the Screenshot
 * Chat key (in the chat window, or in game, where it opens the chat first). The button's place is a setting, since
 * other mods put buttons in the same spot (No Chat Reports does, bottom right).
 *
 * Where the chat is on screen is not worked out from the game's settings: chat mods change its size, line count,
 * position and scale (Chat Patches, Chat Tools, Chat Heads and Raised all do). Instead, while a
 * chat screenshot is waiting, the place each line's background is actually drawn is recorded (ChatDrawMixin), and
 * the finished frame is cropped to that box. The button hides itself for a frame first, so it is not in the picture.
 *
 * The chat's background is see-through, so the cropped frame would also hold the world behind it. Instead, on the
 * photographed frame the chat gets a stratum of its own (nothing before or after it in it) and is drawn a second
 * time, alone, on a canvas of nothing (FrameSplit): that picture is the chat with its real see-through background
 * and nothing behind it, every letter exactly as drawn. Nothing changes or blinks on screen.
 *
 * If that canvas can not be made, the screen's picture is used, compared with the same frame read just before the
 * chat was drawn (cutOut()); that guess can lose dark letters (Chat Patches' grey timestamps) over some backdrops.
 */
public final class ChatShot {
    /** Ticks to wait for the photographed frame before giving up (the game not drawing, say). */
    private static final int GIVE_UP_TICKS = 40;

    private static boolean pending;
    private static boolean marked;  // this frame is split before the chat (FrameSplit)
    private static int frames;      // chat frames drawn since the key or button was pressed
    private static int ticks;       // ticks since then
    private static int[] rect;      // the chat's box in the photographed frame, in pixels {x, y, width, height}
    private static volatile int[] behind; // that box just before the chat was drawn (ARGB)
    private static volatile int[] alone;  // that box with the chat drawn on nothing (ARGB, multiplied by alpha)
    private static boolean ownStratum;    // the chat being drawn now has a stratum of its own, to close after it
    private static boolean found;   // any chat line drawn in the last frame
    private static float minX, minY, maxX, maxY; // the chat's box in the last frame, GUI coordinates
    private static Button button;

    /** Where the chat window's button goes. */
    public enum ButtonPlace {
        BOTTOM_RIGHT("Bottom right"),
        TOP_RIGHT("Top right"),
        TOP_LEFT("Top left"),
        HIDDEN("Hidden");

        public final String label;

        ButtonPlace(String label) {
            this.label = label;
        }
    }

    public static ButtonPlace buttonPlace() {
        var cfg = com.shutterbug.Shutterbug.config;
        int i = cfg != null ? cfg.chatShotButton : 0;
        return ButtonPlace.values()[Math.max(0, Math.min(ButtonPlace.values().length - 1, i))];
    }

    private ChatShot() {}

    /** Adds the button (where the setting says) and the key to every chat window. */
    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof ChatScreen)) {
                // the Controls screen is left alone, so the key can still be given to other actions there
                if (screen instanceof net.minecraft.client.gui.screens.options.controls.KeyBindsScreen) return;
                // any other screen: the same key screenshots the tooltip on screen (TooltipShot)
                net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
                    var key = com.shutterbug.Shutterbug.chatShotKey;
                    if (key == null || key.isUnbound() || !key.matches(event)) return true;
                    TooltipShot.request(client, s);
                    return false;
                });
                return;
            }
            // the Screenshot Chat key: taken here, before the text box sees it
            net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
                var key = com.shutterbug.Shutterbug.chatShotKey;
                if (key == null || key.isUnbound() || !key.matches(event)) return true;
                request();
                return false;
            });
            button = null;
            ButtonPlace place = buttonPlace();
            if (place == ButtonPlace.HIDDEN) return;
            String label = "Screenshot Chat";
            int w = client.font.width(label) + 12;
            int x = place == ButtonPlace.TOP_LEFT ? 2 : width - 2 - w;
            int y = place == ButtonPlace.BOTTOM_RIGHT ? height - 14 - 4 - 20 : 2;
            var keyName = com.shutterbug.Shutterbug.chatShotKey;
            String keyHint = keyName != null && !keyName.isUnbound()
                    ? "\nKey: " + keyName.getTranslatedKeyMessage().getString() : "";
            Button b = new Button.Plain(x, y, w, 20, Component.literal(label), btn -> {
                request();
                // the click focused the button: typing goes back to the chat box
                btn.setFocused(false);
                for (var widget : Screens.getWidgets(screen)) {
                    if (widget instanceof net.minecraft.client.gui.components.EditBox box) {
                        screen.setFocused(box);
                        break;
                    }
                }
            }, narration -> narration.get()) {
                /**
                 * Never reached with the keyboard: the chat window lets the arrow keys move between its widgets
                 * before they go through the sent-message history, so Up would select this button instead.
                 */
                @Override
                public net.minecraft.client.gui.ComponentPath nextFocusPath(net.minecraft.client.gui.navigation.FocusNavigationEvent event) {
                    return null;
                }
            };
            b.setTooltip(Tips.of("Save a picture of just the chat messages, cropped to the chat box. "
                    + "The button's place is in Settings > Screenshots." + keyHint));
            b.setVisible(!pending);
            Screens.getWidgets(screen).add(b);
            button = b;
        });
    }

    /** The Screenshot Chat key outside the chat window: opens the chat, then takes the picture. */
    public static void keyInGame(Minecraft mc) {
        if (mc.level == null || mc.player == null || GalleryCompat.currentScreen(mc) != null) return;
        mc.gui.openChatScreen(net.minecraft.client.gui.components.ChatComponent.ChatMethod.MESSAGE);
        request();
    }

    /** True while the chat's drawing is being measured (ChatDrawMixin). */
    public static boolean measuring() {
        return pending;
    }

    /**
     * The open chat is about to be drawn (ChatFrameMixin): its box is measured anew. From the second frame on (the
     * button is hidden by then), this frame is the one photographed: the chat gets a stratum of its own, and the
     * frame is split just before it.
     */
    public static void frameStart(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Object guiRenderState) {
        if (!pending || marked) return;
        frames++;
        found = false;
        minX = minY = Float.MAX_VALUE;
        maxX = maxY = -Float.MAX_VALUE;
        if (frames >= 2) {
            marked = true;
            ownStratum = true;
            graphics.nextStratum();
            FrameSplit.mark(guiRenderState, ChatShot::readBehind, ChatShot::shoot);
        }
    }

    /** The open chat is drawn (ChatFrameMixin): on the photographed frame, what comes next goes in a new stratum. */
    public static void frameEnd(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Object guiRenderState) {
        if (!ownStratum) return;
        ownStratum = false;
        graphics.nextStratum();
        FrameSplit.markEnd(guiRenderState);
    }

    /** A chat line's background (or other part of the chat) was drawn here, in GUI coordinates. */
    public static void include(float x0, float y0, float x1, float y1) {
        found = true;
        minX = Math.min(minX, Math.min(x0, x1));
        maxX = Math.max(maxX, Math.max(x0, x1));
        minY = Math.min(minY, Math.min(y0, y1));
        maxY = Math.max(maxY, Math.max(y0, y1));
    }

    static void request() {
        if (pending) return; // one is already being taken
        pending = true;
        marked = false;
        behind = null;
        frames = 0;
        ticks = 0;
        found = false;
        if (button != null) button.setVisible(false); // not in the picture, and no tooltip over it
    }

    private static void finish() {
        pending = false;
        marked = false;
        if (button != null) button.setVisible(true);
    }

    /** End of every client tick: gives up when the chat was closed first, or no frame came. */
    public static void tick(Minecraft mc) {
        if (!pending) return;
        if (!(GalleryCompat.currentScreen(mc) instanceof ChatScreen) || mc.level == null || ++ticks > GIVE_UP_TICKS) {
            finish();
        }
    }

    /** The split point of the photographed frame (FrameSplit): the chat is measured, and not drawn yet. */
    private static void readBehind(FrameSplit.Layer chat) {
        rect = null;
        behind = null;
        alone = null;
        if (!found) return;
        var window = Minecraft.getInstance().getWindow();
        int scale = window.getGuiScale();
        int x0 = Math.max(0, (int) Math.floor(minX * scale));
        int y0 = Math.max(0, (int) Math.floor(minY * scale));
        int x1 = Math.min(window.getWidth(), (int) Math.ceil(maxX * scale));
        int y1 = Math.min(window.getHeight(), (int) Math.ceil(maxY * scale));
        if (x1 - x0 < 2 || y1 - y0 < 2) return;
        rect = new int[]{x0, y0, x1 - x0, y1 - y0};
        Minecraft mc = Minecraft.getInstance();
        // the comparison picture is only needed when the canvas can not be made (it rarely can't)
        if (chat == null || !BigCapture.drawAlone(mc, chat, rect, px -> alone = px)) {
            BigCapture.readRegion(mc, rect, px -> behind = px);
        }
    }

    /** The photographed frame is finished (FrameSplit): the picture is taken from it. */
    private static void shoot() {
        boolean wasPending = pending;
        finish();
        if (!wasPending) return;
        Minecraft mc = Minecraft.getInstance();
        if (rect == null) {
            ScreenshotActions.post(Component.literal("There is no chat to take a picture of yet").withStyle(ChatFormatting.GRAY));
            return;
        }
        double fallbackAlpha = backgroundAlpha(mc);
        BigCapture.takeRegion(mc, rect, BigCapture.CHAT_DIR, null, "Chat",
                image -> alone != null ? fromCanvas(image, alone) : cutOut(image, behind, fallbackAlpha));
    }

    /** How dark the chat's background is in vanilla (0 - 1), from the Chat Opacity and Text Background Opacity options. */
    private static double backgroundAlpha(Minecraft mc) {
        try {
            double opacity = mc.options.chatOpacity().get() * 0.9 + 0.1;
            return Math.max(0, Math.min(1, opacity * mc.options.textBackgroundOpacity().get()));
        } catch (Throwable t) {
            return 0.5;
        }
    }

    /**
     * The chat drawn on nothing (canvas: ARGB multiplied by alpha, the same size as image) as the picture: every
     * pixel with its own color and see-through amount. image (the screen's picture) is only closed.
     */
    static NativeImage fromCanvas(NativeImage image, int[] canvas) {
        int w = image.getWidth(), h = image.getHeight();
        if (canvas.length != w * h) return image;
        boolean any = false;
        for (int c : canvas) {
            if (c >>> 24 != 0) {
                any = true;
                break;
            }
        }
        if (!any) return image; // nothing was drawn: keep the screen's picture
        image.close();
        NativeImage out = new NativeImage(w, h, true);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) out.setPixel(x, y, BigCapture.unpremultiply(canvas[y * w + x]));
        }
        return out;
    }

    /**
     * The chat alone, out of the cropped picture (image) and the same area without the chat (back, ARGB):
     * - pixels that are the world darkened by the chat's black background become see-through black, as dark as the
     *   chat's background is (worked out from the picture, so it fits chat mods; the options give it otherwise),
     * - pixels the chat did not change at all (outside its lines) become fully see-through,
     * - everything else (the messages, their shadows, player heads) is kept as it is.
     * The original is closed, unless it is returned as it is.
     */
    static NativeImage cutOut(NativeImage image, int[] back, double fallbackAlpha) {
        int w = image.getWidth(), h = image.getHeight();
        if (back == null || back.length != w * h) return image;
        // the background's darkness: 1 - (with chat / without), over clearly lit pixels the chat only darkened
        float[] samples = new float[w * h];
        int n = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = image.getPixel(x, y), b = back[y * w + x];
                int br = b >> 16 & 255, bg = b >> 8 & 255, bb = b & 255;
                int ar = a >> 16 & 255, ag = a >> 8 & 255, ab = a & 255;
                if (br + bg + bb < 150 || ar > br + 2 || ag > bg + 2 || ab > bb + 2) continue;
                samples[n++] = 1f - (ar + ag + ab) / (float) (br + bg + bb);
            }
        }
        double alpha = fallbackAlpha;
        if (n >= 50) {
            float[] s = java.util.Arrays.copyOf(samples, n);
            java.util.Arrays.sort(s);
            alpha = s[n / 2];
        }
        alpha = Math.max(0, Math.min(1, alpha));
        int backgroundPixel = (int) Math.round(alpha * 255) << 24; // black, see-through by alpha
        // 0 = the chat's background, 1 = untouched by the chat, 2 = the chat's own pixels (text, shadows, heads)
        byte[] kind = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = image.getPixel(x, y), b = back[y * w + x];
                kind[y * w + x] = darkened(a, b, alpha) ? (byte) 0 : darkened(a, b, 0) ? (byte) 1 : (byte) 2;
            }
        }
        NativeImage out = new NativeImage(w, h, true);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int k = kind[i];
                // a lone "untouched" pixel among the chat's is a letter that happens to match what is behind it
                if (k == 1 && chatAround(kind, w, h, x, y) >= 5) k = 2;
                out.setPixel(x, y, k == 0 ? backgroundPixel : k == 1 ? 0 : image.getPixel(x, y) | 0xFF000000);
            }
        }
        image.close();
        return out;
    }

    /** How many of the 8 pixels around (x, y) belong to the chat (its background or its own pixels). */
    private static int chatAround(byte[] kind, int w, int h, int x, int y) {
        int n = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int xx = x + dx, yy = y + dy;
                if ((dx != 0 || dy != 0) && xx >= 0 && yy >= 0 && xx < w && yy < h && kind[yy * w + xx] != 1) n++;
            }
        }
        return n;
    }

    /** True if seen is behind under black of the given alpha (0 - 1), give or take rounding. */
    private static boolean darkened(int seen, int behind, double alpha) {
        for (int shift = 0; shift <= 16; shift += 8) {
            double expected = (behind >> shift & 255) * (1 - alpha);
            if (Math.abs((seen >> shift & 255) - expected) > 4) return false;
        }
        return true;
    }
}
