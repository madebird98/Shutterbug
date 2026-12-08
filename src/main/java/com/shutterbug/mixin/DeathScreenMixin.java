package com.shutterbug.mixin;

import com.shutterbug.Shutterbug;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The death screen opens when you die: that is where the automatic death screenshot is scheduled. */
@Mixin(DeathScreen.class)
public class DeathScreenMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void onDeath(Component causeOfDeath, boolean hardcore, LocalPlayer player, CallbackInfo ci) {
        Shutterbug.onDeath(causeOfDeath);
    }
}
