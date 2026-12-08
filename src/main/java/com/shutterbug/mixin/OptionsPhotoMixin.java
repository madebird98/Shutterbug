package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Photo mode's clouds setting. */
@Mixin(Options.class)
public class OptionsPhotoMixin {
    /**
     * Photo mode's "Clouds: Off". The frame's copy of the cloud setting is what vanilla's cloud rendering and
     * Better Clouds both check, so changing only that copy hides either kind of cloud without touching the
     * saved Video Settings. (Better Clouds wraps Options.getCloudStatus itself; this wraps its result.)
     */
    @ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;getCloudStatus()Lnet/minecraft/client/CloudStatus;"))
    private CloudStatus noCloudsInPhotoMode(CloudStatus status) {
        return com.shutterbug.photo.PhotoMode.hidesClouds() ? CloudStatus.OFF : status;
    }
}
