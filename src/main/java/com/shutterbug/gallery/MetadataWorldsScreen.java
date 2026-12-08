package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The worlds and servers that have their own metadata settings. */
public class MetadataWorldsScreen extends WorldListScreen {

    public MetadataWorldsScreen(Screen parent) {
        super("Metadata: World & Server Settings", parent);
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    /** The override map's keys as a list the shared screen can add to and remove from. */
    @Override
    protected List<String> worlds() {
        Map<String, ModConfig.WorldMetadata> map = cfg().metadataWorlds;
        return new AbstractList<>() {
            @Override
            public String get(int index) {
                return new ArrayList<>(map.keySet()).get(index);
            }

            @Override
            public int size() {
                return map.size();
            }

            @Override
            public void add(int index, String name) {
                map.putIfAbsent(name, new ModConfig.WorldMetadata());
            }

            @Override
            public String remove(int index) {
                String name = get(index);
                map.remove(name);
                return name;
            }

            @Override
            public boolean remove(Object name) {
                return map.remove(name) != null;
            }

            @Override
            public boolean contains(Object name) {
                return map.containsKey(name);
            }

            @Override
            public void clear() {
                map.clear();
            }
        };
    }

    @Override
    protected void initOptions() {
        // nothing above the list: each world's settings are on its own page (Edit)
    }

    @Override
    protected void addRowButtons(String world, int right, int y) {
        this.addRenderableWidget(Button.builder(Component.literal("Edit"), b -> edit(world))
                .tooltip(Tips.of("Choose what is saved in " + world))
                .bounds(right - 44, y, 44, 20).build());
    }

    @Override
    protected int rowButtonsWidth() {
        return 60 + 3 + 44;
    }

    @Override
    protected String rowDetail(String world) {
        ModConfig.WorldMetadata o = cfg().metadataWorlds.get(world);
        if (o == null || o.isEmpty()) return "same as global";
        if (o.enabled != null && !o.enabled) return "metadata off";
        String fields = o.fields.isEmpty() ? "" : o.fields.size() + (o.fields.size() == 1 ? " field" : " fields") + " changed";
        if (o.enabled != null) return fields.isEmpty() ? "metadata on" : "on, " + fields;
        return fields;
    }

    @Override
    protected void afterAdd(String world) {
        edit(world);
    }

    private void edit(String world) {
        GalleryCompat.setScreen(this.minecraft, new MetadataSettingsScreen(this, world));
    }

    @Override
    protected String[] description() {
        return new String[]{
                "Worlds and servers listed here use their own settings instead of the global ones.",
                "Add one, then pick what is saved there (or turn metadata off there completely)."
        };
    }

    @Override
    protected String listHeading() {
        return "Own settings";
    }

    @Override
    protected String emptyText() {
        return "None yet - every world and server uses the global settings.";
    }

    @Override
    protected String clearHeading() {
        return "Remove all world settings?";
    }

    @Override
    protected List<String> clearLines() {
        return List.of("Every world and server will use the global settings again.");
    }

    @Override
    protected void save() {
        cfg().save();
    }
}
