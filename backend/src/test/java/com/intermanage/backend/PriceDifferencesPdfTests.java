package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.basedelivery.component.PriceDifferencesPdf;
import com.intermanage.backend.basedelivery.component.PriceDifferencesPdf.Line;
import com.intermanage.backend.common.component.PdfFonts;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Wydruk różnic cen weryfikacji: marża od sprzedaży brutto jak w Mercalys (zakup 2,49, VAT 5%, sprzedaż 3,49 =
 * 23,89%), różnica ceny i marży = aktualna − Cena BL. {@code -DargLine=-Dpricediff.pdf.out=<folder>} zapisuje próbkę.
 */
class PriceDifferencesPdfTests {

    private final PriceDifferencesPdf pdf = new PriceDifferencesPdf(new PdfFonts());

    @Test
    void printsMarginsAndDifferences() throws IOException {
        List<Line> lines = List.of(
                new Line("6134334", "5900531000202", "POMIDOR MALINOWY LUZ", "LUZ", new BigDecimal("2.49"),
                        new BigDecimal("5"), new BigDecimal("3.49"), new BigDecimal("3.99")),
                new Line("6137570", "5905670197279", "OGÓREK ZIELONY", null, new BigDecimal("4.10"),
                        new BigDecimal("5"), new BigDecimal("6.99"), new BigDecimal("5.99")));
        byte[] content = pdf.pdf(new PriceDifferencesPdf.Report("10023 Zielona Góra", "Weryfikacja dostawy z bazy",
                "09516052459", LocalDate.of(2026, 12, 8), lines));
        String out = System.getProperty("pricediff.pdf.out");
        if (out != null) Files.write(Path.of(out, "roznice-cen.pdf"), content);

        String text = new PdfTextExtractor(new PdfReader(content)).getTextFromPage(1);
        assertThat(text).contains("09516052459", "5900531000202", "23,89%", "32,83%", "-0,50", "-8,94 pp", "+1,00",
                "Taniej niż BL");
    }
}
