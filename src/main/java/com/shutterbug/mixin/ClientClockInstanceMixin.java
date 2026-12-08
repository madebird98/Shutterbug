package com.shutterbug.mixin;

import com.shutterbug.photo.PhotoMode;
import net.minecraft.client.ClientClockManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Photo mode's time of day. Since 26.1 the sky colour, sun and moon angle, stars and sky light all come from the
 * world clocks' timelines, which read the time from these client-side clock instances. Reporting a different
 * time here changes how the world looks on this screen only: the clock itself keeps counting (it is updated
 * through the field, not through these methods), nothing is sent to the server, and the day count is kept so
 * the moon phase stays right.
 */
@Mixin(ClientClockManager.ClientClockInstance.class)
public class ClientClockInstanceMixin {
    @Shadow
    private long totalTicks;

    @Inject(method = "totalTicks", at = @At("HEAD"), cancellable = true)
    private void shutterbug$photoTime(CallbackInfoReturnable<Long> cir) {
        int timeOfDay = PhotoMode.timeOfDay();
        if (timeOfDay >= 0) {
            cir.setReturnValue(Math.floorDiv(totalTicks, 24000L) * 24000L + timeOfDay);
        }
    }

    @Inject(method = "partialTick", at = @At("HEAD"), cancellable = true)
    private void shutterbug$stillTime(CallbackInfoReturnable<Float> cir) {
        if (PhotoMode.timeOfDay() >= 0) cir.setReturnValue(0f);
    }
}
