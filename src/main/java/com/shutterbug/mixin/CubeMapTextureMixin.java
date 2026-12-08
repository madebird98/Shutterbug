package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.shutterbug.capture.TitlePanorama;
import net.minecraft.client.renderer.texture.CubemapTextureProvider;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Title screen background: the faces of the panorama picked in the viewer instead of the game's own pictures. */
@Mixin(CubemapTextureProvider.class)
public class CubeMapTextureMixin {
    @WrapOperation(method = "prepareState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureContents;load(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/texture/TextureContents;"))
    private TextureContents useChosenPanorama(ResourceProvider resources, Identifier id, Operation<TextureContents> original) {
        TextureContents custom = TitlePanorama.faceFor(id);
        return custom != null ? custom : original.call(resources, id);
    }
}
