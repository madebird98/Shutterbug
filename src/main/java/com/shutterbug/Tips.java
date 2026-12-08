package com.shutterbug;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;

/**
 * Tooltips for the mod's buttons. Like Tooltip.create, but the text is wrapped here (at the same width vanilla uses)
 * and the first line is padded with spaces on the right to the width of the widest line.
 *
 * Why: Legendary Tooltips (with Iceberg) treats the first line of every tooltip as an item name and centers it by
 * padding it with spaces on both sides until it is as wide as the widest line, so a short first line looked
 * indented. A first line that is already that wide is left alone. Without Legendary Tooltips the trailing spaces
 * are invisible, so nothing changes.
 */
public final class Tips {
    /** Tooltip.MAX_WIDTH: where vanilla wraps tooltip text. */
    private static final int MAX_WIDTH = 170;

    private Tips() {}

    public static Tooltip of(String text) {
        return Tooltip.create(Component.literal(lay(text)), Component.literal(text));
    }

    /** The text wrapped into lines ending in "\n", the first one padded to the widest. */
    static String lay(String text) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc != null ? mc.font : null;
        if (font == null || text.isEmpty()) return text;
        // wrapped a space narrower than vanilla, so the padded first line always fits in MAX_WIDTH: when it was
        // capped there instead, it stayed a few pixels short of the widest line and still got centered
        int space = Math.max(1, font.width(" "));
        List<String> lines = new ArrayList<>();
        font.getSplitter().splitLines(text, MAX_WIDTH - space, Style.EMPTY, false,
                (style, start, end) -> lines.add(text.substring(start, end)));
        if (lines.size() < 2) return text;
        int widest = 0;
        for (String line : lines) widest = Math.max(widest, font.width(line));
        int first = font.width(lines.get(0));
        int pad = (widest - first + space - 1) / space; // at least as wide as the widest, at most MAX_WIDTH
        if (pad > 0) lines.set(0, lines.get(0) + " ".repeat(pad));
        return String.join("\n", lines);
    }
}
