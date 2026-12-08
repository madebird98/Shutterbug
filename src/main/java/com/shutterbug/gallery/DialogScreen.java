package com.shutterbug.gallery;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Function;

/** A tiny modal: either "are you sure?" or a single text field. */
public final class DialogScreen extends Screen {

    /** Runs when the player confirms. Returns the screen to show next (null = go back to the parent). */
    public interface Action {
        Screen run(String input);
    }

    private static Screen toGame;

    private final Screen parent;
    private final String heading;
    private final List<String> lines;
    private final String initialInput; // null = no text field
    private final String confirmLabel;
    private final Function<String, String> validator; // null result = valid
    private final Action action;

    private EditBox input;
    private Button confirmButton;
    private String currentInput;
    private String error;
    private int headingY;
    private int linesY;
    private int errorY;

    private DialogScreen(Screen parent, String heading, List<String> lines, String initialInput,
                         String confirmLabel, Function<String, String> validator, Action action) {
        super(Component.literal(heading));
        this.parent = parent;
        this.heading = heading;
        this.lines = lines;
        this.initialInput = initialInput;
        this.confirmLabel = confirmLabel;
        this.validator = validator;
        this.action = action;
    }

    /** Return this from an {@link Action} to close the dialog straight back to the game (no screen at all). */
    public static Screen toGame() {
        if (toGame == null) {
            toGame = new DialogScreen(null, "", List.of(), null, "", null, input -> null);
        }
        return toGame;
    }

    public static DialogScreen confirm(Screen parent, String heading, List<String> lines,
                                       String confirmLabel, Action action) {
        return new DialogScreen(parent, heading, lines, null, confirmLabel, null, action);
    }

    public static DialogScreen prompt(Screen parent, String heading, String initial, String confirmLabel,
                                      Function<String, String> validator, Action action) {
        return new DialogScreen(parent, heading, List.of(), initial, confirmLabel, validator, action);
    }

    @Override
    protected void init() {
        boolean hasInput = initialInput != null;
        int total = 16 + lines.size() * 12 + 8 + (hasInput ? 36 : 0) + 6 + 20;
        int y = Math.max(8, (this.height - total) / 2);
        int cx = this.width / 2;

        headingY = y;
        linesY = y + 16;
        int cursor = linesY + lines.size() * 12 + 8;

        if (hasInput) {
            int w = Math.min(260, this.width - 40);
            input = new EditBox(this.font, cx - w / 2, cursor, w, 18, Component.literal("Name"));
            input.setMaxLength(120);
            input.setValue(currentInput != null ? currentInput : initialInput);
            this.addRenderableWidget(input);
            cursor += 22;
            errorY = cursor;
            cursor += 14;
        }

        int buttonsY = cursor + 6;
        confirmButton = this.addRenderableWidget(
                Button.builder(Component.literal(confirmLabel), b -> confirm())
                        .bounds(cx - 104, buttonsY, 100, 20).build());
        this.addRenderableWidget(
                Button.builder(Component.literal("Cancel"), b -> onClose())
                        .bounds(cx + 4, buttonsY, 100, 20).build());

        if (input != null) {
            input.setResponder(s -> {
                currentInput = s;
                validate();
            });
            currentInput = input.getValue();
            validate();
            this.setFocused(input);
        }
    }

    private void validate() {
        if (validator == null || input == null) {
            return;
        }
        error = validator.apply(input.getValue());
        confirmButton.active = (error == null);
    }

    private void confirm() {
        if (confirmButton != null && !confirmButton.active) {
            return;
        }
        String text = input != null ? input.getValue() : "";
        Screen next = action.run(text);
        // toGame is only made when first asked for: before that it is null, the same as "back to the parent"
        GalleryCompat.setScreen(this.minecraft, next != null && next == toGame ? null : next != null ? next : parent);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (input != null && GalleryCompat.isEnter(GalleryCompat.key(event))) {
            confirm();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX(), mouseY = graphics.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = graphics.partialTicks();
        super.extractRenderState(graphics);
        int cx = this.width / 2;
        GalleryCompat.centeredText(graphics, this.font, heading, cx, headingY, 0xFFFFFFFF, true);
        for (int i = 0; i < lines.size(); i++) {
            GalleryCompat.centeredText(graphics, this.font, lines.get(i), cx, linesY + i * 12, 0xFFCCCCCC, true);
        }
        if (input != null && error != null && !error.isEmpty()) {
            GalleryCompat.centeredText(graphics, this.font, error, cx, errorY, 0xFFFF6666, true);
        }
    }
}
