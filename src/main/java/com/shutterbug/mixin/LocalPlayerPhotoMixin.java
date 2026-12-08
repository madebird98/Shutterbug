package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * In photo mode the movement keys move the camera, so the player gets no movement input (unless photo mode is
 * switched to moving you). Cleared right after
 * the input is read, whatever reads it: the keyboard, or Controlify's controller input that replaces it.
 * (ViaFabricPlus injects at this same call, which is fine: injections stack.)
 */
@Mixin(LocalPlayer.class)
public class LocalPlayerPhotoMixin {
    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/ClientInput;tick()V",
            shift = At.Shift.AFTER))
    private void shutterbug$standStill(CallbackInfo ci) {
        if (!PhotoMode.active() || PhotoMode.controllingPlayer()) return;
        LocalPlayer self = (LocalPlayer) (Object) this;
        self.input.keyPresses = Input.EMPTY;
        ((ClientInputAccessor) self.input).shutterbug$setMoveVector(Vec2.ZERO);
    }
}
