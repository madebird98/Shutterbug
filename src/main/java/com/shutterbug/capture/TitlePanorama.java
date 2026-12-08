package com.shutterbug.capture;

import com.mojang.blaze3d.platform.NativeImage;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.CubemapTextureProvider;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;

import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One of your panoramas as the title screen background. The game builds the background from six pictures,
 * textures/gui/title/background/panorama_0.png ... _5.png; while a panorama is chosen, CubeMapTextureMixin
 * hands it these six faces instead, cut out of the 360 degree picture. Nothing is written to disk and no
 * resource pack is needed; with no panorama chosen (or the file gone) the game's own background is used.
 */
public final class TitlePanorama {
    public static final Identifier LOCATION = Identifier.withDefaultNamespace("textures/gui/title/background/panorama");
    private static final String FACE_PREFIX = "textures/gui/title/background/panorama_";
    private static final int MAX_FACE = 1024; // like the game's own

    private static SoftReference<Faces> cache = new SoftReference<>(null);

    private record Faces(String key, int size, int[][] pixels) {}

    private TitlePanorama() {}

    /** The chosen panorama file, or null. */
    public static Path chosen() {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null || cfg.titlePanorama == null) return null;
        try {
            Path p = Path.of(cfg.titlePanorama);
            return Files.isRegularFile(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isChosen(Path file) {
        ModConfig cfg = Shutterbug.config;
        return cfg != null && cfg.titlePanorama != null
                && cfg.titlePanorama.equals(file.toAbsolutePath().normalize().toString());
    }

    /** Uses this panorama (or the game's own with null) and shows it right away. Main thread. */
    public static void choose(Minecraft mc, Path file) {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null) return;
        cfg.titlePanorama = file != null ? file.toAbsolutePath().normalize().toString() : null;
        cfg.save();
        cache = new SoftReference<>(null);
        // load the background again: the mixin now answers with the new faces (or lets the game's through)
        mc.getTextureManager().registerProvider(LOCATION, new CubemapTextureProvider());
        // and load it now: loading it when it is first drawn would upload it in the middle of drawing, which 26.4
        // does not allow
        mc.getTextureManager().getTexture(LOCATION);
    }

    /** One face of the chosen panorama for the game's texture loader, or null to load the game's own. */
    public static TextureContents faceFor(Identifier id) {
        if (!"minecraft".equals(id.getNamespace()) || !id.getPath().startsWith(FACE_PREFIX)) return null;
        String rest = id.getPath().substring(FACE_PREFIX.length());
        if (rest.length() != 5 || !rest.endsWith(".png") || !Character.isDigit(rest.charAt(0))) return null;
        int index = rest.charAt(0) - '0';
        if (index > 5) return null;
        Faces faces = faces();
        if (faces == null) return null;
        NativeImage image = new NativeImage(faces.size(), faces.size(), false);
        int[] argb = faces.pixels()[index];
        long ptr = image.getPointer();
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            MemoryUtil.memPutInt(ptr + i * 4L, (p & 0xFF00FF00) | ((p >> 16) & 0xFF) | ((p & 0xFF) << 16));
        }
        return new TextureContents(image, null);
    }

    private static synchronized Faces faces() {
        Path file = chosen();
        if (file == null) return null;
        String key;
        try {
            key = file + "|" + Files.getLastModifiedTime(file).toMillis();
        } catch (Exception e) {
            return null;
        }
        Faces cached = cache.get();
        if (cached != null && cached.key().equals(key)) return cached;
        try (NativeImage image = NativeImage.read(Files.readAllBytes(file))) {
            int w = image.getWidth(), h = image.getHeight();
            int size = Math.max(16, Math.min(MAX_FACE, w / 4));
            Faces faces = new Faces(key, size, PanoramaStitcher.toFaces(image.getPixels(), w, h, size));
            cache = new SoftReference<>(faces);
            return faces;
        } catch (Throwable t) {
            LoggerFactory.getLogger("shutterbug").warn("Could not use the title screen panorama " + file, t);
            return null;
        }
    }
}
