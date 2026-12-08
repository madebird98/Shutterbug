package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.shutterbug.photo.CenteredProjection;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Photo mode's camera. Everything here wraps calls inside Camera.update (or runs at the end of a method), so it
 * layers on top of other camera mods instead of replacing their changes: for example Freelook injects
 * into alignWithEntity, Tweakeroo wraps calculateFov, Debugify modifies setupPerspective's arguments and Sodium
 * changes how the culling frustum is made. Outside photo mode every wrapper just calls through.
 */
@Mixin(Camera.class)
public abstract class CameraPhotoMixin {
    @Shadow private boolean detached;
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Shadow private int matrixPropertiesDirty;
    @Shadow @Final private Projection projection;
    @Shadow private float depthFar;
    @Shadow private boolean isPanoramicMode;

    @Shadow protected abstract void setRotation(float yRot, float xRot);

    @Shadow protected abstract void setPosition(Vec3 position);

    /** Orthographic, but never for panoramas (those are six 90 degree perspective views). */
    private boolean shutterbug$ortho() {
        return PhotoMode.orthographic() && !isPanoramicMode;
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;alignWithEntity(F)V"))
    private void shutterbug$photoCamera(Camera camera, float partialTicks, Operation<Void> original) {
        original.call(camera, partialTicks);
        if (!PhotoMode.active()) return;
        PhotoMode.frame(Minecraft.getInstance(), partialTicks);
        setPosition(new Vec3(PhotoMode.x(), PhotoMode.y(), PhotoMode.z()));
        detached = true; // draws your own player, as in third person
        if (isPanoramicMode) return; // the panorama capture turns the player for each face; keep that rotation
        setRotation(PhotoMode.yaw(), PhotoMode.pitch());
        float roll = PhotoMode.roll();
        if (roll != 0) {
            rotation.rotateZ(-roll * Mth.DEG_TO_RAD);
            forwards.set(0, 0, -1).rotate(rotation);
            up.set(0, 1, 0).rotate(rotation);
            left.set(-1, 0, 0).rotate(rotation);
            matrixPropertiesDirty |= 3;
        }
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;calculateFov(F)F"))
    private float shutterbug$photoFov(Camera camera, float partialTicks, Operation<Float> original) {
        if (PhotoMode.active() && !isPanoramicMode) return PhotoMode.fov();
        return original.call(camera, partialTicks);
    }

    @WrapOperation(method = "createCullFrustum", at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix4f;perspective(FFFFZ)Lorg/joml/Matrix4f;"))
    private Matrix4f shutterbug$orthoCulling(Matrix4f matrix, float fovy, float aspect, float zNear, float zFar,
                                             boolean zZeroToOne, Operation<Matrix4f> original) {
        if (!shutterbug$ortho()) return original.call(matrix, fovy, aspect, zNear, zFar, zZeroToOne);
        var window = Minecraft.getInstance().getWindow();
        float w = PhotoMode.orthoWidth();
        float h = w * window.getHeight() / Math.max(1f, window.getWidth());
        // Padded on every side. Vanilla's SectionOcclusionGraph calls Frustum.offsetToFullyIncludeCameraCube(8),
        // which steps the frustum back along the view until the 8-block cell around the camera is fully inside.
        // For a perspective view that always ends; for an orthographic one stepping back never makes it wider,
        // so a view narrower than that cell (zoomed in below ~30 blocks) looped forever and froze the game.
        // 16 blocks is more than the cell's diagonal (13.9), so the cell always fits. Only culling sees the
        // padding: a few more chunk sections are considered, the picture is the same.
        float pad = 16f;
        return new Matrix4f().setOrtho(-(w / 2 + pad), w / 2 + pad, -(h / 2 + pad), h / 2 + pad,
                -(PhotoMode.orthoBehind() + pad), depthFar, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne());
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setupPerspective(FFFFF)V"))
    private void shutterbug$orthoProjection(Camera camera, float zNear, float zFar, float fov, float width, float height,
                                               Operation<Void> original) {
        CenteredProjection centered = (CenteredProjection) projection;
        if (shutterbug$ortho()) {
            float w = PhotoMode.orthoWidth();
            float h = w * height / Math.max(1f, width);
            projection.setupOrtho(-PhotoMode.orthoBehind(), zFar, w, h, false);
            centered.shutterbug$setCentered(true);
            return;
        }
        centered.shutterbug$setCentered(false);
        original.call(camera, zNear, zFar, fov, width, height);
    }

    /** No view bobbing, hurt shake or death tilt from the player while the camera is somewhere else. */
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void shutterbug$noBobbing(CameraRenderState cameraState, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (PhotoMode.active()) {
            cameraState.entityRenderState.isLiving = false;
            cameraState.entityRenderState.isPlayer = false;
        }
    }
}
