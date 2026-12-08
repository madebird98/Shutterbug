package com.shutterbug.gallery;

import net.minecraft.client.gui.Font;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Text formatting helpers shared by the gallery screens. */
public final class Fmt {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Fmt() {}

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    static String dateTime(long millis) {
        return DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    /**
     * Breaks a sentence into lines that fit in maxWidth GUI pixels, at spaces. A colour code (like §e) carries on
     * to the next line, so a coloured part stays coloured after the break.
     */
    public static java.util.List<String> wrap(Font font, String s, int maxWidth) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        String colour = "";
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            if (word.isEmpty()) continue;
            String candidate = line.length() == 0 ? colour + word : line + " " + word;
            if (line.length() > 0 && font.width(candidate) > maxWidth) {
                lines.add(line.toString());
                colour = lastColour(line.toString(), colour);
                line = new StringBuilder(colour + word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }

    /** The colour in effect at the end of s ("" after a reset). */
    private static String lastColour(String s, String before) {
        String colour = before;
        for (int i = 0; i + 1 < s.length(); i++) {
            if (s.charAt(i) == '§') {
                char c = Character.toLowerCase(s.charAt(i + 1));
                if (c == 'r') colour = "";
                else if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) colour = "§" + c;
            }
        }
        return colour;
    }

    /** Cuts the end of the string and adds "..." so it fits in maxWidth GUI pixels. */
    static String ellipsize(Font font, String s, int maxWidth) {
        if (maxWidth <= 0) return "";
        if (font.width(s) <= maxWidth) return s;
        String dots = "...";
        int dotsW = font.width(dots);
        if (maxWidth <= dotsW) return "";
        int end = s.length();
        while (end > 0 && font.width(s.substring(0, end)) + dotsW > maxWidth) {
            end--;
        }
        return s.substring(0, end) + dots;
    }

    /** Cuts the start of the string instead (useful for long paths). */
    static String ellipsizeStart(Font font, String s, int maxWidth) {
        if (maxWidth <= 0) return "";
        if (font.width(s) <= maxWidth) return s;
        String dots = "...";
        int dotsW = font.width(dots);
        if (maxWidth <= dotsW) return "";
        int start = 0;
        while (start < s.length() && font.width(s.substring(start)) + dotsW > maxWidth) {
            start++;
        }
        return dots + s.substring(start);
    }
}
