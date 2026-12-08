package com.shutterbug.gallery;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.metadata.PngText;
import com.shutterbug.upload.CatboxClient;
import com.shutterbug.upload.ImageShrink;
import com.shutterbug.upload.ImgbbClient;
import com.shutterbug.upload.ImgurClient;
import com.shutterbug.upload.UploadHistory;
import com.shutterbug.upload.UploadHost;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Uploading screenshots to ImgBB or Imgur, shared by the chat link, the viewer and the gallery menu.
 *
 * Without a key the upload settings page opens with instructions instead (and uploads afterwards).
 * The result always ends up in chat with the link, a copy link and a delete link; screens that started the
 * upload also get a short status line.
 */
public final class Uploads {
    /** The upload behind each [Delete] chat link, so an old message never deletes a newer upload. */
    private static final Map<Integer, UploadHistory.Entry> DELETE_LINKS = new LinkedHashMap<>();
    private static final int MAX_DELETE_LINKS = 100;

    private Uploads() {}

    private static UploadHost host() {
        ModConfig cfg = Shutterbug.config;
        return cfg != null ? cfg.uploadHost() : UploadHost.CATBOX;
    }

    /** True if uploading to this site can start: it needs no key, or the player has set theirs. */
    private static boolean ready(UploadHost host) {
        return !host.keyRequired() || key(host) != null;
    }

    /** Catbox without a user hash: the upload can never be deleted. */
    private static boolean anonymousCatbox(UploadHost host) {
        return host == UploadHost.CATBOX && key(UploadHost.CATBOX) == null;
    }

    /** The warning shown before anonymous Catbox uploads. */
    private static void addCatboxWarning(List<String> lines, boolean several) {
        lines.add("\u00a7eAnonymous Catbox uploads are permanent: " + (several ? "they" : "it") + " cannot be deleted");
        lines.add("\u00a7eand stay" + (several ? "" : "s") + " online until nobody has viewed " + (several ? "them" : "it")
                + " for 2 years.");
        lines.add("\u00a77Add your Catbox user hash in the upload settings to be able to delete uploads,");
        lines.add("\u00a77or use Litterbox, which deletes them by itself.");
    }

    /** Remembers that the player saw and accepted the Catbox warning (after that, "Ask first" decides). */
    private static void catboxWarningAccepted() {
        ModConfig cfg = Shutterbug.config;
        if (cfg != null && !cfg.catboxWarned) {
            cfg.catboxWarned = true;
            cfg.save();
        }
    }

    /** The name of the site uploads currently go to, for labels. */
    public static String hostName() {
        return host().label;
    }

    /** The player's key for a site, or null if there is none (or it cannot be right). */
    private static String key(UploadHost host) {
        ModConfig cfg = Shutterbug.config;
        String k = cfg != null ? cfg.uploadKey(host) : null;
        return host.looksLikeKey(k) ? k.trim() : null;
    }

    /** Where a dialog should go afterwards: back to the screen it came from, or to the game. */
    private static Screen back(Screen parent) {
        return parent != null ? parent : DialogScreen.toGame();
    }

    /**
     * Starts an upload of file. parent is the screen to come back to (null = the game); status gets progress
     * messages for a screen (null when started from chat, then progress goes to chat).
     */
    public static void upload(Minecraft mc, Path file, Screen parent, ScreenshotActions.Status status) {
        UploadHost host = host();
        if (!ready(host)) {
            GalleryCompat.setScreen(mc, UploadSettingsScreen.needKey(parent, () -> upload(mc, file, parent, status)));
            return;
        }
        String name = file.getFileName().toString();
        ModConfig cfg = Shutterbug.config;
        UploadHistory.Entry previous = UploadHistory.current(file);
        if (previous != null) {
            boolean copy = cfg == null || cfg.uploadCopyLink;
            if (copy) mc.keyboardHandler.setClipboard(previous.link);
            GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Already on " + previous.host().label,
                    List.of(name, previous.link, copy ? "The link was copied to the clipboard." : "Upload it again anyway?"),
                    "Upload Again", input -> {
                        send(mc, file, status);
                        return back(parent);
                    }));
            return;
        }
        boolean anonymous = anonymousCatbox(host);
        // the Catbox warning is shown at least once, even with "Ask first" off
        if (cfg == null || cfg.uploadConfirm || (anonymous && !cfg.catboxWarned)) {
            List<String> lines = new ArrayList<>();
            lines.add(name);
            lines.add("Anyone with the link will be able to see it.");
            if (SystemActions.isPng(file)) lines.add(detailsLine());
            String expiry = expiryLine(host, false);
            if (expiry != null) lines.add(expiry);
            if (anonymous) addCatboxWarning(lines, false);
            GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Upload to " + host.label + "?", lines, "Upload", input -> {
                if (anonymous) catboxWarningAccepted();
                send(mc, file, status);
                return back(parent);
            }));
            return;
        }
        send(mc, file, status);
    }

    private static long expirySeconds(UploadHost host) {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null) return 0;
        return switch (host) {
            case IMGBB -> ModConfig.UPLOAD_EXPIRY_SECONDS[cfg.uploadExpiry];
            case LITTERBOX -> CatboxClient.LITTERBOX_SECONDS[cfg.litterboxTime];
            default -> 0;
        };
    }

    /** "ImgBB deletes it by itself after 1 day." or null when it stays. */
    private static String expiryLine(UploadHost host, boolean several) {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null || expirySeconds(host) <= 0) return null;
        String after = host == UploadHost.LITTERBOX
                ? "after " + CatboxClient.LITTERBOX_TIME_NAMES[cfg.litterboxTime]
                : ModConfig.UPLOAD_EXPIRY_NAMES[cfg.uploadExpiry].toLowerCase();
        return host.label + " deletes " + (several ? "them" : "it") + " by itself " + after + ".";
    }

    /** What a finished upload left behind, whichever site it went to. */
    private record Result(String link, String deleteHash, String deleteUrl, long expires) {}

    private static void send(Minecraft mc, Path file, ScreenshotActions.Status status) {
        final UploadHost host = host();
        final String key = key(host);
        if (!ready(host)) return;
        progress(status, "Uploading to " + host.label + "...", false);
        // screens show how far it got; chat only gets the start and the result
        final IntConsumer percent = status == null ? null : p -> {
            if (p % 10 != 0) return;
            String text = p >= 100 ? "Sent, waiting for " + host.label + "..." : "Uploading to " + host.label + "... " + p + "%";
            mc.execute(() -> status.report(text, false));
        };
        SystemActions.async(() -> {
            Result result = null;
            String error = null;
            try {
                result = uploadFile(host, key, file, percent);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error = "Upload cancelled";
            } catch (Exception e) {
                error = errorText(file, e);
            }
            final Result r = result;
            final String err = error;
            mc.execute(() -> finished(mc, file, host, status, r, err));
        });
    }

    /** How the confirm dialogs describe what is sent along. */
    private static String detailsLine() {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null || cfg.uploadSmaller) {
            return "Sent as a smaller JPEG, without the hidden details (coordinates, seed, ...).";
        }
        return cfg.uploadStripMetadata ? "Hidden details (coordinates, seed, ...) are removed first."
                : "§eHidden details (coordinates, seed, ...) are included!";
    }

    /**
     * Reads, shrinks (or strips) and uploads one file. Blocks; call from a background thread.
     * percent (may be null) gets 0..100 as it goes out.
     */
    private static Result uploadFile(UploadHost host, String key, Path file, IntConsumer percent)
            throws IOException, InterruptedException {
        ModConfig cfg = Shutterbug.config;
        boolean strip = cfg == null || cfg.uploadStripMetadata;
        boolean smaller = cfg == null || cfg.uploadSmaller;
        byte[] bytes = Files.readAllBytes(file);
        boolean jpeg = !PngText.isPng(bytes);
        if (!jpeg && smaller) {
            byte[] small = ImageShrink.toJpeg(bytes);
            if (small != null && small.length < bytes.length) {
                bytes = small;
                jpeg = true;
            }
        }
        if (!jpeg && strip) bytes = PngText.withoutText(bytes);
        switch (host) {
            case IMGUR -> {
                ImgurClient.Uploaded up = ImgurClient.upload(key, bytes, jpeg, percent);
                return new Result(up.link(), up.deleteHash(), null, 0);
            }
            case CATBOX -> {
                String link = CatboxClient.upload(key, bytes, jpeg, percent);
                // only uploads tied to an account (user hash) can be deleted again, by their file name
                return new Result(link, key != null ? CatboxClient.fileName(link) : null, null, 0);
            }
            case LITTERBOX -> {
                long sentAt = System.currentTimeMillis();
                int time = cfg != null ? cfg.litterboxTime : 2;
                String link = CatboxClient.uploadTemporary(bytes, jpeg, time, percent);
                return new Result(link, null, null, sentAt + CatboxClient.LITTERBOX_SECONDS[time] * 1000);
            }
            default -> {
                ImgbbClient.Uploaded up = ImgbbClient.upload(key, bytes, jpeg, expirySeconds(host), percent);
                return new Result(up.link(), null, up.deleteUrl(), up.expiresAt());
            }
        }
    }

    private static String errorText(Path file, Exception e) {
        if (e instanceof java.nio.file.NoSuchFileException) return file.getFileName() + " no longer exists";
        return e.getMessage() != null ? e.getMessage() : "Upload failed";
    }

    // ================================================================== several at once

    /**
     * Uploads several files one after another (the gallery's selection). Files that are already uploaded and
     * unchanged keep their link. Each upload gets its usual chat message; at the end all links are copied together.
     */
    public static void uploadMany(Minecraft mc, List<Path> files, Screen parent, ScreenshotActions.Status status) {
        if (files.isEmpty()) return;
        if (files.size() == 1) {
            upload(mc, files.get(0), parent, status);
            return;
        }
        UploadHost host = host();
        if (!ready(host)) {
            GalleryCompat.setScreen(mc, UploadSettingsScreen.needKey(parent, () -> uploadMany(mc, files, parent, status)));
            return;
        }
        ModConfig cfg = Shutterbug.config;
        boolean anonymous = anonymousCatbox(host);
        if (cfg == null || cfg.uploadConfirm || (anonymous && !cfg.catboxWarned)) {
            int already = 0;
            boolean anyPng = false;
            for (Path f : files) {
                if (UploadHistory.current(f) != null) already++;
                if (SystemActions.isPng(f)) anyPng = true;
            }
            List<String> lines = new ArrayList<>();
            lines.add("Anyone with the links will be able to see them.");
            if (anyPng) lines.add(detailsLine());
            if (already > 0) {
                lines.add(already + (already == 1 ? " is" : " are") + " already uploaded and keep" + (already == 1 ? "s" : "")
                        + " the link.");
            }
            String expiry = expiryLine(host, true);
            if (expiry != null) lines.add(expiry);
            if (anonymous) addCatboxWarning(lines, true);
            GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Upload " + files.size() + " screenshots to " + host.label + "?",
                    lines, "Upload All", input -> {
                        if (anonymous) catboxWarningAccepted();
                        sendMany(mc, List.copyOf(files), status);
                        return back(parent);
                    }));
            return;
        }
        sendMany(mc, List.copyOf(files), status);
    }

    private static void sendMany(Minecraft mc, List<Path> files, ScreenshotActions.Status status) {
        final UploadHost host = host();
        final String key = key(host);
        if (!ready(host)) return;
        final int total = files.size();
        progress(status, "Uploading " + total + " screenshots to " + host.label + "...", false);
        SystemActions.async(() -> {
            List<String> links = new ArrayList<>();
            int failed = 0;
            for (int i = 0; i < total; i++) {
                Path file = files.get(i);
                final int n = i + 1;
                UploadHistory.Entry previous = UploadHistory.current(file);
                if (previous != null) {
                    links.add(previous.link);
                    continue;
                }
                final IntConsumer percent = status == null ? null : p -> {
                    if (p % 25 != 0) return;
                    String text = "Uploading " + n + " of " + total + "... " + p + "%";
                    mc.execute(() -> status.report(text, false));
                };
                if (status != null) mc.execute(() -> status.report("Uploading " + n + " of " + total + "...", false));
                try {
                    Result r = uploadFile(host, key, file, percent);
                    links.add(r.link());
                    mc.execute(() -> {
                        UploadHistory.Entry entry = UploadHistory.put(file, host, r.link(), r.deleteHash(),
                                r.deleteUrl(), r.expires());
                        ScreenshotActions.chat(uploadedMessage(file, entry, false));
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failed += total - i;
                    break;
                } catch (Exception e) {
                    failed++;
                    String err = errorText(file, e);
                    mc.execute(() -> ScreenshotActions.chat(Component.literal("Could not upload " + file.getFileName() + ": " + err)
                            .withStyle(ChatFormatting.RED)));
                }
            }
            final int fails = failed;
            mc.execute(() -> manyFinished(mc, host, status, links, fails));
        });
    }

    private static void manyFinished(Minecraft mc, UploadHost host, ScreenshotActions.Status status,
                                     List<String> links, int failed) {
        ModConfig cfg = Shutterbug.config;
        boolean copy = (cfg == null || cfg.uploadCopyLink) && !links.isEmpty();
        if (copy) mc.keyboardHandler.setClipboard(String.join("\n", links));
        String text = (links.size() == 1 ? "1 screenshot is" : links.size() + " screenshots are") + " on " + host.label
                + (failed > 0 ? ", " + failed + " failed" : "")
                + (copy ? (links.size() == 1 ? " - link copied" : " - all links copied") : "");
        if (status != null) status.report(text, failed > 0);
        ScreenshotActions.chat(Component.literal(text).withStyle(failed > 0 ? ChatFormatting.GOLD : ChatFormatting.GRAY));
    }

    private static void finished(Minecraft mc, Path file, UploadHost host, ScreenshotActions.Status status,
                                 Result result, String error) {
        if (result == null) {
            String message = "Upload failed: " + error;
            if (status != null) status.report(message, true);
            ScreenshotActions.chat(Component.literal(message).withStyle(ChatFormatting.RED));
            return;
        }
        UploadHistory.Entry entry = UploadHistory.put(file, host, result.link(), result.deleteHash(),
                result.deleteUrl(), result.expires());
        ModConfig cfg = Shutterbug.config;
        boolean copy = cfg == null || cfg.uploadCopyLink;
        if (copy) mc.keyboardHandler.setClipboard(result.link());
        String done = "Uploaded to " + host.label;
        if (status != null) status.report(copy ? done + ", link copied" : done, false);
        ScreenshotActions.chat(uploadedMessage(file, entry, copy));
    }

    private static void progress(ScreenshotActions.Status status, String text, boolean error) {
        if (status != null) {
            status.report(text, error);
        } else {
            ScreenshotActions.chat(Component.literal(text).withStyle(error ? ChatFormatting.RED : ChatFormatting.GRAY));
        }
    }

    private static Component uploadedMessage(Path file, UploadHistory.Entry entry, boolean copied) {
        String link = entry.link;
        String site = entry.host().label;
        int id = ScreenshotActions.register(file);
        DELETE_LINKS.put(id, entry);
        while (DELETE_LINKS.size() > MAX_DELETE_LINKS) {
            DELETE_LINKS.remove(DELETE_LINKS.keySet().iterator().next());
        }
        MutableComponent msg = Component.literal("Uploaded " + file.getFileName() + " to " + site + ": ").withStyle(ChatFormatting.GRAY);
        msg.append(Component.literal(link).withStyle(s -> s
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.OpenUrl(URI.create(link)))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Open in your browser")))));
        msg.append(Component.literal("  "));
        msg.append(Component.literal("[Copy Link]").withStyle(s -> s
                .withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent.CopyToClipboard(link))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(copied
                        ? "Already on your clipboard - click to copy it again" : "Copy the link")))));
        if (entry.host() == UploadHost.CATBOX && entry.deleteHash == null) {
            msg.append(Component.literal(" (permanent)").withStyle(s -> s
                    .withColor(ChatFormatting.YELLOW)
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                            "Uploaded without a Catbox account, so it cannot be deleted. It stays online until "
                                    + "nobody has viewed it for 2 years.")))));
        } else if (entry.host() == UploadHost.LITTERBOX && entry.expires > 0) {
            String when = java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm")
                    .format(java.time.Instant.ofEpochMilli(entry.expires).atZone(java.time.ZoneId.systemDefault()));
            msg.append(Component.literal(" (gone " + when + ")").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (entry.deleteHash != null || entry.deleteUrl != null) {
            msg.append(Component.literal(" "));
            msg.append(ScreenshotActions.link("Delete from " + site, ChatFormatting.RED, id, ScreenshotActions.UNUPLOAD,
                    entry.deleteUrl != null
                            ? "Open " + site + "'s delete page for this image (asks first). Your screenshot file stays."
                            : "Remove the image from " + site + " (asks first). Your screenshot file stays."));
        }
        return msg;
    }

    // ================================================================== removing an upload

    /** Asks, then deletes the upload behind a chat link (Imgur: right away; ImgBB: on its delete page). */
    static void confirmDeleteUpload(Minecraft mc, int linkId, Path file, Screen parent) {
        UploadHistory.Entry entry = DELETE_LINKS.get(linkId);
        if (entry == null) {
            ScreenshotActions.chat(Component.literal("That upload was already removed").withStyle(ChatFormatting.GRAY));
            return;
        }
        UploadHost host = entry.host();
        if (entry.deleteUrl != null) {
            GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Delete from " + host.label + "?",
                    List.of(entry.link, "This opens " + host.label + "'s delete page in your browser.",
                            "Confirm there to remove it. Your screenshot file stays."), "Open Delete Page", input -> {
                        String url = entry.deleteUrl;
                        SystemActions.async(() -> SystemActions.openUrl(url));
                        DELETE_LINKS.remove(linkId);
                        UploadHistory.remove(file, entry.link);
                        return back(parent);
                    }));
            return;
        }
        if (key(host) == null) {
            ScreenshotActions.chat(Component.literal("Deleting from " + host.label + " needs your " + host.label + " "
                    + host.keyName + " - add it in the upload settings (/shutterbug upload)").withStyle(ChatFormatting.RED));
            return;
        }
        GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Delete from " + host.label + "?",
                List.of(entry.link, "The link will stop working. Your screenshot file stays."), "Delete", input -> {
                    deleteUpload(mc, linkId, file, entry);
                    return back(parent);
                }));
    }

    /** Removes an Imgur or Catbox upload through the site's API. */
    private static void deleteUpload(Minecraft mc, int linkId, Path file, UploadHistory.Entry entry) {
        final UploadHost host = entry.host();
        final String id = key(host);
        if (id == null) return;
        final String site = host.label;
        SystemActions.async(() -> {
            String error = null;
            try {
                if (host == UploadHost.CATBOX) {
                    CatboxClient.delete(id, entry.deleteHash);
                } else {
                    ImgurClient.delete(id, entry.deleteHash);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error = "cancelled";
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : "failed";
            }
            final String err = error;
            mc.execute(() -> {
                if (err == null) {
                    DELETE_LINKS.remove(linkId);
                    UploadHistory.remove(file, entry.link);
                    ScreenshotActions.chat(Component.literal("Deleted from " + site + ": " + entry.link).withStyle(ChatFormatting.GRAY));
                } else {
                    ScreenshotActions.chat(Component.literal("Could not delete from " + site + ": " + err).withStyle(ChatFormatting.RED));
                }
            });
        });
    }
}
