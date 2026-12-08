package com.shutterbug.mixin;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import com.shutterbug.gallery.MenuButtons;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Title screen icon row (Friends, Language, Accessibility). Vanilla's init does roughly:
 *
 *   int numberOfButtons = 3; int currentButton = 0;
 *   friends.setPosition(getHorizontalPosition(++currentButton, 3, 20), topPos);   // the 3 is inlined
 *   ...
 *   options button at this.width / 2 - 100 ...
 *
 * We join that row the same cooperative way Mod Menu adds its Mods icon: bump {@code numberOfButtons},
 * make the position calls use the real count, then take the next {@code currentButton} slot. Any number
 * of mods can do this and vanilla's own maths keeps the whole row centred. We never move other widgets.
 * All injections are optional (require = 0); if they ever stop matching, MenuButtons places the icon in a free spot.
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

    protected TitleScreenMixin(Component title) {
        super(title);
    }

    @Shadow
    protected abstract int getHorizontalPosition(int index, int count, int width);

    /** One more icon in the row. */
    @Definition(id = "numberOfButtons", local = @Local(type = int.class, name = "numberOfButtons"))
    @Expression("numberOfButtons = ?")
    @Inject(method = "init", at = @At(value = "MIXINEXTRAS:EXPRESSION", shift = At.Shift.AFTER), require = 0)
    private void shutterbug$reserveIconSlot(CallbackInfo ci, @Local(name = "numberOfButtons") LocalIntRef numberOfButtons) {
        numberOfButtons.set(numberOfButtons.get() + 1);
    }

    /** The compiler baked the literal 3 into these calls; use the (possibly increased) real count instead. */
    @WrapOperation(method = "init",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/TitleScreen;getHorizontalPosition(III)I"),
            require = 0)
    private int shutterbug$useRealButtonCount(TitleScreen self, int index, int count, int width,
                                                 Operation<Integer> original,
                                                 @Local(name = "numberOfButtons") int numberOfButtons) {
        return original.call(self, index, numberOfButtons, width);
    }

    /** After the vanilla icons (just before the Options button is made), take the next slot. */
    @Definition(id = "width", field = "Lnet/minecraft/client/gui/screens/TitleScreen;width:I")
    @Expression("this.width / 2 - 100")
    @Inject(method = "init", at = @At(value = "MIXINEXTRAS:EXPRESSION", ordinal = 0), require = 0)
    private void shutterbug$addGalleryIcon(CallbackInfo ci,
                                              @Local(name = "currentButton") LocalIntRef currentButton,
                                              @Local(name = "topPos") int topPos,
                                              @Local(name = "numberOfButtons") int numberOfButtons) {
        currentButton.set(currentButton.get() + 1);
        int x = getHorizontalPosition(currentButton.get(), numberOfButtons, 20);
        MenuButtons.addTitleIcon(this, x, topPos);
    }
}
