package com.shutterbug.mixin;

import com.shutterbug.capture.ChatShot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat screenshots (ChatShot): where the open chat draws its line backgrounds, after any scaling and moving (by the
 * game or by chat mods), only while a chat screenshot is waiting. Nothing is changed.
 */
@Mixin(targets = "net.minecraft.client.gui.components.ChatComponent$DrawingFocusedGraphicsAccess")
public class ChatDrawMixin {
    @Shadow @Final private GuiGraphicsExtractor graphics;

    @Inject(method = "fill", at = @At("HEAD"))
    private void shutterbug$measureChat(int x0, int y0, int x1, int y1, int color, CallbackInfo ci) {
        if (!ChatShot.measuring()) return;
        Matrix3x2f pose = graphics.pose();
        Vector2f a = pose.transformPosition(x0, y0, new Vector2f());
        Vector2f b = pose.transformPosition(x1, y1, new Vector2f());
        ChatShot.include(a.x, a.y, b.x, b.y);
    }
}
