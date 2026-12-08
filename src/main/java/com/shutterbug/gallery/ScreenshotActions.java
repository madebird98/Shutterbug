package com.shutterbug.gallery;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.metadata.ScreenshotMetadata;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Things you can do with a single screenshot file, shared by the "screenshot saved" chat message
 * and the gallery's right-click menu.
 *
 * The chat links run "/shutterbug shot <id> <action>". The id only exists for screenshots this
 * game session saved, so a server cannot point the links at arbitrary files; delete always asks first.
 */
public final class ScreenshotActions {
    public static final String COPY = "copy";
    public static final String DELETE = "delete";
    public static final String VIEW = "view";
    public static final String FOLDER = "folder";
    public static final String EDIT = "edit";
    public static final String UPLOAD = "upload";
    public static final String UNUPLOAD = "unupload";
    public static final List<String> ACTIONS = List.of(COPY, DELETE, VIEW, FOLDER, EDIT, UPLOAD, UNUPLOAD);

    private static final int MAX_LINKS = 200;
    private static final Map<Integer, Path> LINKS = new LinkedHashMap<>();
    private static int nextId = 1;

    /** Work that must wait until the chat screen has finished handling a click (it re-opens itself). */
    private static final Queue<Runnable> NEXT_TICK = new ConcurrentLinkedQueue<>();

    private ScreenshotActions() {}

    /** Runs something on the next client tick (after the current screen has finished handling input). */
    public static void runNextTick(Runnable r) {
        NEXT_TICK.add(r);
    }

    /** Called every client tick. */
    public static void tick() {
        Runnable r;
        while ((r = NEXT_TICK.poll()) != null) {
            r.run();
        }
    }

    // ================================================================== screenshot saved hook

    /**
     * Wraps vanilla's "screenshot saved / failed" message callback.
     *
     * This method itself runs on the client thread the moment the screenshot is requested, so that is where the
     * metadata (position, day, ...) is captured. The returned callback runs later on the IO thread, right after
     * the file was written: it adds the metadata to the file, swaps the success message for our own (if enabled)
     * and starts the preview. Anything else passes through.
     */
    public static Consumer<Component> wrapSavedMessage(Consumer<Component> original) {
        final var fields = ScreenshotMetadata.fieldsHere();
        final Map<String, String> metadata = fields != null ? ScreenshotMetadata.capture(fields) : null;
        return message -> {
            Path file = savedFile(message);
            if (file == null) {
                original.accept(message);
                return;
            }
            if (metadata != null && SystemActions.isPng(file)) {
                ScreenshotMetadata.write(file, metadata);
            }
            ModConfig cfg = Shutterbug.config;
            boolean enhanced = cfg == null || cfg.enhancedChatMessage;
            boolean copy = cfg != null && cfg.copyOnCapture;
            original.accept(enhanced ? savedMessage(file, copy ? "Screenshot saved and copied: " : "Screenshot saved: ") : message);
            Minecraft.getInstance().execute(() -> {
                ScreenshotPreview.show(file);
                com.shutterbug.capture.ShutterSound.play(); // saved: the sound comes with the preview
            });
            if (copy) {
                // its own thread: copying starts a short helper program, which must not hold up the game
                SystemActions.async(() -> {
                    String error = SystemActions.copyImage(file);
                    if (error != null) {
                        Minecraft.getInstance().execute(() -> chat(Component.literal("Could not copy the screenshot: " + error)
                                .withStyle(ChatFormatting.RED)));
                    }
                });
            }
        };
    }

    /** Pulls the saved file out of vanilla's "Saved screenshot as %s" message (the file name has an open-file link). */
    private static Path savedFile(Component message) {
        if (!(message.getContents() instanceof TranslatableContents t) || !"screenshot.success".equals(t.getKey())) {
            return null;
        }
        for (Object arg : t.getArgs()) {
            if (arg instanceof Component c && c.getStyle().getClickEvent() instanceof ClickEvent.OpenFile open) {
                return open.file().toPath().toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static Component savedMessage(Path file, String prefix) {
        int id = register(file);
        String name = file.getFileName().toString();
        String folder = relativeFolder(file);

        MutableComponent msg = Component.literal(prefix).withStyle(ChatFormatting.GRAY);
        msg.append(Component.literal(name).withStyle(s -> s
                .withColor(ChatFormatting.WHITE)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.OpenFile(file.toFile()))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                        (folder.isEmpty() ? "" : "Folder: " + folder + "\n") + "Click to open in your image app")))));
        msg.append(Component.literal("  "));
        msg.append(link("Copy", ChatFormatting.AQUA, id, COPY, "Copy the image to the clipboard"));
        msg.append(Component.literal(" "));
        msg.append(link("Delete", ChatFormatting.RED, id, DELETE, "Delete this screenshot (asks first)"));
        msg.append(Component.literal(" "));
        msg.append(link("View", ChatFormatting.GREEN, id, VIEW, "Open in the screenshot viewer"));
        msg.append(Component.literal(" "));
        msg.append(link("Edit", ChatFormatting.LIGHT_PURPLE, id, EDIT, "Crop or draw on this screenshot"));
        msg.append(Component.literal(" "));
        msg.append(link("Folder", ChatFormatting.YELLOW, id, FOLDER, "Show the file in its folder"));
        msg.append(Component.literal(" "));
        msg.append(link("Upload", ChatFormatting.GOLD, id, UPLOAD, "Upload to " + Uploads.hostName() + " and copy the link"));
        return msg;
    }

    static Component link(String label, ChatFormatting color, int id, String action, String hover) {
        return Component.literal("[" + label + "]").withStyle(s -> s
                .withColor(color)
                .withClickEvent(new ClickEvent.RunCommand("/shutterbug shot " + id + " " + action))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
    }

    static synchronized int register(Path file) {
        int id = nextId++;
        LINKS.put(id, file);
        while (LINKS.size() > MAX_LINKS) {
            LINKS.remove(LINKS.keySet().iterator().next());
        }
        return id;
    }

    private static synchronized Path lookup(int id) {
        return LINKS.get(id);
    }

    private static String relativeFolder(Path file) {
        try {
            Path dir = ScreenshotScanner.screenshotsDir().toAbsolutePath().normalize();
            Path parent = file.getParent();
            if (parent != null && parent.startsWith(dir)) {
                return dir.relativize(parent).toString().replace('\\', '/');
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    // ================================================================== chat link command

    /** Runs a chat link. Called from the client command, so the real work waits for the next tick. */
    public static void runLink(int id, String action) {
        NEXT_TICK.add(() -> performLink(id, action));
    }

    private static void performLink(int id, String action) {
        Minecraft mc = Minecraft.getInstance();
        Path file = lookup(id);
        if (file == null) {
            chat(Component.literal("That screenshot link is no longer available").withStyle(ChatFormatting.RED));
            return;
        }
        if (action.equals(UNUPLOAD)) {
            // the local file does not matter for removing the uploaded copy
            Uploads.confirmDeleteUpload(mc, id, file, screenToReturnTo(mc));
            return;
        }
        if (!Files.isRegularFile(file)) {
            chat(Component.literal(file.getFileName() + " no longer exists").withStyle(ChatFormatting.RED));
            return;
        }
        switch (action) {
            case COPY -> copyImage(mc, file, (text, error) ->
                    chat(Component.literal(text).withStyle(error ? ChatFormatting.RED : ChatFormatting.GREEN)));
            case DELETE -> confirmDelete(mc, file);
            case VIEW -> GalleryScreen.openViewerFor(mc, file);
            case FOLDER -> showInFolder(file);
            case UPLOAD -> Uploads.upload(mc, file, screenToReturnTo(mc), null);
            case EDIT -> {
                Screen back = screenToReturnTo(mc);
                EditorScreen.open(mc, file, back, (saved, overwrote) -> {
                    chat(savedMessage(saved, overwrote ? "Edited screenshot saved: " : "Edited copy saved: "));
                    // show the result, like the viewer's own Edit button does; closing the viewer goes back
                    return GalleryScreen.viewerFor(back, saved);
                });
            }
            default -> { }
        }
    }

    private static void confirmDelete(Minecraft mc, Path file) {
        Screen parent = screenToReturnTo(mc);
        String name = file.getFileName().toString();
        GalleryCompat.setScreen(mc, DialogScreen.confirm(parent, "Delete this screenshot?",
                List.of(name, deleteNote(1)), "Delete", input -> {
                    if (deleteToTrash()) {
                        forgetThumbnail(file);
                        SystemActions.async(() -> {
                            boolean moved = SystemActions.moveToTrash(List.of(file)).isEmpty();
                            mc.execute(() -> {
                                if (moved) Favorites.removed(List.of(file)); // as the gallery does
                                chat(moved
                                        ? Component.literal("Moved " + name + " to the " + SystemActions.trashName()).withStyle(ChatFormatting.GRAY)
                                        : Component.literal("Could not move " + name + " to the " + SystemActions.trashName()).withStyle(ChatFormatting.RED));
                            });
                        });
                        return null;
                    }
                    String error = delete(file);
                    if (error == null) {
                        Favorites.removed(List.of(file)); // as the gallery does
                        chat(Component.literal("Deleted " + name).withStyle(ChatFormatting.GRAY));
                    } else {
                        chat(Component.literal(error).withStyle(ChatFormatting.RED));
                    }
                    return null;
                }));
    }

    /** Deleting in the mod sends screenshots to the system trash (the setting). */
    static boolean deleteToTrash() {
        return Shutterbug.config == null || Shutterbug.config.deleteToTrash;
    }

    /** The line under "Delete ...?" saying where the screenshots go. */
    static String deleteNote(int count) {
        if (deleteToTrash()) {
            return (count == 1 ? "It goes" : "They go") + " to the " + SystemActions.trashName() + ", where you can restore "
                    + (count == 1 ? "it." : "them.");
        }
        return "This cannot be undone.";
    }

    static void forgetThumbnail(Path file) {
        try {
            if (Files.isRegularFile(file)) {
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
                ThumbnailCache.forget(new ScreenshotEntry(file, "", attrs.size(), attrs.lastModifiedTime().toMillis()));
            }
        } catch (IOException ignored) {
            // no thumbnail to drop
        }
    }

    /** Chat links are clicked with the chat open; afterwards go back to the game, not to the chat. */
    static Screen screenToReturnTo(Minecraft mc) {
        Screen current = GalleryCompat.currentScreen(mc);
        return current instanceof ChatScreen ? null : current;
    }

    // ================================================================== shared actions

    public interface Status {
        void report(String text, boolean error);
    }

    /** Copies the image to the clipboard in the background; the result is reported on the main thread. */
    public static void copyImage(Minecraft mc, Path file, Status status) {
        SystemActions.async(() -> {
            String error = SystemActions.copyImage(file);
            mc.execute(() -> status.report(error == null ? "Copied image to clipboard" : error, error != null));
        });
    }

    public static void copyPath(Minecraft mc, Path file) {
        mc.keyboardHandler.setClipboard(file.toAbsolutePath().toString());
    }

    public static void showInFolder(Path file) {
        SystemActions.async(() -> SystemActions.reveal(file));
    }

    public static void openInDefaultApp(Path file) {
        SystemActions.async(() -> SystemActions.open(file));
    }

    /** Deletes the file and drops its cached thumbnail. Returns null on success or an error message. */
    public static String delete(Path file) {
        try {
            if (Files.isRegularFile(file)) {
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
                ThumbnailCache.forget(new ScreenshotEntry(file, "", attrs.size(), attrs.lastModifiedTime().toMillis()));
            }
            Files.deleteIfExists(file);
            return null;
        } catch (IOException e) {
            return "Could not delete " + file.getFileName();
        }
    }

    /** Posts a chat line from any package (on the main thread). */
    public static void post(Component message) {
        chat(message);
    }

    /** A file this mod saved itself (panoramas): the usual chat message with links, and the preview. */
    public static void announce(Path file, String prefix) {
        ModConfig cfg = Shutterbug.config;
        boolean enhanced = cfg == null || cfg.enhancedChatMessage;
        chat(enhanced ? savedMessage(file, prefix) : Component.literal(prefix + file.getFileName()));
        ScreenshotPreview.show(file);
        com.shutterbug.capture.ShutterSound.play(); // saved: the sound comes with the preview
    }

    static void chat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.getChat().addClientSystemMessage(message);
        }
    }
}
