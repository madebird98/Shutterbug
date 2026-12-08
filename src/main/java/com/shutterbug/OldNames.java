package com.shutterbug;

import com.shutterbug.metadata.FileWrite;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Before the mod was called Shutterbug, its files were named after "screenshotmod". On the first start after the
 * rename they are moved to the new names, so settings, upload history, thumbnails and key bindings carry over.
 * A file is only moved when nothing is there under the new name yet, so this never overwrites anything.
 */
final class OldNames {
    private static final Logger LOG = LoggerFactory.getLogger("shutterbug");

    private OldNames() {}

    /** Runs before anything reads these files: the settings, and the game's options (read after mods start). */
    static void moveOver() {
        Path config = FabricLoader.getInstance().getConfigDir();
        Path game = FabricLoader.getInstance().getGameDir();
        move(config.resolve("screenshotmod.json"), config.resolve("shutterbug.json"));
        move(config.resolve("screenshotmod-uploads.json"), config.resolve("shutterbug-uploads.json"));
        move(game.resolve("screenshotmod_cache"), game.resolve("shutterbug_cache"));
        renameKeys(game.resolve("options.txt"));
    }

    private static void move(Path from, Path to) {
        if (!Files.exists(from) || Files.exists(to)) return;
        try {
            Files.move(from, to);
            LOG.info("Moved {} to {}", from.getFileName(), to.getFileName());
        } catch (IOException e) {
            LOG.warn("Could not move {} to {}", from, to, e);
        }
    }

    /** Key bindings are saved in options.txt by name: key_key.screenshotmod.* becomes key_key.shutterbug.*. */
    private static void renameKeys(Path options) {
        if (!Files.isRegularFile(options)) return;
        try {
            String text = Files.readString(options, StandardCharsets.UTF_8);
            if (!text.contains("key_key.screenshotmod.") || text.contains("key_key.shutterbug.")) return;
            String renamed = text.replace("key_key.screenshotmod.", "key_key.shutterbug.");
            FileWrite.replace(options, renamed.getBytes(StandardCharsets.UTF_8));
            LOG.info("Kept the key bindings from before the rename to Shutterbug");
        } catch (IOException e) {
            LOG.warn("Could not keep the old key bindings", e);
        }
    }
}
