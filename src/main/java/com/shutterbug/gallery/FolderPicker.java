package com.shutterbug.gallery;

import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * The operating system's own "choose a folder" window, through SDL (which Minecraft already uses for its window).
 * The answer can arrive on another thread, so the result is handed back on the main thread.
 */
final class FolderPicker {
    private FolderPicker() {}

    /**
     * Opens the folder picker. onPicked gets the chosen folder, or null if the player cancelled.
     * Returns false if no picker could be shown at all.
     */
    static boolean pick(Minecraft mc, Path start, Consumer<Path> onPicked) {
        SDL_DialogFileCallback[] holder = new SDL_DialogFileCallback[1];
        try {
            holder[0] = SDL_DialogFileCallback.create((userdata, filelist, filter) -> {
                Path picked = null;
                try {
                    if (filelist != 0) {
                        long first = MemoryUtil.memGetAddress(filelist);
                        if (first != 0) picked = Path.of(MemoryUtil.memUTF8(first));
                    }
                } catch (Exception ignored) {
                    // unreadable answer: treat as cancelled
                }
                final Path result = picked;
                mc.execute(() -> {
                    // freed here, after SDL has finished calling it
                    holder[0].free();
                    onPicked.accept(result);
                });
            });
            String startAt = start != null ? start.toAbsolutePath().toString() : null;
            SDLDialog.SDL_ShowOpenFolderDialog(holder[0], 0L, mc.getWindow().handle(), startAt, false);
            return true;
        } catch (Throwable t) {
            LoggerFactory.getLogger("shutterbug").warn("Could not open the folder picker", t);
            if (holder[0] != null) holder[0].free();
            return false;
        }
    }
}
