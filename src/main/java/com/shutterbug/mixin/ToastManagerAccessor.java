package com.shutterbug.mixin;

import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.BitSet;

/** Which vertical toast slots (32px each, from the top) vanilla toasts currently use. Read-only. */
@Mixin(ToastManager.class)
public interface ToastManagerAccessor {
    @Accessor("occupiedSlots")
    BitSet shutterbug$occupiedSlots();
}
