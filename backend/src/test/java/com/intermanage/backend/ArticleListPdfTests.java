package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.sales.component.ArticleListColumn;
import com.intermanage.backend.sales.component.ArticleListPdf;
import com.intermanage.backend.sales.dto.ArticleListReport;
import com.intermanage.backend.sales.dto.ArticleListReport.Item;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfReader;

/**
 * Kod kreskowy na wydruku listy artykułów, przy kilku i przy wszystkich kolumnach.
 * {@code -DargLine=-Darticlelist.pdf.out=<folder>} zapisuje próbki.
 */
class ArticleListPdfTests {

    private static final List<Item> ITEMS = List.of(item("0000006134334", "5900531000201", "POMIDOR MALINOWY LUZ"),
            item("0000006137570", "59005315", "OGÓREK ZIELONY"), item("0000006137571", "2400123", "CHLEB WIEJSKI"),
            item("0000006137572", null, "ARTYKUŁ BEZ KODU"));

    private final ArticleListPdf pdf = new ArticleListPdf(new PdfFonts());

    @Test
    void printsBarcodeForEveryArticleWithEan() throws IOException {
        assertThat(barcodes("waska", List.of(ArticleListColumn.BARCODE, ArticleListColumn.NAME,
                ArticleListColumn.STOCK))).isEqualTo(3);
        assertThat(barcodes("domyslna", List.of(ArticleListColumn.ITM8, ArticleListColumn.BARCODE,
                ArticleListColumn.NAME, ArticleListColumn.BRAND, ArticleListColumn.STOCK,
                ArticleListColumn.PURCHASE_PRICE, ArticleListColumn.SALE_PRICE, ArticleListColumn.MARGIN,
                ArticleListColumn.STOCK_VALUE, ArticleListColumn.LAST_SUPPLIER))).isEqualTo(3);
        assertThat(barcodes("wszystkie", List.of(ArticleListColumn.values()))).isEqualTo(3);
        assertThat(barcodes("same-kody", List.of(ArticleListColumn.BARCODE))).isEqualTo(3);
        assertThat(barcodes("bez-kodow", List.of(ArticleListColumn.EAN, ArticleListColumn.NAME))).isZero();
    }

    /** Każdy kod kreskowy to osobny szablon (XObject) na stronie, jeden ma też stopka z liczbą stron. */
    private int barcodes(String name, List<ArticleListColumn> columns) throws IOException {
        ArticleListReport report = new ArticleListReport("10023", "Zielona Góra",
                LocalDateTime.of(2026, 12, 29, 6, 30), ITEMS.size(), BigDecimal.TEN, BigDecimal.TEN, 300, List.of(),
                List.of(), null);
        byte[] content = pdf.pdf(report, columns, ITEMS, 0, true, List.of(), "Test");
        String out = System.getProperty("articlelist.pdf.out");
        if (out != null) Files.write(Path.of(out, "lista-" + name + ".pdf"), content);
        try (PdfReader reader = new PdfReader(content)) {
            assertThat(reader.getNumberOfPages()).isEqualTo(1);
            return reader.getPageN(1).getAsDict(PdfName.RESOURCES).getAsDict(PdfName.XOBJECT).getKeys().size() - 1;
        }
    }

    private static Item item(String itm8, String ean, String name) {
        BigDecimal two = new BigDecimal("2.49");
        return new Item(itm8, ean, name, "LUZ", "HURTOWNIA", "01", "OWOCE", "0101", "WARZYWA", "010101", "POMIDORY",
                BigDecimal.TEN, BigDecimal.ONE, two, new BigDecimal("3.49"), 5, new BigDecimal("23.89"), two, two,
                "szt", BigDecimal.ONE, BigDecimal.TEN, true, (short) 0, "N", 5, "0702", true, two, two,
                LocalDate.of(2026, 12, 27), LocalDate.of(2027, 1, 3), LocalDate.of(2026, 12, 20), "00538",
                "BAZA MROCZEŃ", true);
    }
}
