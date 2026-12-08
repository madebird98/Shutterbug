package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.upload.CatboxClient;
import com.shutterbug.upload.ImgbbClient;
import com.shutterbug.upload.ImgurClient;
import com.shutterbug.upload.UploadHost;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Upload settings: which site to upload to, the player's own key for it where the site has one (there is never a
 * built-in key), how to get it, and the upload options. Also shown when someone tries to upload to a site that
 * needs a key they have not set; then saving one carries on with that upload.
 *
 * Nothing is stored until Done, so Cancel also undoes a change of site.
 */
public class UploadSettingsScreen extends Screen {
    private static final List<String> CATBOX_STEPS = List.of(
            "No account needed. Without one, uploads are anonymous and §epermanent: they can't be deleted "
                    + "and stay online until nobody has viewed them for 2 years.",
            "To be able to delete uploads, sign in at catbox.moe and paste your user hash below.");
    private static final List<String> LITTERBOX_STEPS = List.of(
            "No account needed. Litterbox keeps uploads for 1 hour, 12 hours, 24 hours or 3 days (below), "
                    + "then deletes them. Good for quick shares.",
            "It has no accounts, so uploads can't be deleted before that.");
    private static final List<String> IMGBB_STEPS = List.of(
            "1. Make a free account at imgbb.com, or sign in (button below).",
            "2. Open the ImgBB API page (button below) and click \"Get API key\".",
            "3. Copy the key it shows you and paste it here.");
    private static final List<String> IMGUR_STEPS = List.of(
            "Imgur stopped giving out new Client IDs in 2025, so this only works if you registered an Imgur app "
                    + "before. Your Client ID is listed in your Imgur settings under Apps. No Client ID? Pick another site.");

    private final Screen parent;
    private final Runnable pendingUpload; // null when opened from the settings
    private final Map<UploadHost, String> keys = new EnumMap<>(UploadHost.class);
    private UploadHost host;
    private int expiry;
    private int litterTime;
    private EditBox keyBox;
    private Button doneButton;
    private Button testButton;
    private Button stripButton;
    private Button copyButton;
    private Button askButton;
    private Button expiryButton;
    private Button qualityButton;
    private String status;
    private int testToken;
    private int stepsY;
    private int boxY;
    private int optionsBottom;
    private List<String> stepLines = List.of();

    public UploadSettingsScreen(Screen parent) {
        this(parent, null);
    }

    /** Shown when an upload was started without a needed key. Saving a valid one runs the upload. */
    static UploadSettingsScreen needKey(Screen parent, Runnable pendingUpload) {
        return new UploadSettingsScreen(parent, pendingUpload);
    }

    private UploadSettingsScreen(Screen parent, Runnable pendingUpload) {
        super(Component.literal("Screenshot Uploads"));
        this.parent = parent;
        this.pendingUpload = pendingUpload;
        ModConfig cfg = cfg();
        this.host = cfg.uploadHost();
        this.expiry = cfg.uploadExpiry;
        this.litterTime = cfg.litterboxTime;
        for (UploadHost h : UploadHost.values()) {
            String k = cfg.uploadKey(h);
            keys.put(h, k != null ? k : "");
        }
    }

    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new UploadSettingsScreen(GalleryCompat.currentScreen(mc)));
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    private String key() {
        return keys.get(host);
    }

    private List<String> steps() {
        return switch (host) {
            case CATBOX -> CATBOX_STEPS;
            case LITTERBOX -> LITTERBOX_STEPS;
            case IMGBB -> IMGBB_STEPS;
            case IMGUR -> IMGUR_STEPS;
        };
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int w = Math.min(400, this.width - 20);
        int x = cx - w / 2;
        int half = (w - 4) / 2;

        this.addRenderableWidget(Button.builder(Component.literal("Upload to: " + host.label), b -> {
                    host = host.next();
                    status = null;
                    testToken++;
                    this.rebuildWidgets();
                })
                .tooltip(Tips.of(
                        "Catbox: no account needed, links stay (permanent unless you add your user hash).\n"
                                + "Litterbox: no account needed, deleted after 1 hour to 3 days.\n"
                                + "ImgBB: free account and API key.\n"
                                + "Imgur: only for Client IDs registered before 2025."))
                .bounds(cx - 90, 36, 180, 20).build());

        stepsY = 62;
        List<String> lines = new java.util.ArrayList<>();
        for (String step : steps()) lines.addAll(Fmt.wrap(this.font, "\u00a77" + step, w));
        stepLines = lines;
        int y = stepsY + stepLines.size() * 11 + 4;

        // ---- links for getting set up
        switch (host) {
            case CATBOX -> {
                this.addRenderableWidget(urlButton("Sign In / Register", CatboxClient.SIGN_IN_URL,
                        "Your user hash is on your Catbox account page once you are signed in", x, y, half));
                this.addRenderableWidget(urlButton("Open Catbox", CatboxClient.SITE_URL, null, x + half + 4, y, w - half - 4));
            }
            case LITTERBOX -> this.addRenderableWidget(urlButton("Open Litterbox", CatboxClient.LITTERBOX_URL, null, x, y, w));
            case IMGBB -> {
                this.addRenderableWidget(urlButton("Sign In / Sign Up", ImgbbClient.SIGN_IN_URL, null, x, y, half));
                this.addRenderableWidget(urlButton("Open API Page", ImgbbClient.KEY_URL,
                        "Sign in first, then click \"Get API key\"", x + half + 4, y, w - half - 4));
            }
            case IMGUR -> this.addRenderableWidget(urlButton("My Imgur Apps", ImgurClient.APPS_URL,
                    "Your registered apps and their Client IDs", x, y, w));
        }
        y += 28;

        // ---- the key (sites that have one)
        boxY = y;
        keyBox = null;
        testButton = null;
        if (host.hasKey()) {
            boolean testable = host == UploadHost.IMGBB || host == UploadHost.IMGUR;
            int testW = testable ? 50 : 0;
            keyBox = new EditBox(this.font, x + 1, y + 1, w - testW - (testable ? 6 : 2), 18, Component.literal(host.keyName));
            keyBox.setMaxLength(64);
            keyBox.setValue(key());
            keyBox.setHint(Component.literal("§8" + (host.keyRequired() ? "Paste your " : "Optional: paste your ")
                    + host.label + " " + host.keyName));
            keyBox.setResponder(s -> {
                keys.put(host, s);
                status = null;
                testToken++;
                updateButtons();
            });
            this.addRenderableWidget(keyBox);
            if (testable) {
                testButton = this.addRenderableWidget(Button.builder(Component.literal("Test"), b -> test())
                        .tooltip(Tips.of("Ask " + host.label + " whether this "
                                + host.keyName + " works (uploads nothing)"))
                        .bounds(x + w - testW, y, testW, 20).build());
            }
        }
        y += 36;

        // ---- options
        int third = (w - 8) / 3;
        stripButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().uploadStripMetadata = !cfg().uploadStripMetadata;
                    cfg().save();
                    updateButtons();
                })
                .tooltip(Tips.of("Remove the coordinates, seed, server address and other "
                        + "details stored inside the screenshot from the uploaded copy. Your file is not changed."))
                .bounds(x, y, third, 20).build());
        copyButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().uploadCopyLink = !cfg().uploadCopyLink;
                    cfg().save();
                    updateButtons();
                })
                .tooltip(Tips.of("Put the link on the clipboard when the upload is done"))
                .bounds(x + third + 4, y, third, 20).build());
        askButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().uploadConfirm = !cfg().uploadConfirm;
                    cfg().save();
                    updateButtons();
                })
                .tooltip(Tips.of("Ask before every upload"))
                .bounds(x + 2 * (third + 4), y, w - 2 * (third + 4), 20).build());
        y += 24;

        boolean timed = host == UploadHost.IMGBB || host == UploadHost.LITTERBOX;
        int qualityW = timed ? half : w;
        qualityButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                    cfg().uploadSmaller = !cfg().uploadSmaller;
                    cfg().save();
                    updateButtons();
                })
                .tooltip(Tips.of(
                        "Smaller: sent as a 90% JPEG, about 6 times smaller, so uploads are much faster. "
                                + "Looks the same for screenshots and never includes the hidden details.\n"
                                + "Original: the exact PNG file. Your own file stays a PNG either way."))
                .bounds(x, y, qualityW, 20).build());
        expiryButton = null;
        if (host == UploadHost.IMGBB) {
            expiryButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                        expiry = (expiry + 1) % ModConfig.UPLOAD_EXPIRY_SECONDS.length;
                        updateButtons();
                    })
                    .tooltip(Tips.of(
                            "Let ImgBB delete uploads by itself after a while. The link stops working then."))
                    .bounds(x + half + 4, y, w - half - 4, 20).build());
        } else if (host == UploadHost.LITTERBOX) {
            expiryButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                        litterTime = (litterTime + 1) % CatboxClient.LITTERBOX_TIMES.length;
                        updateButtons();
                    })
                    .tooltip(Tips.of("How long Litterbox keeps each upload before deleting it"))
                    .bounds(x + half + 4, y, w - half - 4, 20).build());
        }
        optionsBottom = y + 20;

        int by = this.height - 28;
        boolean needsSaving = pendingUpload != null;
        doneButton = this.addRenderableWidget(Button.builder(Component.literal(needsSaving ? "Save & Upload" : "Done"),
                        b -> apply())
                .bounds(cx - 104, by, 100, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose())
                .bounds(cx + 4, by, 100, 20).build());

        if (keyBox != null) this.setFocused(keyBox);
        updateButtons();
    }

    private Button urlButton(String label, String url, String hint, int x, int y, int w) {
        return Button.builder(Component.literal(label), b -> SystemActions.async(() -> SystemActions.openUrl(url)))
                .tooltip(Tips.of("Opens " + url + " in your browser" + (hint != null ? ". " + hint : "")))
                .bounds(x, y, w, 20).build();
    }

    private boolean keyEmpty() {
        String k = key();
        return k == null || k.isBlank();
    }

    private boolean keyValid() {
        return host.looksLikeKey(key());
    }

    /** Can the settings be saved as they are (and a waiting upload go ahead)? */
    private boolean canSave() {
        if (!host.hasKey()) return true;
        if (keyValid()) return true;
        // an empty box: fine where the key is optional, or when nothing is waiting to upload
        return keyEmpty() && (!host.keyRequired() || pendingUpload == null);
    }

    private void updateButtons() {
        if (doneButton == null) return;
        if (testButton != null) testButton.active = keyValid();
        doneButton.active = canSave();
        ModConfig cfg = cfg();
        stripButton.setMessage(Component.literal("Hide details: " + (cfg.uploadStripMetadata || cfg.uploadSmaller ? "On" : "§eOff")));
        // a smaller (JPEG) upload never carries the details, so the switch only matters for originals
        stripButton.active = !cfg.uploadSmaller;
        qualityButton.setMessage(Component.literal("Quality: " + (cfg.uploadSmaller ? "Smaller (fast)" : "Original PNG")));
        copyButton.setMessage(Component.literal("Copy link: " + (cfg.uploadCopyLink ? "On" : "Off")));
        askButton.setMessage(Component.literal("Ask first: " + (cfg.uploadConfirm ? "On" : "Off")));
        if (expiryButton != null) {
            expiryButton.setMessage(Component.literal(host == UploadHost.LITTERBOX
                    ? "Delete after: " + CatboxClient.LITTERBOX_TIME_NAMES[litterTime]
                    : "Auto-delete: " + ModConfig.UPLOAD_EXPIRY_NAMES[expiry]));
        }
    }

    private void test() {
        if (!keyValid()) return;
        final UploadHost h = host;
        final String k = key().trim();
        final int token = ++testToken;
        status = "§7Asking " + h.label + "...";
        final Minecraft mc = this.minecraft;
        SystemActions.async(() -> {
            String result;
            try {
                if (h == UploadHost.IMGUR) {
                    ImgurClient.Credits c = ImgurClient.credits(k);
                    result = "§aThis Client ID works"
                            + (c.clientRemaining() >= 0 ? " (" + c.clientRemaining() + " of " + c.clientLimit() + " requests left today)" : "");
                } else {
                    ImgbbClient.check(k);
                    result = "§aThis API key works";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result = "§cCancelled";
            } catch (Exception e) {
                result = "§c" + e.getMessage();
            }
            final String r = result;
            mc.execute(() -> {
                if (token == testToken) status = r;
            });
        });
    }

    private void apply() {
        if (!canSave()) return;
        ModConfig cfg = cfg();
        for (UploadHost h : UploadHost.values()) {
            if (h.hasKey()) cfg.setUploadKey(h, keys.get(h));
        }
        cfg.uploadHost = host.id;
        cfg.uploadExpiry = expiry;
        cfg.litterboxTime = litterTime;
        cfg.save();
        GalleryCompat.setScreen(this.minecraft, parent);
        if (pendingUpload != null && (!host.keyRequired() || keyValid())) {
            pendingUpload.run();
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (GalleryCompat.isEnter(GalleryCompat.key(event)) && doneButton.active) {
            apply();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    /** The line under the key box: what the key (or its absence) means. */
    private String keyStatus() {
        if (status != null) return status;
        switch (host) {
            case LITTERBOX:
                return "§7Nothing to set up: just upload.";
            case CATBOX:
                if (keyEmpty()) return "§7Optional. Leave it empty to upload anonymously.";
                return keyValid() ? "§aUploads go to your Catbox account and can be deleted from chat."
                        : "§cA user hash has only letters and digits.";
            default:
                if (keyEmpty()) return "§7No " + host.keyName + ": uploading to " + host.label + " is off";
                return keyValid() ? "§7Click Test to check it" : "§cA " + host.keyName + " has only letters and digits";
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        super.extractRenderState(g);
        int cx = this.width / 2;
        int maxW = this.width - 20;
        GalleryCompat.centeredText(g, this.font, this.title.getString(), cx, 10, 0xFFFFFFFF, true);
        String banner = switch (host) {
            case CATBOX -> "Catbox: free, no account needed.";
            case LITTERBOX -> "Litterbox: free temporary uploads, no account needed.";
            case IMGBB -> pendingUpload != null ? "§eTo upload to ImgBB, you need a free account and your own API key."
                    : "ImgBB uses your own API key. Get one for free like this:";
            case IMGUR -> pendingUpload != null ? "§eTo upload to Imgur, you need your own Imgur Client ID."
                    : "Imgur uses your own Client ID.";
        };
        GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, banner, maxW), cx, 24, 0xFFDDDDDD, true);

        int w = Math.min(400, this.width - 20);
        int x = cx - w / 2;
        for (int i = 0; i < stepLines.size(); i++) {
            GalleryCompat.text(g, this.font, stepLines.get(i), x, stepsY + i * 11, 0xFFBBBBBB, false);
        }

        int y = host.hasKey() ? boxY + 24 : boxY + 6;
        GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, keyStatus(), maxW), cx, y, 0xFFFFFFFF, false);

        int noteY = this.height - 28 - 14;
        if (noteY >= optionsBottom + 4) { // only where there is room for it
            GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, "Anyone with the link can see an upload.", maxW),
                    cx, noteY, 0xFF808080, false);
        }
    }
}
