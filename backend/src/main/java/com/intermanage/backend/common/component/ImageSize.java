package com.intermanage.backend.common.component;

/**
 * Wymiary zdjęcia z nagłówka pliku (PNG, JPEG, WEBP, GIF), bez dekodowania obrazu. {@code null}, gdy nagłówka nie da się
 * odczytać: zdjęcie i tak się pokaże, tylko bez miejsca zarezerwowanego na nie przed wczytaniem.
 */
public record ImageSize(int width, int height) {

    public static ImageSize of(byte[] content) {
        if (content == null || content.length < 30) {
            return null;
        }
        try {
            ImageSize size = png(content);
            if (size == null) {
                size = jpeg(content);
            }
            if (size == null) {
                size = webp(content);
            }
            if (size == null) {
                size = gif(content);
            }
            return size != null && size.width() > 0 && size.height() > 0 ? size : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ImageSize png(byte[] b) {
        if ((b[0] & 0xFF) != 0x89 || b[1] != 'P' || b[2] != 'N' || b[3] != 'G' || b[12] != 'I' || b[13] != 'H') {
            return null;
        }
        return new ImageSize(be32(b, 16), be32(b, 20));
    }

    private static ImageSize jpeg(byte[] b) {
        if ((b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
            return null;
        }
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                i++;
                continue;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                i += 2;
                continue;
            }
            int length = be16(b, i + 2);
            // SOF0-SOF15 bez DHT (C4), JPG (C8) i DAC (CC): wysokość, potem szerokość.
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                return new ImageSize(be16(b, i + 7), be16(b, i + 5));
            }
            if (marker == 0xDA) {
                return null;
            }
            i += 2 + length;
        }
        return null;
    }

    private static ImageSize webp(byte[] b) {
        if (b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F' || b[8] != 'W' || b[9] != 'E' || b[10] != 'B'
                || b[11] != 'P') {
            return null;
        }
        String chunk = new String(b, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return switch (chunk) {
            case "VP8 " -> new ImageSize(le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF);
            case "VP8L" -> {
                int bits = (b[21] & 0xFF) | (b[22] & 0xFF) << 8 | (b[23] & 0xFF) << 16 | (b[24] & 0xFF) << 24;
                yield new ImageSize((bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1);
            }
            case "VP8X" -> new ImageSize(le24(b, 24) + 1, le24(b, 27) + 1);
            default -> null;
        };
    }

    private static ImageSize gif(byte[] b) {
        if (b[0] != 'G' || b[1] != 'I' || b[2] != 'F') {
            return null;
        }
        return new ImageSize(le16(b, 6), le16(b, 8));
    }

    private static int be32(byte[] b, int i) {
        return (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static int be16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static int le16(byte[] b, int i) {
        return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8;
    }

    private static int le24(byte[] b, int i) {
        return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16;
    }
}
