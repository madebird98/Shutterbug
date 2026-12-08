package com.shutterbug.mixin;

import com.shutterbug.capture.TooltipShot;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tooltip screenshots (TooltipShot): the on-screen box of everything drawn while a tooltip is drawn (background,
 * border, text, item pictures, 3D models), only while a tooltip screenshot is waiting. Nothing is changed.
 */
@Mixin(GuiRenderState.class)
public class TooltipBoundsMixin {
    @Unique
    private static void shutterbug$include(ScreenRectangle r) {
        if (r != null && TooltipShot.measuring()) TooltipShot.include(r.left(), r.top(), r.right(), r.bottom());
    }

    @Inject(method = "addItem", at = @At("HEAD"))
    private void shutterbug$item(GuiItemRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }

    @Inject(method = "addText", at = @At("HEAD"))
    private void shutterbug$text(GuiTextRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }

    @Inject(method = "addPicturesInPictureState", at = @At("HEAD"))
    private void shutterbug$picture(PictureInPictureRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }

    @Inject(method = "addGuiElement", at = @At("HEAD"))
    private void shutterbug$element(GuiElementRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }

    @Inject(method = "addBlitToCurrentLayer", at = @At("HEAD"))
    private void shutterbug$blit(BlitRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }

    @Inject(method = "addGlyphToCurrentLayer", at = @At("HEAD"))
    private void shutterbug$glyph(GuiElementRenderState state, CallbackInfo ci) {
        if (TooltipShot.measuring()) shutterbug$include(state.bounds());
    }
}
