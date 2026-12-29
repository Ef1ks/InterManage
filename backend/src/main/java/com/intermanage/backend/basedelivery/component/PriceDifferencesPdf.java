package com.intermanage.backend.basedelivery.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Różnice cen weryfikacji dostawy z bazy (A4 poziomo): artykuł, cena zakupu netto, VAT, aktualna cena sprzedaży brutto
 * z marżą, cena sugerowana z bonu (Cena BL, C_Publi) z marżą i różnica ceny oraz marży (aktualna − BL). Marża jak w
 * całym programie od sprzedaży brutto ({@link Margin}). Ujemna różnica ceny = sprzedajemy taniej niż sugeruje baza.
 */
@Component
public class PriceDifferencesPdf {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter PRINTED = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(105, 105, 105);
    private static final Color RULE = new Color(212, 212, 216);
    private static final Color HEAD = new Color(244, 244, 245);
    private static final Color ZEBRA = new Color(250, 250, 250);
    private static final Color LOWER = new Color(254, 202, 202);
    private static final Color HIGHER = new Color(187, 247, 208);

    private static final float TEXT = 8;

    private static final String[] HEADERS = { "Lp.", "ITM8", "EAN", "Nazwa", "Marka", "Zakup netto", "VAT",
            "Cena sprzedaży", "Marża", "Cena BL", "Marża BL", "Różnica ceny", "Różnica marży" };
    /** Szerokości w punktach (778 pt na A4 poziomo z marginesami): liczby i kody zawsze w jednej linii. */
    private static final float[] WIDTHS = { 20, 46, PdfBarcodes.EAN_COLUMN_WIDTH, 184, 70, 46, 28, 50, 42, 50, 42, 52, 52 };
    private static final int[] ALIGN = { Element.ALIGN_RIGHT, Element.ALIGN_LEFT, Element.ALIGN_LEFT,
            Element.ALIGN_LEFT, Element.ALIGN_LEFT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT,
            Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT };
    private static final float WIDTHS_TOTAL = sum(WIDTHS);

    private final BaseFont regular;
    private final BaseFont bold;

    public PriceDifferencesPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    /** {@code title}: np. „Weryfikacja warzyw”; {@code number} i {@code date} bonu bazy, mogą być puste. */
    public record Report(String storeLabel, String title, String number, LocalDate date, List<Line> lines) {
    }

    public record Line(String itm8, String ean, String name, String brand, BigDecimal purchasePrice,
            BigDecimal vatRate, BigDecimal salePrice, BigDecimal suggestedPrice) {

        BigDecimal margin() {
            return Margin.percent(salePrice, vatRate, purchasePrice, 4);
        }

        BigDecimal suggestedMargin() {
            return Margin.percent(suggestedPrice, vatRate, purchasePrice, 4);
        }

        BigDecimal priceDifference() {
            return salePrice.subtract(suggestedPrice);
        }

        BigDecimal marginDifference() {
            return margin().subtract(suggestedMargin());
        }
    }

    public byte[] pdf(Report report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4.rotate(), 32, 32, 30, 44);
        String bl = report.number() == null || report.number().isBlank() ? "" : " · BL " + report.number();
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7.5f, MUTED), "Różnice cen" + bl + " · "
                    + report.storeLabel() + " · wydruk " + PRINTED.format(LocalDateTime.now(WARSAW))));
            document.addTitle("Różnice cen" + bl);
            document.open();

            Paragraph title = new Paragraph("Różnice cen: sprzedaż kontra Cena BL", font(bold, 16, INK));
            title.setSpacingAfter(2);
            document.add(title);
            String subtitle = report.title() == null || report.title().isBlank() ? "Dostawa z bazy" : report.title();
            Paragraph store = new Paragraph(subtitle + " · " + report.storeLabel(), font(regular, 9, MUTED));
            store.setSpacingAfter(10);
            document.add(store);
            document.add(facts(report));
            Paragraph note = new Paragraph("Cena sprzedaży: aktualna cena brutto z kartoteki. Cena BL: cena dla klienta "
                    + "z dokumentu bazy (sugerowana). Marża od sprzedaży brutto. Różnica = aktualna − BL: czerwona, gdy "
                    + "sprzedajemy taniej niż sugeruje baza, zielona, gdy drożej.", font(regular, 7.5f, MUTED));
            note.setSpacingBefore(8);
            note.setSpacingAfter(8);
            document.add(note);
            document.add(table(report, writer.getDirectContent()));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF różnic cen", e);
        }
        return out.toByteArray();
    }

    private PdfPTable facts(Report report) throws DocumentException {
        long lower = report.lines().stream().filter(line -> line.priceDifference().signum() < 0).count();
        long higher = report.lines().stream().filter(line -> line.priceDifference().signum() > 0).count();
        PdfPTable table = new PdfPTable(new float[] { 1.5f, 1.1f, 0.9f, 1.1f, 1.1f });
        table.setWidthPercentage(100);
        table.addCell(fact("Nr BL", report.number() == null || report.number().isBlank() ? "–" : report.number()));
        table.addCell(fact("Dostawa", report.date() == null ? "–" : DATE.format(report.date())));
        table.addCell(fact("Pozycje", String.valueOf(report.lines().size())));
        table.addCell(fact("Taniej niż BL", String.valueOf(lower)));
        table.addCell(fact("Drożej niż BL", String.valueOf(higher)));
        return table;
    }

    private PdfPCell fact(String label, String value) {
        Phrase phrase = new Phrase();
        phrase.add(new Chunk(label + "\n", font(regular, 7.5f, MUTED)));
        phrase.add(new Chunk(value, font(bold, 13, INK)));
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorderColor(RULE);
        cell.setBackgroundColor(HEAD);
        cell.setLeading(0, 1.15f);
        cell.setPaddingTop(3);
        cell.setPaddingBottom(7);
        cell.setPaddingLeft(7);
        cell.setPaddingRight(7);
        cell.setNoWrap(true);
        return cell;
    }

    private PdfPTable table(Report report, PdfContentByte canvas) throws DocumentException {
        PdfPTable table = new PdfPTable(WIDTHS);
        table.setTotalWidth(WIDTHS_TOTAL);
        table.setLockedWidth(true);
        table.setHeaderRows(1);
        for (int i = 0; i < HEADERS.length; i++) {
            PdfPCell cell = cell(new Phrase(HEADERS[i], font(bold, 7.5f, INK)), ALIGN[i], false);
            cell.setBackgroundColor(HEAD);
            table.addCell(cell);
        }
        int index = 1;
        for (Line line : report.lines()) {
            Font text = font(regular, TEXT, INK);
            Font strong = font(bold, TEXT, INK);
            BigDecimal priceDifference = line.priceDifference();
            BigDecimal marginDifference = line.marginDifference();
            PdfPCell[] cells = {
                    cell(new Phrase(String.valueOf(index), text), ALIGN[0], true),
                    cell(new Phrase(blank(line.itm8()), text), ALIGN[1], true),
                    cell(PdfBarcodes.ean(canvas, line.ean()), ALIGN[2], true),
                    cell(new Phrase(blank(line.name()), text), ALIGN[3], false),
                    cell(new Phrase(blank(line.brand()), text), ALIGN[4], false),
                    cell(new Phrase(money(line.purchasePrice()), text), ALIGN[5], true),
                    cell(new Phrase(number(line.vatRate()) + "%", text), ALIGN[6], true),
                    cell(new Phrase(money(line.salePrice()), strong), ALIGN[7], true),
                    cell(new Phrase(percent(line.margin()), text), ALIGN[8], true),
                    cell(new Phrase(money(line.suggestedPrice()), strong), ALIGN[9], true),
                    cell(new Phrase(percent(line.suggestedMargin()), text), ALIGN[10], true),
                    cell(new Phrase(signed(money(priceDifference), priceDifference), strong), ALIGN[11], true),
                    cell(new Phrase(signed(number(marginDifference.setScale(2, RoundingMode.HALF_UP)),
                            marginDifference) + " pp", strong), ALIGN[12], true) };
            if (index % 2 == 0) {
                for (PdfPCell cell : cells) cell.setBackgroundColor(ZEBRA);
            }
            Color tone = priceDifference.signum() < 0 ? LOWER : priceDifference.signum() > 0 ? HIGHER : null;
            if (tone != null) {
                cells[11].setBackgroundColor(tone);
                cells[12].setBackgroundColor(tone);
            }
            for (PdfPCell cell : cells) table.addCell(cell);
            index++;
        }
        return table;
    }

    private static PdfPCell cell(Phrase phrase, int align, boolean noWrap) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setHorizontalAlignment(align);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setBorderColor(RULE);
        cell.setNoWrap(noWrap);
        cell.setPaddingTop(3.5f);
        cell.setPaddingBottom(4.5f);
        cell.setPaddingLeft(3);
        cell.setPaddingRight(3);
        return cell;
    }

    private static String blank(String value) {
        return value == null ? "" : value;
    }

    private static String signed(String formatted, BigDecimal value) {
        return value.signum() > 0 ? "+" + formatted : formatted;
    }

    private static String money(BigDecimal value) {
        return format("0.00").format(value.setScale(2, RoundingMode.HALF_UP));
    }

    private static String percent(BigDecimal value) {
        return number(value.setScale(2, RoundingMode.HALF_UP)) + "%";
    }

    private static String number(BigDecimal value) {
        return format("0.##").format(value);
    }

    private static DecimalFormat format(String pattern) {
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pl-PL")));
    }

    private static float sum(float[] values) {
        float total = 0;
        for (float value : values) total += value;
        return total;
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
