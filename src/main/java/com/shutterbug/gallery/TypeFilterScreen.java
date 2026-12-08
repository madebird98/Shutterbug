package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.DeathType;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which kinds of death, or which advancement rarities, get an automatic screenshot: either the global choice
 * (world null) or one world's own. A world starts out following the global choice; switching that off gives it
 * its own copy to change.
 */
public class TypeFilterScreen extends Screen {

    /** One kind that can be switched on or off. */
    public record Option(String key, String label, String description) {}

    public static final List<Option> ADVANCEMENT_TYPES = List.of(
            new Option("TASK", "Normal", "Ordinary advancements (square frame, \"has made the advancement\")"),
            new Option("GOAL", "Goal", "Goals (rounded frame, \"has reached the goal\")"),
            new Option("CHALLENGE", "Challenge", "Challenges, the rarest (spiky frame, \"has completed the challenge\")"));

    private final Screen parent;
    private final String world;          // null: the global choice
    private final String what;           // "death" / "advancement", for the texts
    private final String heading;
    private final List<Option> options;
    private final List<String> globalOff;
    private final Map<String, List<String>> worldOff;
    private final boolean deathExtras;   // the "death screen in the picture" toggle (global page only)

    private final Map<String, Button> optionButtons = new LinkedHashMap<>();
    private Button globalButton;
    private Button allButton;
    private Button noneButton;
    private Button screenButton;
    private int headingY;

    private TypeFilterScreen(Screen parent, String world, String title, String what, String heading, List<Option> options,
                             List<String> globalOff, Map<String, List<String>> worldOff, boolean deathExtras) {
        super(Component.literal(world == null ? title : title + " - " + world));
        this.parent = parent;
        this.world = world;
        this.what = what;
        this.heading = heading;
        this.options = options;
        this.globalOff = globalOff;
        this.worldOff = worldOff;
        this.deathExtras = deathExtras;
    }

    private static ModConfig cfg() {
        return Shutterbug.config;
    }

    public static TypeFilterScreen deaths(Screen parent, String world) {
        List<Option> options = new ArrayList<>();
        for (DeathType t : DeathType.values()) options.add(new Option(t.name(), t.label, t.description));
        return new TypeFilterScreen(parent, world, world == null ? "Death Types (Global)" : "Death Types", "death",
                "Take a screenshot when I die from:", options, cfg().deathTypesOff, cfg().deathWorldTypesOff, world == null);
    }

    public static TypeFilterScreen events(Screen parent, String world) {
        List<Option> options = new ArrayList<>();
        for (com.shutterbug.EventType t : com.shutterbug.EventType.values()) {
            options.add(new Option(t.name(), t.label, t.description));
        }
        return new TypeFilterScreen(parent, world, world == null ? "Event Types (Global)" : "Event Types", "event",
                "Take a screenshot for:", options, cfg().eventTypesOff, cfg().eventWorldTypesOff, false);
    }

    public static TypeFilterScreen advancements(Screen parent, String world) {
        return new TypeFilterScreen(parent, world, world == null ? "Advancement Rarities (Global)" : "Advancement Rarities",
                "advancement", "Take a screenshot when I earn:", ADVANCEMENT_TYPES, cfg().advancementTypesOff,
                cfg().advancementWorldTypesOff, false);
    }

    /** The grey text next to a world in its list: whether it has its own choice. */
    public static String detail(List<String> own, int total) {
        if (own == null) return "global types";
        int on = Math.max(0, total - own.size());
        return "own: " + (on == total ? "all" : on == 0 ? "none" : on + " of " + total);
    }

    /** The list in use: the world's own, or the global one when the world follows it. */
    private List<String> off() {
        if (world == null) return globalOff;
        List<String> own = worldOff.get(world);
        return own != null ? own : globalOff;
    }

    private boolean followsGlobal() {
        return world != null && !worldOff.containsKey(world);
    }

    @Override
    protected void init() {
        optionButtons.clear();
        int w = Math.min(320, this.width - 20);
        int x = this.width / 2 - w / 2;
        int half = (w - 4) / 2;
        int rows = (options.size() + 1) / 2;
        int topRows = (world != null ? 1 : 0) + (deathExtras ? 1 : 0);
        int contentH = topRows * 24 + 18 + rows * 24 + 24;
        int y = Math.max(28, (this.height - 34 - contentH) / 2 + 6);

        if (world != null) {
            globalButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                        if (worldOff.containsKey(world)) {
                            worldOff.remove(world);
                        } else {
                            worldOff.put(world, new ArrayList<>(globalOff)); // start from the global choice
                        }
                        save();
                    })
                    .tooltip(Tips.of(
                            "On: this world uses the global choice, and follows it when that changes.\n"
                                    + "Off: this world has its own."))
                    .bounds(x, y, w, 20).build());
            y += 24;
        }
        if (deathExtras) {
            screenButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
                        cfg().deathShowScreen = !cfg().deathShowScreen;
                        save();
                    })
                    .tooltip(Tips.of(
                            "On: the picture shows the \"You died!\" screen.\n"
                                    + "Off: just the world where you died.\n"
                                    + "This is the same in every world."))
                    .bounds(x, y, w, 20).build());
            y += 24;
        }
        y += 18;
        headingY = y - 12;

        for (int i = 0; i < options.size(); i++) {
            Option option = options.get(i);
            int bx = i % 2 == 0 ? x : x + half + 4;
            int by = y + (i / 2) * 24;
            // an odd one out at the end gets the whole row
            int bw = i % 2 == 0 ? (i == options.size() - 1 ? w : half) : w - half - 4;
            Button b = this.addRenderableWidget(Button.builder(Component.empty(), btn -> {
                        List<String> off = off();
                        if (!off.remove(option.key())) off.add(option.key());
                        save();
                    })
                    .tooltip(Tips.of(option.description()))
                    .bounds(bx, by, bw, 20).build());
            optionButtons.put(option.key(), b);
        }
        y += rows * 24;
        allButton = this.addRenderableWidget(Button.builder(Component.literal("All"), b -> {
            off().clear();
            save();
        }).bounds(x, y, half, 20).build());
        noneButton = this.addRenderableWidget(Button.builder(Component.literal("None"), b -> {
            List<String> off = off();
            off.clear();
            for (Option o : options) off.add(o.key());
            save();
        }).bounds(x + half + 4, y, w - half - 4, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 100, this.height - 28, 200, 20).build());
        updateLabels();
    }

    private void save() {
        cfg().save();
        updateLabels();
    }

    private void updateLabels() {
        boolean follows = followsGlobal();
        if (globalButton != null) {
            globalButton.setMessage(Component.literal("Use the global " + what + " settings: " + (follows ? "On" : "Off")));
        }
        if (screenButton != null) {
            screenButton.setMessage(Component.literal("Death screen in the picture: " + (cfg().deathShowScreen ? "On" : "Off")));
        }
        List<String> off = off();
        for (Map.Entry<String, Button> e : optionButtons.entrySet()) {
            String label = options.stream().filter(o -> o.key().equals(e.getKey())).findFirst().map(Option::label).orElse(e.getKey());
            e.getValue().setMessage(Component.literal(label + ": " + (off.contains(e.getKey()) ? "Off" : "On")));
            e.getValue().active = !follows; // a world following the global choice shows it but can't change it
        }
        allButton.active = !follows;
        noneButton.active = !follows;
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        super.extractRenderState(g);
        GalleryCompat.centeredText(g, this.font, this.title.getString(), this.width / 2, 12, 0xFFFFFFFF, true);
        String text = followsGlobal() ? heading + " (global)" : heading;
        GalleryCompat.centeredText(g, this.font, text, this.width / 2, headingY, 0xFFAAAAAA, false);
    }
}
