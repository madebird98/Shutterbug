package com.shutterbug.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.shutterbug.gallery.GalleryCompat;
import com.shutterbug.gallery.ScreenshotPreview;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the screenshot preview at the very end of the GUI pass: after the HUD, any open screen and the toasts.
 *
 * It used to be drawn at the end of vanilla toast rendering, but optimisation mods (e.g. BadOptimizations)
 * skip that entirely when vanilla has no toasts to show, and toast mods (e.g. FancyToasts) take every toast
 * away from vanilla, so the preview never appeared. The end of the whole GUI pass is not skipped by anyone.
 */
@Mixin(Gui.class)
public class GuiMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V", at = @At("TAIL"))
    private void shutterbug$drawPreview(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded,
                                           CallbackInfo ci, @Local GuiGraphicsExtractor graphics) {
        if (!resourcesLoaded) {
            return; // loading screen
        }
        // keep a top-right preview below vanilla toasts (advancements, recipes...) instead of covering them
        int toastsBottom = ((ToastManagerAccessor) ((Gui) (Object) this).toastManager())
                .shutterbug$occupiedSlots().length() * Toast.SLOT_HEIGHT;
        com.shutterbug.photo.PhotoMode.renderHud(graphics);
        ScreenshotPreview.render(graphics, toastsBottom);
    }
}
