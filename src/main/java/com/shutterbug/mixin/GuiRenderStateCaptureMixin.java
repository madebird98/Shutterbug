package com.shutterbug.mixin;

import com.shutterbug.capture.FrameSplit;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Consumer;

/** Chat and tooltip screenshots (FrameSplit): tells which stratum is being collected, and when one is reached. */
@Mixin(GuiRenderState.class)
public abstract class GuiRenderStateCaptureMixin implements FrameSplit.Strata {
    @Shadow @Final private List<Object> strata;

    @Override
    public Object shutterbug$currentStratum() {
        return strata.isEmpty() ? null : strata.get(strata.size() - 1);
    }

    @Inject(method = "traverse(Lnet/minecraft/client/renderer/state/gui/GuiRenderState$Node;Ljava/util/function/Consumer;)V",
            at = @At("HEAD"))
    private void shutterbug$stratum(@Coerce Object node, Consumer<?> consumer, CallbackInfo ci) {
        FrameSplit.stratumReached(node);
    }
}
