package com.intermanage.backend.common.component;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

/** Strony PDF-a (skanu dokumentu) jako zdjęcia JPG, do miejsc, które pokazują tylko zdjęcia. */
public final class PdfPages {

    /** WZ ma 1-3 strony; dalsze strony dużego pliku pomijamy. */
    static final int MAX_PAGES = 10;
    /** Dłuższy bok zdjęcia, jak przy zdjęciach z telefonu zmniejszanych w przeglądarce. */
    static final int LONG_SIDE = 2400;

    static {
        // Wtyczka JBIG2 (czarno-białe skany) jest w pliku jar aplikacji; bez tego zależy od wątku, który był pierwszy.
        ImageIO.scanForPlugins();
    }

    private PdfPages() {
    }

    public static int count(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        }
    }

    /** Tekst PDF-a wierszami od góry; skan bez warstwy tekstu daje pusty. */
    public static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }

    /** Wybrane strony (od 1) jako osobny PDF, np. jeden dokument ze skanu kilku. */
    public static byte[] subset(byte[] pdf, List<Integer> pages) throws IOException {
        try (PDDocument source = Loader.loadPDF(pdf); PDDocument target = new PDDocument()) {
            for (int page : pages) {
                target.importPage(source.getPage(page - 1));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            target.save(out);
            return out.toByteArray();
        }
    }

    public static List<byte[]> jpegs(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            List<byte[]> pages = new ArrayList<>();
            for (int i = 0; i < Math.min(document.getNumberOfPages(), MAX_PAGES); i++) {
                PDRectangle box = document.getPage(i).getCropBox();
                float scale = LONG_SIDE / Math.max(box.getWidth(), box.getHeight());
                BufferedImage image = renderer.renderImage(i, scale, ImageType.RGB);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "jpg", out)) {
                    throw new IOException("Brak zapisu JPG");
                }
                pages.add(out.toByteArray());
            }
            return pages;
        }
    }
}
