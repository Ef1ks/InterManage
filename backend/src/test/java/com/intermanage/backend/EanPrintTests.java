package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.produce.component.ProducePdf;
import com.intermanage.backend.sales.component.ReportTablePdf;
import com.intermanage.backend.sales.dto.ReportTableRequest;
import com.intermanage.backend.sales.dto.ReportTableRequest.Column;
import com.intermanage.backend.sales.dto.ReportTableRequest.Kind;
import com.intermanage.backend.transfernote.component.TransferNotePdf;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfReader;

/**
 * EAN na wydrukach to kod kreskowy z cyframi pod spodem. {@code -DargLine=-Deanprint.pdf.out=<folder>} zapisuje próbki.
 */
class EanPrintTests {

    @Test
    void reportTableDrawsEanColumn() throws IOException {
        List<List<String>> rows = List.of(List.of("5900531000201", "POMIDOR MALINOWY LUZ", "-12.5", "23.89"),
                List.of("59005315", "OGÓREK ZIELONY", "1", "10"), List.of("", "BEZ KODU", "1", "10"),
                List.of("brak ż", "KOD Z LITERAMI", "1", "10"));
        byte[] content = new ReportTablePdf(new PdfFonts()).pdf(new ReportTableRequest("Ujemne stany", List.of(),
                List.of(new Column("EAN", Kind.TEXT, 15), new Column("Nazwa", Kind.TEXT, 40),
                        new Column("Stan", Kind.NUMBER, 8), new Column("Marża", Kind.PERCENT, 8)), rows),
                "sklep 10023", "Test");
        assertThat(barcodes("tabela", content)).isEqualTo(2);
    }

    @Test
    void producePriceCheckDrawsEanColumn() throws IOException {
        BigDecimal price = new BigDecimal("3.49");
        ProducePdf.Line line = new ProducePdf.Line("6134334", "5900531000201", "POMIDOR MALINOWY LUZ", BigDecimal.TEN,
                new BigDecimal("2.49"), new BigDecimal("5"), price, null, price, price, "10024", null);
        byte[] content = new ProducePdf(new PdfFonts()).pdf(new ProducePdf.Report("10023", "Faktura", "Dostawca", "1",
                LocalDate.of(2026, 12, 29), "Cena sug.", List.of(line)));
        assertThat(barcodes("warzywa", content)).isEqualTo(1);
    }

    @Test
    void transferNoteDrawsEanUnderName() throws IOException {
        byte[] content = new TransferNotePdf(new PdfFonts()).pdf(new TransferNotePdf.Print("Przesunięcie MM", "MM 1",
                LocalDate.of(2026, 12, 29), "10023", "10024", false, List.of(
                        new TransferNotePdf.Line("POMIDOR MALINOWY LUZ", "5900531000201", "6134334", BigDecimal.TEN,
                                BigDecimal.ONE),
                        new TransferNotePdf.Line("OGÓREK ZIELONY", "59005315", "6137570", BigDecimal.ONE, null))));
        assertThat(barcodes("mm", content)).isEqualTo(2);
    }

    /** Kod kreskowy to osobny szablon (XObject), jeden na stronie ma też stopka z liczbą stron. */
    private static int barcodes(String name, byte[] content) throws IOException {
        String out = System.getProperty("eanprint.pdf.out");
        if (out != null) Files.write(Path.of(out, name + ".pdf"), content);
        try (PdfReader reader = new PdfReader(content)) {
            return reader.getPageN(1).getAsDict(PdfName.RESOURCES).getAsDict(PdfName.XOBJECT).getKeys().size() - 1;
        }
    }
}
