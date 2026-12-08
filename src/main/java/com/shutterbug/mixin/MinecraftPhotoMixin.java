package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Photo mode: Esc opens photo mode's options instead of the pause menu, and the game's own key actions
 * (attack, use, drop, hotbar, inventory, perspective...) are ignored. Other mods' keys keep working.
 */
@Mixin(Minecraft.class)
public class MinecraftPhotoMixin {

    @Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
    private void shutterbug$photoOptions(boolean suppressPauseMenu, CallbackInfo ci) {
        if (PhotoMode.active() && PhotoMode.openPanelInsteadOfPause((Minecraft) (Object) this)) ci.cancel();
    }

    @Inject(method = "handleKeybinds", at = @At("HEAD"), cancellable = true)
    private void shutterbug$noActionsInPhotoMode(CallbackInfo ci) {
        if (!PhotoMode.active()) return;
        Options o = ((Minecraft) (Object) this).options;
        if (PhotoMode.controllingPlayer()) {
            // moving you: the game's keys work as usual, except the perspective key (the view is photo mode's)
            while (o.keyTogglePerspective.consumeClick()) {
                // dropped
            }
            return;
        }
        // used up now, so they don't all fire at once after photo mode
        KeyMapping[] keys = {o.keyTogglePerspective, o.keySmoothCamera, o.keyInventory, o.keyAdvancements,
                o.keyQuickActions, o.keySwapOffhand, o.keyDrop, o.keyChat, o.keyCommand, o.keySocialInteractions,
                o.keyFriends, o.keyAttack, o.keyUse, o.keyPickItem, o.keySpectatorOutlines, o.keySpectatorHotbar,
                o.keySaveHotbarActivator, o.keyLoadHotbarActivator};
        for (KeyMapping k : keys) {
            if (k != null) {
                while (k.consumeClick()) {
                    // dropped
                }
            }
        }
        for (KeyMapping k : o.keyHotbarSlots) {
            while (k.consumeClick()) {
                // dropped
            }
        }
        ci.cancel();
    }
}
