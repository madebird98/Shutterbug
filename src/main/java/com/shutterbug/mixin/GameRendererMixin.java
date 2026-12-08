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

    /**
     * Photo mode's "Clouds: Off". The frame's copy of the cloud setting is what vanilla's cloud rendering and
     * Better Clouds both check, so changing only that copy hides either kind of cloud without touching the
     * saved Video Settings. (Better Clouds wraps Options.getCloudStatus itself; this wraps its result.)
     */
    @com.llamalad7.mixinextras.injector.ModifyExpressionValue(method = "extractOptions", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;getCloudStatus()Lnet/minecraft/client/CloudStatus;"))
    private net.minecraft.client.CloudStatus noCloudsInPhotoMode(net.minecraft.client.CloudStatus status) {
        return com.shutterbug.photo.PhotoMode.hidesClouds() ? net.minecraft.client.CloudStatus.OFF : status;
    }


    /** No block outline in photo mode: it belongs to where the player looks, not to the photo. */
    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void noOutlineInPhotoMode(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (com.shutterbug.photo.PhotoMode.active()) cir.setReturnValue(false);
    }
}
