package com.plotline.backend.util;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Set;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/**
 * Profile photos are public, so only real pictures are stored: the upload must decode as a JPEG or
 * PNG, and what's saved is a fresh JPEG drawn from its pixels. Anything else (a web page, a script,
 * a file pretending to be a picture) is refused, and the photo's hidden details (location, camera)
 * are dropped along the way.
 */
public final class ProfilePhotos {

    private ProfilePhotos() {}

    public static final String NOT_A_PHOTO = "That file isn't a photo. Please choose a JPEG or PNG picture.";
    public static final String TOO_BIG = "That photo is too large. Please choose a smaller picture.";

    // the app sends at most 1024 px; this leaves room while refusing images that would take
    // too much memory to open
    static final int MAX_SIDE = 4096;
    private static final Set<String> FORMATS = Set.of("jpeg", "jpg", "png");

    /** The picture re-saved as a plain JPEG, or IllegalArgumentException (with a message for the app). */
    public static byte[] cleanJpeg(byte[] upload) {
        if (upload == null || upload.length == 0) throw new IllegalArgumentException(NOT_A_PHOTO);
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            if (in == null) throw new IllegalArgumentException(NOT_A_PHOTO);
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IllegalArgumentException(NOT_A_PHOTO);
            ImageReader reader = readers.next();
            try {
                if (!FORMATS.contains(reader.getFormatName().toLowerCase())) {
                    throw new IllegalArgumentException(NOT_A_PHOTO);
                }
                reader.setInput(in, true, true);
                // the size comes from the header, before the pixels are opened
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) throw new IllegalArgumentException(NOT_A_PHOTO);
                if (width > MAX_SIDE || height > MAX_SIDE) throw new IllegalArgumentException(TOO_BIG);
                BufferedImage picture = reader.read(0);
                return jpeg(picture);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalArgumentException known
                    && (NOT_A_PHOTO.equals(known.getMessage()) || TOO_BIG.equals(known.getMessage()))) {
                throw known;
            }
            throw new IllegalArgumentException(NOT_A_PHOTO); // damaged or unsupported (e.g. CMYK JPEG)
        }
    }

    // drawn onto white (a see-through PNG would otherwise turn black) and saved as JPEG
    private static byte[] jpeg(BufferedImage picture) throws IOException {
        BufferedImage rgb = new BufferedImage(picture.getWidth(), picture.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            g.drawImage(picture, 0, 0, null);
        } finally {
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.85f);
            writer.setOutput(ios);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
