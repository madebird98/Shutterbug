package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Photo mode's weather: on the client, rain and snow, the darker sky, fog and the weather sounds all come from
 * these two levels, so answering them differently changes the weather on this screen only. Only the client's
 * world is touched (the singleplayer server's world is a Level too), and nothing is sent anywhere.
 */
@Mixin(Level.class)
public class LevelWeatherMixin {
    @Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
    private void shutterbug$photoRain(float partialTicks, CallbackInfoReturnable<Float> cir) {
        if ((Object) this instanceof ClientLevel) {
            float rain = PhotoMode.rainOverride();
            if (rain >= 0) cir.setReturnValue(rain);
        }
    }

    @Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
    private void shutterbug$photoThunder(float partialTicks, CallbackInfoReturnable<Float> cir) {
        if ((Object) this instanceof ClientLevel) {
            float thunder = PhotoMode.thunderOverride();
            if (thunder >= 0) cir.setReturnValue(thunder);
        }
    }
}
