package com.shutterbug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.shutterbug.Shutterbug;
import com.shutterbug.gallery.ScreenshotActions;
import com.shutterbug.gallery.ScreenshotScanner;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.function.Consumer;

@Mixin(Screenshot.class)
public class ScreenshotMixin {

    /**
     * F2. With the HUD or hand switched off for screenshots, the frame is drawn again without them instead of
     * saving what is on screen (the panorama variant of this method is left alone).
     */
    @Inject(method = "grab(Lnet/minecraft/client/Minecraft;Z)V", at = @At("HEAD"), cancellable = true)
    private static void cleanerScreenshot(net.minecraft.client.Minecraft mc, boolean panoramic,
                                          org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (!panoramic && com.shutterbug.photo.PhotoMode.active()) {
            com.shutterbug.capture.BigCapture.request(mc, com.shutterbug.capture.BigCapture.Kind.CLEAN);
            ci.cancel();
            return;
        }
        var cfg = Shutterbug.config;
        if (panoramic || cfg == null || (cfg.screenshotShowHud && cfg.screenshotShowHand)) return;
        com.shutterbug.capture.BigCapture.request(mc, com.shutterbug.capture.BigCapture.Kind.NORMAL);
        ci.cancel();
    }

    /**
     * Every screenshot (F2 and our advancement screenshots) ends up in this overload. Wrapping its
     * message callback lets us replace the "Saved screenshot as ..." chat line and start the preview.
     */
    @ModifyVariable(
            method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V",
            at = @At("HEAD"), argsOnly = true)
    private static Consumer<Component> wrapSavedMessage(Consumer<Component> callback) {
        return ScreenshotActions.wrapSavedMessage(callback);
    }

    /**
     * Photo mode's frame: the picture is cropped to it before it is saved, so file names, details, chat links and
     * the preview are all as usual. The shape is read now, while the capture is being taken (the picture itself
     * arrives later, when the graphics card has it ready).
     */
    @org.spongepowered.asm.mixin.injection.ModifyArg(
            method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Screenshot;takeScreenshot(Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V"),
            index = 2)
    private static Consumer<com.mojang.blaze3d.platform.NativeImage> cropToPhotoFrame(Consumer<com.mojang.blaze3d.platform.NativeImage> save) {
        int[] rect = com.shutterbug.capture.BigCapture.cropRect;
        var filter = com.shutterbug.capture.BigCapture.cropFilter;
        if (rect != null && filter != null) {
            return image -> save.accept(filter.apply(com.shutterbug.capture.BigCapture.crop(image, rect)));
        }
        if (rect != null) return image -> save.accept(com.shutterbug.capture.BigCapture.crop(image, rect));
        double ratio = com.shutterbug.capture.BigCapture.cropRatio;
        if (ratio <= 0) return save;
        return image -> save.accept(com.shutterbug.capture.BigCapture.crop(image, ratio));
    }

    /**
     * grab() saves into new File(gameDir, "screenshots") inside its image callback (a lambda). When a custom folder
     * is set, that folder is used instead, for F2 and advancement screenshots alike.
     */
    @WrapOperation(method = "lambda$grab$2",
            at = @At(value = "NEW", target = "(Ljava/io/File;Ljava/lang/String;)Ljava/io/File;"))
    private static File useCustomFolder(File parent, String child, Operation<File> original) {
        if ("screenshots".equals(child)) {
            try {
                Path dir = ScreenshotScanner.screenshotsDir();
                Path gameDir = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
                boolean fromGameDir = parent.toPath().toAbsolutePath().normalize().equals(gameDir);
                if (fromGameDir && !dir.equals(ScreenshotScanner.defaultScreenshotsDir())) {
                    Files.createDirectories(dir);
                    return dir.toFile();
                }
            } catch (Exception e) {
                LoggerFactory.getLogger("shutterbug").warn("Custom screenshot folder is not usable, saving to the default one", e);
            }
        }
        return original.call(parent, child);
    }

    @Inject(method = "getFile", at = @At("HEAD"), cancellable = true)
    private static void onGetFile(File screenshotsDir, CallbackInfoReturnable<File> cir) {

        String date = new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date());
        String world = Shutterbug.getCurrentWorldName();

        // 1. ADVANCEMENT SCREENSHOTS
        // THE BUG FIX: Strictly require the 'isAdvancementScreenshot' flag to be true!
        if (Shutterbug.isAdvancementScreenshot && Shutterbug.pendingAdvancementName != null) {
            String formattedName = Shutterbug.fileNamePart(Shutterbug.pendingAdvancementName);

            String folderName = (world != null ? world + "/advancements" : "advancements");

            File targetDir = new File(screenshotsDir, folderName);
            targetDir.mkdirs();

            File finalFile = getAvailableFile(targetDir, date + "_" + formattedName);

            // Reset BOTH variables so they absolutely cannot leak into a manual screenshot
            Shutterbug.pendingAdvancementName = null;
            Shutterbug.isAdvancementScreenshot = false;

            cir.setReturnValue(finalFile);
        }

        // 2. MANUAL SCREENSHOTS (F2)
        else if (world != null) {
            File targetDir = new File(screenshotsDir, world);
            targetDir.mkdirs();

            File finalFile = getAvailableFile(targetDir, date);

            cir.setReturnValue(finalFile);
        }
    }

    private static File getAvailableFile(File directory, String baseName) {
        int i = 1;
        File file;
        while (true) {
            String suffix = (i == 1) ? "" : "_" + i;
            file = new File(directory, baseName + suffix + ".png");
            if (!file.exists()) {
                return file;
            }
            i++;
        }
    }
}