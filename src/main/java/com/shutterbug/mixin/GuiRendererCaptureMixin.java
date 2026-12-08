package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.shutterbug.capture.FrameSplit;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Supplier;

/**
 * Chat and tooltip screenshots (FrameSplit): on the frame a chat or tooltip screenshot is taken, the GUI's draws are
 * split where the chat or tooltip begins and the picture is read there. On every other frame nothing changes.
 */
@Mixin(GuiRenderer.class)
public abstract class GuiRendererCaptureMixin implements FrameSplit.Renderer {
    @Shadow @Final private List<?> draws;
    @Shadow private StagedVertexBuffer.Draw previousDraw;

    @Override
    public int shutterbug$breakDraws() {
        previousDraw = null; // what follows starts a draw of its own, so a split falls between two draws
        return draws.size();
    }

    @Inject(method = "addElementsToMeshes", at = @At("HEAD"))
    private void shutterbug$building(CallbackInfo ci) {
        FrameSplit.buildingDraws(this);
    }

    @Inject(method = "addElementsToMeshes", at = @At("TAIL"))
    private void shutterbug$built(CallbackInfo ci) {
        FrameSplit.buildingDraws(null);
    }

    @WrapOperation(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;executeDrawRange(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/pipeline/RenderTarget;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;II)V"))
    private void shutterbug$drawRange(GuiRenderer self, Supplier<String> label, RenderTarget target, GpuBufferSlice transforms,
                                      int start, int end, Operation<Void> original) {
        int split = FrameSplit.splitDraw();
        if (split < start || split >= end) {
            original.call(self, label, target, transforms, start, end);
            return;
        }
        if (split > start) original.call(self, label, target, transforms, start, split);
        int layerEnd = FrameSplit.layerEnd(split, end);
        FrameSplit.split(other -> original.call(self, label, other, transforms, split, layerEnd));
        original.call(self, label, target, transforms, split, end);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void shutterbug$frameEnd(CallbackInfo ci) {
        FrameSplit.frameEnd();
    }
}
