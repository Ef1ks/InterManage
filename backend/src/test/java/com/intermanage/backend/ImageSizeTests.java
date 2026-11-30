package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.ImageSize;

/** Wymiary zdjęcia z nagłówka PNG, JPEG i WEBP (VP8X, jak zapisuje Chrome z przezroczystością). */
class ImageSizeTests {

    @Test
    void readsPngAndJpeg() throws Exception {
        assertThat(ImageSize.of(encode("png", 640, 480))).isEqualTo(new ImageSize(640, 480));
        assertThat(ImageSize.of(encode("jpg", 33, 1200))).isEqualTo(new ImageSize(33, 1200));
    }

    @Test
    void readsWebpExtendedHeader() {
        byte[] webp = new byte[40];
        put(webp, 0, "RIFF");
        put(webp, 8, "WEBPVP8X");
        // Szerokość i wysokość minus 1, po 3 bajty od tyłu: 2048 x 1536.
        webp[24] = (byte) 0xFF;
        webp[25] = 0x07;
        webp[27] = (byte) 0xFF;
        webp[28] = 0x05;
        assertThat(ImageSize.of(webp)).isEqualTo(new ImageSize(2048, 1536));
    }

    @Test
    void unknownFileHasNoSize() {
        assertThat(ImageSize.of("%PDF-1.7 to nie jest zdjęcie, tylko tekst".getBytes())).isNull();
        assertThat(ImageSize.of(new byte[5])).isNull();
    }

    private static byte[] encode(String format, int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private static void put(byte[] target, int offset, String text) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, target, offset, bytes.length);
    }
}
