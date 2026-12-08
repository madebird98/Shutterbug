package com.shutterbug.mixin;

import com.shutterbug.capture.BigCapture;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaves the first-person hand out of high-res screenshots when that is switched off. */
@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void hideHandForCapture(CallbackInfo ci) {
        if (BigCapture.hideHand || com.shutterbug.photo.PhotoMode.active()) ci.cancel();
    }

    /** No block outline in photo mode: it belongs to where the player looks, not to the photo. */
    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void noOutlineInPhotoMode(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (com.shutterbug.photo.PhotoMode.active()) cir.setReturnValue(false);
    }
}
