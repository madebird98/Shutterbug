package com.shutterbug.metadata;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.InflaterInputStream;

/**
 * Reads and writes PNG text chunks (tEXt / iTXt / zTXt) by working on the raw file bytes, so the image data
 * itself is never decoded or re-encoded. Pure Java, no Minecraft classes, safe to call from any thread.
 */
public final class PngText {
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final int MAX_KEYWORD = 79;

    private PngText() {}

    public static boolean isPng(byte[] bytes) {
        return bytes != null && bytes.length >= SIGNATURE.length
                && Arrays.equals(Arrays.copyOf(bytes, SIGNATURE.length), SIGNATURE);
    }

    /** One raw chunk: everything between the length field and the CRC. */
    public record Chunk(String type, byte[] data) {
        public boolean isText() {
            return type.equals("tEXt") || type.equals("iTXt") || type.equals("zTXt");
        }

        /** The keyword of a text chunk (the bytes before the first NUL). */
        public String keyword() {
            int end = 0;
            while (end < data.length && data[end] != 0) end++;
            return new String(data, 0, end, StandardCharsets.ISO_8859_1);
        }
    }

    // ================================================================== reading

    /** All chunks of a PNG, in file order. Returns an empty list for anything that is not a valid PNG. */
    public static List<Chunk> chunks(byte[] png) {
        List<Chunk> out = new ArrayList<>();
        if (!isPng(png)) return out;
        int pos = SIGNATURE.length;
        while (pos + 12 <= png.length) {
            int len = readInt(png, pos);
            if (len < 0 || pos + 12L + len > png.length) break;
            String type = new String(png, pos + 4, 4, StandardCharsets.ISO_8859_1);
            out.add(new Chunk(type, Arrays.copyOfRange(png, pos + 8, pos + 8 + len)));
            pos += 12 + len;
            if (type.equals("IEND")) break;
        }
        return out;
    }

    /** The text chunks only, as raw chunks (so they can be copied into another PNG unchanged). */
    public static List<Chunk> textChunks(byte[] png) {
        List<Chunk> out = new ArrayList<>();
        for (Chunk c : chunks(png)) {
            if (c.isText()) out.add(c);
        }
        return out;
    }

    /** Keyword -> text for every readable text chunk. The first chunk wins if a keyword repeats. */
    public static Map<String, String> read(byte[] png) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Chunk c : chunks(png)) {
            if (!c.isText()) continue;
            try {
                String[] kv = decode(c);
                if (kv != null) out.putIfAbsent(kv[0], kv[1]);
            } catch (IOException | RuntimeException ignored) {
                // a broken chunk should not hide the others
            }
        }
        return out;
    }

    public static Map<String, String> read(Path file) {
        try {
            return read(Files.readAllBytes(file));
        } catch (IOException e) {
            return new LinkedHashMap<>();
        }
    }

    private static String[] decode(Chunk c) throws IOException {
        byte[] d = c.data();
        int nul = indexOf(d, 0);
        if (nul <= 0) return null;
        String key = new String(d, 0, nul, StandardCharsets.ISO_8859_1);
        switch (c.type()) {
            case "tEXt":
                return new String[]{key, new String(d, nul + 1, d.length - nul - 1, StandardCharsets.ISO_8859_1)};
            case "zTXt": {
                byte[] text = inflate(Arrays.copyOfRange(d, nul + 2, d.length));
                return new String[]{key, new String(text, StandardCharsets.ISO_8859_1)};
            }
            case "iTXt": {
                int p = nul + 1;
                boolean compressed = d[p] != 0;
                p += 2; // compression flag + method
                int langEnd = indexOf(d, p);
                int transEnd = indexOf(d, langEnd + 1);
                byte[] text = Arrays.copyOfRange(d, transEnd + 1, d.length);
                if (compressed) text = inflate(text);
                return new String[]{key, new String(text, StandardCharsets.UTF_8)};
            }
            default:
                return null;
        }
    }

    // ================================================================== writing

    /**
     * A text chunk for one keyword. Plain ASCII values use tEXt (readable by every tool), anything else
     * uses iTXt so world names with accents or emoji survive.
     */
    public static Chunk textChunk(String keyword, String value) {
        String key = cleanKeyword(keyword);
        String text = value == null ? "" : value;
        boolean ascii = text.chars().allMatch(ch -> ch >= 0x20 && ch < 0x7F || ch == '\n');
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(key.getBytes(StandardCharsets.ISO_8859_1));
        out.write(0);
        if (ascii) {
            out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
            return new Chunk("tEXt", out.toByteArray());
        }
        out.write(0); // not compressed
        out.write(0); // compression method
        out.write(0); // empty language tag
        out.write(0); // empty translated keyword
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        return new Chunk("iTXt", out.toByteArray());
    }

    public static List<Chunk> textChunks(Map<String, String> values) {
        List<Chunk> out = new ArrayList<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            out.add(textChunk(e.getKey(), e.getValue()));
        }
        return out;
    }

    /**
     * Returns a copy of the PNG with the given chunks added right before the first IDAT chunk (so readers that
     * stop at the image data still see them). Existing text chunks with the same keywords are dropped first.
     * Returns the input unchanged if it is not a PNG.
     */
    public static byte[] withText(byte[] png, Collection<Chunk> add) {
        if (!isPng(png) || add.isEmpty()) return png;
        List<String> replaced = new ArrayList<>();
        for (Chunk c : add) replaced.add(c.keyword());

        ByteArrayOutputStream out = new ByteArrayOutputStream(png.length + 4096);
        out.writeBytes(SIGNATURE);
        boolean inserted = false;
        for (Chunk c : chunks(png)) {
            if (c.isText() && replaced.contains(c.keyword())) continue;
            if (!inserted && (c.type().equals("IDAT") || c.type().equals("IEND"))) {
                for (Chunk a : add) writeChunk(out, a);
                inserted = true;
            }
            writeChunk(out, c);
        }
        return out.toByteArray();
    }

    /**
     * Returns a copy of the PNG without any text chunks (tEXt, iTXt, zTXt), e.g. before sharing it.
     * Returns the input unchanged if it is not a PNG or has no text.
     */
    public static byte[] withoutText(byte[] png) {
        if (!isPng(png)) return png;
        List<Chunk> all = chunks(png);
        if (all.stream().noneMatch(Chunk::isText)) return png;
        ByteArrayOutputStream out = new ByteArrayOutputStream(png.length);
        out.writeBytes(SIGNATURE);
        for (Chunk c : all) {
            if (!c.isText()) writeChunk(out, c);
        }
        return out.toByteArray();
    }

    /** Adds text to a PNG file on disk (written to a temp file first, then moved over the original). */
    public static void addToFile(Path file, Map<String, String> values) throws IOException {
        byte[] png = Files.readAllBytes(file);
        if (!isPng(png)) return;
        byte[] updated = withText(png, textChunks(values));
        FileWrite.replace(file, updated);
    }

    // ================================================================== helpers

    private static String cleanKeyword(String keyword) {
        StringBuilder sb = new StringBuilder();
        for (char ch : keyword.toCharArray()) {
            if (ch >= 0x20 && ch <= 0xFF && ch != 0x7F) sb.append(ch);
        }
        String k = sb.toString().strip();
        if (k.isEmpty()) k = "Comment";
        return k.length() > MAX_KEYWORD ? k.substring(0, MAX_KEYWORD) : k;
    }

    private static void writeChunk(ByteArrayOutputStream out, Chunk c) {
        byte[] type = c.type().getBytes(StandardCharsets.ISO_8859_1);
        writeInt(out, c.data().length);
        out.writeBytes(type);
        out.writeBytes(c.data());
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(c.data());
        writeInt(out, (int) crc.getValue());
    }

    private static int readInt(byte[] b, int p) {
        return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v >>> 24);
        out.write(v >>> 16);
        out.write(v >>> 8);
        out.write(v);
    }

    private static int indexOf(byte[] b, int from) {
        for (int i = Math.max(0, from); i < b.length; i++) {
            if (b[i] == 0) return i;
        }
        return b.length;
    }

    private static byte[] inflate(byte[] data) throws IOException {
        try (InflaterInputStream in = new InflaterInputStream(new java.io.ByteArrayInputStream(data))) {
            return in.readNBytes(1 << 20); // text, so 1 MB is plenty
        }
    }
}
