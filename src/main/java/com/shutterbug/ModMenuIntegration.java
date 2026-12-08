package com.shutterbug;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.shutterbug.gallery.SettingsScreen;

/**
 * The config button in Mod Menu's mod list opens the mod's settings. Mod Menu is optional: this class is only an
 * entrypoint Mod Menu itself loads, so without Mod Menu installed it is never touched.
 */
public class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return SettingsScreen::new;
    }
}
