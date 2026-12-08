package com.shutterbug.upload;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Makes uploads smaller: a 1080p screenshot is about 3 MB as PNG but about 0.5 MB as a 90% JPEG, which looks
 * the same for game screenshots and uploads several times faster. A JPEG carries none of the PNG's text chunks,
 * so the hidden details never go along.
 */
public final class ImageShrink {
    public static final float QUALITY = 0.9f;

    private ImageShrink() {}

    /** The image as a JPEG, or null if it cannot be read or encoded. Transparent parts become black. */
    public static byte[] toJpeg(byte[] image) {
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(image));
            if (src == null) return null;
            BufferedImage rgb = src;
            if (src.getType() != BufferedImage.TYPE_INT_RGB && src.getType() != BufferedImage.TYPE_3BYTE_BGR) {
                rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
                var g = rgb.createGraphics();
                g.drawImage(src, 0, 0, null);
                g.dispose();
            }
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) return null;
            ImageWriter writer = writers.next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(image.length / 4);
            try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
                writer.setOutput(out);
                writer.write(null, new IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            return bytes.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
