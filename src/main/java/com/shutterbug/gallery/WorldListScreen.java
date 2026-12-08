package com.shutterbug.gallery;

import com.shutterbug.Shutterbug;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A settings page built around a list of world / server names: one option row at the top, an "add this world"
 * button, a box to add any name, and the list with a Remove button per row. Used for the advancement screenshot
 * whitelist and the metadata blacklist.
 */
abstract class WorldListScreen extends Screen {
    private static final int ROW_H = 22;
    private static final int LIST_TOP = 136;
    private static final int FOOTER_H = 34;
    /** y of the option row subclasses fill in {@link #initOptions}. */
    protected static final int OPTIONS_Y = 44;

    private final Screen parent;
    private EditBox nameBox;
    private Button addButton;
    private String typedName = "";
    private int firstRow; // scroll position in the list, in rows
    protected int listX;
    protected int listW;

    protected WorldListScreen(String title, Screen parent) {
        super(Component.literal(title));
        this.parent = parent;
    }

    /** The list being edited (live config list). */
    protected abstract List<String> worlds();

    /** Adds the widgets of the option row at {@link #OPTIONS_Y}, spanning listX..listX+listW. */
    protected abstract void initOptions();

    /** Two short lines under the title. */
    protected abstract String[] description();

    /** "Whitelisted" / "Blacklisted". */
    protected abstract String listHeading();

    protected abstract String emptyText();

    protected abstract String clearHeading();

    protected abstract List<String> clearLines();

    protected abstract void save();

    @Override
    protected void init() {
        listW = Math.min(320, this.width - 20);
        listX = (this.width - listW) / 2;

        initOptions();

        // current world
        String current = Shutterbug.getCurrentWorldName();
        boolean listed = current != null && worlds().contains(current);
        Button currentButton = this.addRenderableWidget(Button.builder(
                Component.literal(current == null ? "Not in a world"
                        : (listed ? "Remove this world" : "Add this world")),
                b -> {
                    if (current == null) return;
                    if (worlds().contains(current)) {
                        worlds().remove(current);
                        save();
                        rebuildWidgets();
                    } else {
                        worlds().add(current);
                        save();
                        rebuildWidgets();
                        afterAdd(current);
                    }
                }).bounds(listX + listW - 120, 70, 120, 20).build());
        currentButton.active = current != null;

        // add by name (for worlds/servers you are not in right now)
        int addW = 50;
        nameBox = new EditBox(this.font, listX + 1, 97, listW - addW - 6, 18, Component.literal("World or server name"));
        nameBox.setMaxLength(100);
        nameBox.setHint(Component.literal("World or server name..."));
        nameBox.setValue(typedName);
        nameBox.setResponder(s -> {
            typedName = s;
            updateAddButton();
        });
        this.addRenderableWidget(nameBox);
        addButton = this.addRenderableWidget(Button.builder(Component.literal("Add"), b -> addTyped())
                .bounds(listX + listW - addW, 96, addW, 20).build());
        updateAddButton();

        // the list: one Remove button per visible row
        clampScroll();
        int rows = visibleRows();
        for (int i = 0; i < rows && firstRow + i < worlds().size(); i++) {
            String world = worlds().get(firstRow + i);
            int y = LIST_TOP + i * ROW_H;
            this.addRenderableWidget(Button.builder(Component.literal("Remove"), b -> {
                worlds().remove(world);
                save();
                rebuildWidgets();
            }).bounds(listX + listW - 60, y + 1, 60, 20).build());
            addRowButtons(world, listX + listW - 60 - 3, y + 1);
        }

        // footer
        int fy = this.height - 28;
        Button clear = this.addRenderableWidget(Button.builder(Component.literal("Clear All"), b ->
                GalleryCompat.setScreen(this.minecraft, DialogScreen.confirm(this, clearHeading(), clearLines(),
                        "Clear", input -> {
                            worlds().clear();
                            save();
                            return null;
                        })))
                .bounds(this.width / 2 - 154, fy, 150, 20).build());
        clear.active = !worlds().isEmpty();
        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 + 4, fy, 150, 20).build());
    }

    private String cleanedTyped() {
        String name = Shutterbug.cleanName(typedName.trim());
        return name == null ? "" : name.trim();
    }

    private void updateAddButton() {
        if (addButton == null) return;
        String name = cleanedTyped();
        addButton.active = !name.isEmpty() && !worlds().contains(name);
    }

    private void addTyped() {
        String name = cleanedTyped();
        if (name.isEmpty() || worlds().contains(name)) return;
        worlds().add(name);
        save();
        typedName = "";
        firstRow = Integer.MAX_VALUE; // scroll to the new entry
        rebuildWidgets();
        afterAdd(name);
    }

    /** Extra buttons for one row, placed right-to-left ending at {@code right}. */
    protected void addRowButtons(String world, int right, int y) {}

    /** Width the row buttons take, so the name and detail text stop before them. */
    protected int rowButtonsWidth() {
        return 60;
    }

    /** Short grey text shown right of a row's name, or null. */
    protected String rowDetail(String world) {
        return null;
    }

    /** Called after a world was added (by name or as the current world). */
    protected void afterAdd(String world) {}

    private int visibleRows() {
        return Math.max(1, (this.height - FOOTER_H - LIST_TOP - 14) / ROW_H); // room for the "scroll for more" line
    }

    private void clampScroll() {
        firstRow = Math.max(0, Math.min(firstRow, worlds().size() - visibleRows()));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseY >= LIST_TOP && scrollY != 0 && worlds().size() > visibleRows()) {
            int before = firstRow;
            firstRow -= (int) Math.signum(scrollY);
            clampScroll();
            if (firstRow != before) rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (nameBox != null && nameBox.isFocused() && GalleryCompat.isEnter(GalleryCompat.key(event))) {
            addTyped();
            return true;
        }
        return super.keyPressed(event);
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
        int cx = this.width / 2;
        GalleryCompat.centeredText(g, this.font, this.title.getString(), cx, 10, 0xFFFFFFFF, true);
        String[] desc = description();
        for (int i = 0; i < desc.length && i < 2; i++) {
            GalleryCompat.centeredText(g, this.font, Fmt.ellipsize(this.font, desc[i], this.width - 20),
                    cx, 24 + i * 9, 0xFFAAAAAA, false);
        }

        String current = Shutterbug.getCurrentWorldName();
        String currentText = current == null ? "Current world: (none - open a world or server)" : "Current world: " + current;
        GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, currentText, listW - 126), listX, 76, 0xFFFFFFFF, false);

        List<String> worlds = worlds();
        String header = listHeading() + " (" + worlds.size() + ")";
        GalleryCompat.text(g, this.font, header, listX, LIST_TOP - 12, 0xFFFFFFFF, false);
        GalleryCompat.fill(g, listX + this.font.width(header) + 6, LIST_TOP - 8, listX + listW, LIST_TOP - 7, 0xFF404040);

        if (worlds.isEmpty()) {
            GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, emptyText(), listW - 8),
                    listX + 4, LIST_TOP + 6, 0xFF808080, false);
            return;
        }
        int rows = visibleRows();
        for (int i = 0; i < rows && firstRow + i < worlds.size(); i++) {
            String world = worlds.get(firstRow + i);
            int y = LIST_TOP + i * ROW_H;
            if ((firstRow + i) % 2 == 0) {
                GalleryCompat.fill(g, listX, y, listX + listW, y + ROW_H, 0x30FFFFFF);
            }
            int color = world.equals(current) ? 0xFF80FF80 : 0xFFDDDDDD;
            int textRight = listX + listW - rowButtonsWidth() - 8;
            String detail = rowDetail(world);
            if (detail != null) {
                int dw = this.font.width(detail);
                GalleryCompat.text(g, this.font, detail, textRight - dw, y + 7, 0xFF909090, false);
                textRight -= dw + 8;
            }
            GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, world, textRight - listX - 5), listX + 5, y + 7, color, false);
        }
        if (worlds.size() > rows) {
            String more = (firstRow + 1) + "-" + Math.min(worlds.size(), firstRow + rows) + " of " + worlds.size()
                    + "  (scroll for more)";
            GalleryCompat.text(g, this.font, more, listX, LIST_TOP + rows * ROW_H + 2, 0xFF808080, false);
        }
    }
}
