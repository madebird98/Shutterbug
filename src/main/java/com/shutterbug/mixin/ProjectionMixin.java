package com.shutterbug.mixin;

import com.mojang.blaze3d.ProjectionType;
import com.shutterbug.photo.CenteredProjection;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Centres photo mode's orthographic view on the camera. Only the camera's own Projection is ever marked centred.
 *
 * This only moves the finished matrix (at RETURN) instead of changing how it is built, because Iris redirects
 * the setOrtho/setPerspective calls inside getMatrix (to undo reversed depth for shader packs).
 */
@Mixin(Projection.class)
public class ProjectionMixin implements CenteredProjection {
    @Shadow
    private ProjectionType projectionType;

    @Unique
    private boolean shutterbug$centered;

    @Override
    public void shutterbug$setCentered(boolean centered) {
        this.shutterbug$centered = centered;
    }

    @Inject(method = "getMatrix", at = @At("RETURN"))
    private void shutterbug$centerOrtho(Matrix4f dest, CallbackInfoReturnable<Matrix4f> cir) {
        if (shutterbug$centered && projectionType == ProjectionType.ORTHOGRAPHIC) {
            // the view spans 0..width and 0..height; shifting by one in clip space puts its middle at the camera
            cir.getReturnValue().translateLocal(1f, 1f, 0f);
        }
    }
}
