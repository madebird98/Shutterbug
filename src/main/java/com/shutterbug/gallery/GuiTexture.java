package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/**
 * A picture the GUI draws that the mod changes while it is shown (the editor's image, the color wheel, a panorama
 * being looked around in): its pixels stay in memory to be changed, and upload() sends them to the graphics card
 * again. Made and released through GalleryCompat. Main thread only.
 */
public final class GuiTexture {
    private final Identifier id;
    private final NativeImage pixels;
    private final TextureResources gpu;

    GuiTexture(Identifier id, NativeImage pixels, TextureResources gpu) {
        this.id = id;
        this.pixels = pixels;
        this.gpu = gpu;
    }

    public Identifier id() {
        return id;
    }

    /** The pixels, to change before upload(). */
    public NativeImage getPixels() {
        return pixels;
    }

    /** Sends the pixels to the graphics card again. */
    public void upload() {
        pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), gpu.texture());
    }

    void close() {
        gpu.close();
        pixels.close();
    }
}
