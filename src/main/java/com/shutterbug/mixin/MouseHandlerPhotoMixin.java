package com.shutterbug.mixin;

import com.shutterbug.gallery.GalleryCompat;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In photo mode (with no screen open) the mouse wheel zooms instead of changing the hotbar slot. */
@Mixin(MouseHandler.class)
public class MouseHandlerPhotoMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void shutterbug$photoZoom(long handle, double xoffset, double yoffset, CallbackInfo ci) {
        if (!PhotoMode.active()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || GalleryCompat.currentScreen(mc) != null || mc.gui.overlay() != null) return;
        // in notches, so one notch is always one step (the scroll sensitivity setting is for the hotbar)
        boolean discrete = mc.options.discreteMouseScroll().get();
        PhotoMode.scroll(discrete ? Math.signum(yoffset) : yoffset, PhotoMode.altDown());
        ci.cancel();
    }
}
