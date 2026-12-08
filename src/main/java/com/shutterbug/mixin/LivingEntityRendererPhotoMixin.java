package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla hides every name tag while the HUD is hidden (F1). Photo mode hides the HUD, so with photo mode's
 * "Name tags: On" this check is told the HUD is visible; "Off" is handled in LevelExtractorPhotoMixin.
 *
 * Only that one expression is changed: Essential and Sodium Extra inject at the head of shouldShowName with
 * their own name tag settings, and those still decide first.
 */
@Mixin(LivingEntityRenderer.class)
public class LivingEntityRendererPhotoMixin {
    @ModifyExpressionValue(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;isHidden()Z"))
    private boolean shutterbug$namesInPhotoMode(boolean hudHidden) {
        return hudHidden && !PhotoMode.showsNameTags();
    }

    /**
     * Vanilla never shows the name of the camera's own entity. In photo mode the camera only borrows the player
     * as its entity while it flies somewhere else, so with name tags on the player's own name shows too: the
     * check gets no camera entity to compare against.
     */
    @ModifyExpressionValue(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;getCameraEntity()Lnet/minecraft/world/entity/Entity;"))
    private net.minecraft.world.entity.Entity shutterbug$ownNameInPhotoMode(net.minecraft.world.entity.Entity cameraEntity) {
        return PhotoMode.showsNameTags() ? null : cameraEntity;
    }
}
