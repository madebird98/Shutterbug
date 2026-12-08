package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Photo mode's brightness. Up to 100% it is the game's own Brightness setting (Moody to Bright); above that the
 * night vision light is mixed in, up to full bright at 200%. The lightmap is only worked out again when something
 * changed (BadOptimizations skips even more updates), so a new photo mode value asks for an update itself.
 * Applied last, over Gamma Utils and the rest, only while photo mode has its own value.
 */
@Mixin(LightmapRenderStateExtractor.class)
public class LightmapPhotoMixin {
    @Shadow private boolean needsUpdate;
    @Unique private float shutterbug$applied = -1f;

    @Inject(method = "extract", at = @At("HEAD"))
    private void shutterbug$updateOnChange(LightmapRenderState renderState, float partialTicks, CallbackInfo ci) {
        float want = PhotoMode.brightnessOverride();
        if (want != shutterbug$applied) {
            shutterbug$applied = want;
            needsUpdate = true;
        }
    }

    @Inject(method = "extract", at = @At("TAIL"))
    private void shutterbug$photoBrightness(LightmapRenderState renderState, float partialTicks, CallbackInfo ci) {
        float want = PhotoMode.brightnessOverride();
        if (want < 0 || !renderState.needsUpdate) return;
        renderState.brightness = Math.min(1f, want);
        if (want > 1f) {
            renderState.nightVisionEffectIntensity = Math.max(renderState.nightVisionEffectIntensity, Math.min(1f, want - 1f));
        }
    }
}
