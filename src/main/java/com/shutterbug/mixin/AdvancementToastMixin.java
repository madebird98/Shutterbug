package com.shutterbug.mixin;

import com.shutterbug.Shutterbug;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla creates an AdvancementToast only when you newly earn an advancement (ClientAdvancements.update),
 * so this is where the automatic advancement screenshot is scheduled.
 *
 * This used to happen in ToastManager.addToast, but toast mods such as FancyToasts cancel that call
 * (they show the toast themselves), which silently switched automatic screenshots off.
 */
@Mixin(AdvancementToast.class)
public class AdvancementToastMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void onInit(AdvancementHolder advancementHolder, CallbackInfo ci) {
        String world = Shutterbug.getCurrentWorldName();
        if (world == null || Shutterbug.config == null || !Shutterbug.config.whitelistedWorlds.contains(world)) {
            // not whitelisted: no automatic screenshot, and nothing may leak into the next manual F2
            Shutterbug.pendingAdvancementName = null;
            return;
        }
        advancementHolder.value().display().ifPresent(display -> {
            if (Shutterbug.config.advancementTypesOffIn(world).contains(display.type().name())) {
                Shutterbug.pendingAdvancementName = null; // this rarity is switched off here
                return;
            }
            Shutterbug.pendingAdvancementName = display.title().getString();
            Shutterbug.screenshotDelay = Shutterbug.config.advancementScreenshotDelayTicks;
        });
    }
}
