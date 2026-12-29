package com.intermanage.backend.common.component;

import com.lowagie.text.Chunk;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.Barcode;
import com.lowagie.text.pdf.Barcode128;
import com.lowagie.text.pdf.BarcodeEAN;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfTemplate;

/** Kody kreskowe do skanowania z wydruków PDF (zamówienie garmażu, formularz kart produkcji). */
public final class PdfBarcodes {

    private static final float BAR_HEIGHT = 22;
    private static final float DIGITS = 7;

    /** Szerokość kolumny EAN w punktach: kreski z pustym miejscem po bokach, bez którego czytnik ich nie łapie. */
    public static final float EAN_COLUMN_WIDTH = 96;
    private static final float EAN_WIDTH = 86;
    private static final float EAN_HEIGHT = 25;
    private static final float EAN_BAR_HEIGHT = 17;
    private static final float EAN_DIGITS = 6;
    /** Odstęp kresek od tekstu nad nimi. */
    private static final float EAN_GAP = 4;

    private PdfBarcodes() {
    }

    /**
     * EAN-13 / EAN-8, gdy kod ma poprawną cyfrę kontrolną - tak jak na opakowaniu. Kody wewnętrzne sklepu
     * z błędną sumą kontrolną drukujemy jako Code 128, który czytnik odczyta dokładnie w tej postaci.
     */
    public static Image image(PdfContentByte canvas, String code, float maxWidth, float maxHeight) {
        return image(canvas, code, 0.85f, maxWidth, maxHeight);
    }

    /** Jak {@link #image(PdfContentByte, String, float, float)}, z szerokością modułu (najwęższej kreski) w punktach. */
    public static Image image(PdfContentByte canvas, String code, float moduleWidth, float maxWidth, float maxHeight) {
        return create(canvas, code, moduleWidth, maxWidth, maxHeight, BAR_HEIGHT, DIGITS);
    }

    /** EAN artykułu na wydruku: kreski, a pod nimi małe cyfry; bez kodu pusta treść, wartość spoza cyfr jako tekst. */
    public static Phrase ean(PdfContentByte canvas, String ean) {
        return ean(canvas, ean, 0);
    }

    private static Phrase ean(PdfContentByte canvas, String ean, float gap) {
        Phrase phrase = new Phrase();
        if (ean != null && !ean.isBlank() && !ean.strip().chars().allMatch(c -> c >= '0' && c <= '9')) {
            phrase.add(new Chunk(ean.strip(), new Font(Font.HELVETICA, EAN_DIGITS)));
        } else if (ean != null && !ean.isBlank()) {
            Image image = create(canvas, ean.strip(), 0.85f, EAN_WIDTH, EAN_HEIGHT, EAN_BAR_HEIGHT, EAN_DIGITS);
            phrase.add(new Chunk(gap > 0 ? lowered(canvas, image, gap) : image, 0, 0, true));
        }
        return phrase;
    }

    /** Jak {@link #ean}, w nowym wierszu pod nazwą artykułu. */
    public static void addEan(Phrase article, PdfContentByte canvas, String ean) {
        if (ean != null && !ean.isBlank()) {
            article.add(new Chunk("\n", new Font(Font.HELVETICA, EAN_DIGITS)));
            article.add(ean(canvas, ean, EAN_GAP));
        }
    }

    /** Obraz z pustym miejscem u góry: w wierszu tekstu zaczynałby się równo z dołem liter wiersza wyżej. */
    private static Image lowered(PdfContentByte canvas, Image image, float gap) {
        PdfTemplate template = canvas.createTemplate(image.getScaledWidth(), image.getScaledHeight() + gap);
        image.setAbsolutePosition(0, 0);
        template.addImage(image);
        return Image.getInstance(template);
    }

    /** Same kreski, bez cyfr: wydruk podpisuje kod sam, gdy liczba pod nim ma być inna niż treść kodu. */
    public static Image bars(PdfContentByte canvas, String code, float maxWidth, float maxHeight) {
        return create(canvas, code, 0.85f, maxWidth, maxHeight, BAR_HEIGHT, 0);
    }

    /** {@code digits}: rozmiar cyfr pod kreskami, 0 = bez cyfr. */
    private static Image create(PdfContentByte canvas, String code, float moduleWidth, float maxWidth, float maxHeight,
            float barHeight, float digits) {
        Barcode barcode;
        if (isValidEan(code)) {
            BarcodeEAN ean = new BarcodeEAN();
            ean.setCodeType(code.length() == 13 ? Barcode.EAN13 : Barcode.EAN8);
            barcode = ean;
        } else {
            barcode = new Barcode128();
            barcode.setCodeType(Barcode.CODE128);
        }
        barcode.setCode(code);
        barcode.setBarHeight(barHeight);
        barcode.setX(moduleWidth);
        if (digits > 0) {
            barcode.setSize(digits);
            barcode.setBaseline(digits);
        } else {
            barcode.setFont(null);
        }
        Image image = barcode.createImageWithBarcode(canvas, null, null);
        image.scaleToFit(maxWidth, maxHeight);
        return image;
    }

    public static boolean isValidEan(String code) {
        if (code == null || !(code.length() == 13 || code.length() == 8) || !code.chars().allMatch(Character::isDigit)) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < code.length() - 1; i++) {
            int digit = code.charAt(code.length() - 2 - i) - '0';
            sum += i % 2 == 0 ? digit * 3 : digit;
        }
        return (10 - sum % 10) % 10 == code.charAt(code.length() - 1) - '0';
    }
}
