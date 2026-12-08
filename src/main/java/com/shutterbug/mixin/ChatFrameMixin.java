package com.shutterbug.mixin;

import com.shutterbug.capture.ChatShot;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat screenshots (ChatShot): each time the open chat is drawn, its box is measured anew, and on the frame that is
 * photographed the chat gets a stratum of its own (opened before it, closed after it), so it can be drawn again
 * alone (FrameSplit).
 */
@Mixin(ChatComponent.class)
public class ChatFrameMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
            at = @At("HEAD"))
    private void shutterbug$chatFrame(GuiGraphicsExtractor graphics, Font font, int ticks, int mouseX, int mouseY,
                                         ChatComponent.DisplayMode displayMode, boolean changeCursorOnInsertions,
                                         CallbackInfo ci) {
        if (displayMode.foreground) ChatShot.frameStart(graphics, ((GuiGraphicsExtractorAccessor) graphics).shutterbug$guiRenderState());
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
            at = @At("TAIL"))
    private void shutterbug$chatDrawn(GuiGraphicsExtractor graphics, Font font, int ticks, int mouseX, int mouseY,
                                      ChatComponent.DisplayMode displayMode, boolean changeCursorOnInsertions,
                                      CallbackInfo ci) {
        ChatShot.frameEnd(graphics, ((GuiGraphicsExtractorAccessor) graphics).shutterbug$guiRenderState());
    }
}
