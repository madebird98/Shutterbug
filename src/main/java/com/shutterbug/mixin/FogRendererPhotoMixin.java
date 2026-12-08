package com.shutterbug.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Photo mode's "Fog: Off": the same "no fog" values vanilla's own fog toggle uses, for the world fog and the fog at
 * the edge of the render distance (the sky keeps its haze). Set in two places so it holds with common fog mods:
 * right after vanilla works the distances out, before Sodium copies them for its terrain at the end
 * of setupFog, and again when they are written for vanilla's shaders, after Sodium Extra's own fog settings.
 */
@Mixin(FogRenderer.class)
public class FogRendererPhotoMixin {
    @Inject(method = "setupFog", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/fog/FogData;renderDistanceEnd:F"))
    private void shutterbug$noFog(Camera camera, int renderDistanceInChunks, DeltaTracker deltaTracker,
                                     float darkenWorldAmount, ClientLevel level, boolean flag, CallbackInfoReturnable<FogData> cir,
                                     @Local FogData fog) {
        if (PhotoMode.hidesFog()) shutterbug$clear(fog);
    }

    @Inject(method = "updateBuffer(Lnet/minecraft/client/renderer/fog/FogData;)V", at = @At("HEAD"))
    private void shutterbug$noFogForShaders(FogData fog, CallbackInfo ci) {
        if (PhotoMode.hidesFog()) shutterbug$clear(fog);
    }

    private static void shutterbug$clear(FogData fog) {
        fog.environmentalStart = Float.MAX_VALUE;
        fog.environmentalEnd = Float.MAX_VALUE;
        fog.renderDistanceStart = Float.MAX_VALUE;
        fog.renderDistanceEnd = Float.MAX_VALUE;
    }
}
