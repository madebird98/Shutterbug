package com.shutterbug.mixin;

import com.shutterbug.gallery.MenuButtons;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.PauseScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Puts the gallery icon into the pause menu's own row of small icons (Report Bugs, Give Feedback, Friends,
 * Player Reporting) before vanilla lays the menu out. Vanilla then centres the row with our icon in it,
 * and other mods that add buttons afterwards see a finished layout. We never move anyone else's widgets.
 */
@Mixin(PauseScreen.class)
public class PauseScreenMixin {

    @ModifyArg(
            method = "createPauseMenu",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/layouts/GridLayout$RowHelper;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;ILnet/minecraft/client/gui/layouts/LayoutSettings;)Lnet/minecraft/client/gui/layouts/LayoutElement;"),
            index = 0,
            require = 0) // if vanilla changes, MenuButtons falls back to placing the icon in a free spot
    private LayoutElement shutterbug$addGalleryIcon(LayoutElement element) {
        // the icon row is the only horizontal LinearLayout added to the pause menu grid
        if (element instanceof LinearLayout row) {
            row.addChild(MenuButtons.createGalleryButton());
        }
        return element;
    }
}
