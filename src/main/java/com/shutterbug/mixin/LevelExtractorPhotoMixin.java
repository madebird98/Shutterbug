package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Photo mode's "Name tags: Off": every entity's name tag and below-name score are dropped right after its render
 * state is made.
 *
 * Done around the extractEntity call (not in EntityRenderer) because EntityCulling cancels extractEntity for
 * entities it hides and builds a name-tag-only state itself; wrapping the call catches both. Iris wraps this same
 * call too, which is fine: wrappers stack.
 */
@Mixin(LevelExtractor.class)
public class LevelExtractorPhotoMixin {
    /**
     * Photo mode's entity toggles (your own player, other players, mobs, dropped items): those entities are
     * simply not visible. Wrapped at the call site; OBE injects at the start of isEntityVisible itself, which
     * still runs first.
     */
    @WrapOperation(method = "extractVisibleEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;isEntityVisible(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDFJ)Z"))
    private boolean shutterbug$hideEntities(LevelExtractor extractor, Entity entity,
                                               net.minecraft.client.renderer.culling.Frustum frustum,
                                               double camX, double camY, double camZ, float partialTicks, long fade,
                                               Operation<Boolean> original) {
        if (PhotoMode.hidesEntity(entity)) return false;
        return original.call(extractor, entity, frustum, camX, camY, camZ, partialTicks, fade);
    }

    @WrapOperation(method = "extractVisibleEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractEntity(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;"))
    private EntityRenderState shutterbug$hideNameTags(LevelExtractor extractor, Entity entity, float partialTicks,
                                                       Operation<EntityRenderState> original) {
        EntityRenderState state = original.call(extractor, entity, partialTicks);
        if (state != null && PhotoMode.hidesNameTags()) {
            state.nameTag = null;
            state.scoreText = null;
        }
        return state;
    }
}
