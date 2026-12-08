package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * In photo mode the mouse turns the camera, not the player. Hooked at Entity.turn (the way Freecam, Freelook,
 * Tweakeroo, Axiom and BoatCam do it) rather than in MouseHandler, so it also catches controllers (Controlify)
 * and never clashes with the mods that redirect the call inside MouseHandler.turnPlayer (ItemSwapper).
 */
@Mixin(Entity.class)
public class EntityTurnMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void shutterbug$turnPhotoCamera(double xo, double yo, CallbackInfo ci) {
        if (PhotoMode.active() && !PhotoMode.controllingPlayer() && (Object) this == Minecraft.getInstance().player) {
            PhotoMode.turn(xo, yo);
            ci.cancel();
        }
    }
}
