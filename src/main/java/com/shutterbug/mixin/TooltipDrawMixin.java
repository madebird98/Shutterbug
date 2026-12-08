package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.shutterbug.capture.TooltipShot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tooltip screenshots (TooltipShot): marks the deferred tooltip call, where every tooltip is drawn (also the ones
 * other mods restyle), so what is drawn inside it can be measured, and the frame can be split just before it
 * (FrameSplit). The tooltip is drawn as always.
 */
@Mixin(GuiGraphicsExtractor.class)
public class TooltipDrawMixin {
    @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
    private net.minecraft.client.renderer.state.gui.GuiRenderState guiRenderState;

    @Inject(method = "extractDeferredElements", at = @At("HEAD"))
    private void shutterbug$tooltipFrame(int mouseX, int mouseY, float a, CallbackInfo ci) {
        TooltipShot.frameStart();
    }

    @WrapOperation(method = "extractDeferredElements", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V"))
    private void shutterbug$measureTooltip(Runnable tooltip, Operation<Void> original) {
        TooltipShot.beginTooltip(guiRenderState);
        try {
            original.call(tooltip);
        } finally {
            TooltipShot.endTooltip();
        }
    }
}
