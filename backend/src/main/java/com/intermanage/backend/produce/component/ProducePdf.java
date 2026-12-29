package com.intermanage.backend.produce.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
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
 * Wydruk dostawy z Kontroli cen zakupów świeżych (A4 poziomo): artykuł, ilość, zakup netto, VAT, cena sprzedaży z marżą (w promocji
 * z ceną promocyjną), cena sugerowana (Cena BL albo z marży) z marżą i różnicą, najdroższy sklep do porównania i nowa
 * cena, gdy już ją zmieniono. Marża od sprzedaży brutto ({@link Margin}).
 */
@Component
public class ProducePdf {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter PRINTED = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(105, 105, 105);
    private static final Color RULE = new Color(212, 212, 216);
    private static final Color HEAD = new Color(244, 244, 245);
    private static final Color ZEBRA = new Color(250, 250, 250);
    private static final Color LOWER = new Color(254, 202, 202);
    private static final Color HIGHER = new Color(187, 247, 208);
    private static final Color PROMO = new Color(253, 230, 138);

    private static final float TEXT = 8;

    private static final float[] WIDTHS = { 20, 48, PdfBarcodes.EAN_COLUMN_WIDTH, 148, 44, 46, 28, 54, 40, 50, 40, 50, 64, 50 };
    private static final int[] ALIGN = { Element.ALIGN_RIGHT, Element.ALIGN_LEFT, Element.ALIGN_LEFT,
            Element.ALIGN_LEFT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT,
            Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT,
            Element.ALIGN_RIGHT };
    private static final float WIDTHS_TOTAL = sum(WIDTHS);

    private final BaseFont regular;
    private final BaseFont bold;

    public ProducePdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    /** {@code suggestedLabel}: „Cena BL” (dostawa z bazy) albo „Cena sug.” (faktura). */
    public record Report(String storeLabel, String source, String supplier, String number, LocalDate date,
            String suggestedLabel, List<Line> lines) {
    }

    /** {@code highestStore}: numer sklepu z najwyższą ceną; {@code newPrice}: cena już zmieniona. */
    public record Line(String itm8, String ean, String name, BigDecimal quantity, BigDecimal purchaseNet,
            BigDecimal vatRate, BigDecimal salePrice, BigDecimal promoPrice, BigDecimal suggestedPrice,
            BigDecimal highestPrice, String highestStore, BigDecimal newPrice) {
    }

    public byte[] pdf(Report report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4.rotate(), 32, 32, 30, 44);
        String number = report.number() == null || report.number().isBlank() ? "" : " · " + report.number();
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7.5f, MUTED), "Kontrola cen zakupów świeżych" + number + " · "
                    + report.storeLabel() + " · wydruk " + PRINTED.format(LocalDateTime.now(StoreTime.ZONE))));
            document.addTitle("Kontrola cen zakupów świeżych" + number);
            document.open();

            Paragraph title = new Paragraph("Kontrola cen zakupów świeżych", font(bold, 16, INK));
            title.setSpacingAfter(2);
            document.add(title);
            Paragraph store = new Paragraph(report.source() + " · " + report.storeLabel(), font(regular, 9, MUTED));
            store.setSpacingAfter(10);
            document.add(store);
            document.add(facts(report));
            Paragraph note = new Paragraph("Cena sprzedaży: aktualna cena brutto z kartoteki (w promocji obok cena "
                    + "promocyjna). " + report.suggestedLabel() + ": cena sugerowana. Marża od sprzedaży brutto. Różnica "
                    + "= cena sprzedaży − " + report.suggestedLabel() + ": czerwona, gdy taniej, zielona, gdy drożej. "
                    + "Najdroższy: najwyższa cena tego artykułu w sklepach do porównania.", font(regular, 7.5f, MUTED));
            note.setSpacingBefore(8);
            note.setSpacingAfter(8);
            document.add(note);
            document.add(table(report, writer.getDirectContent()));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF kontroli cen zakupów świeżych", e);
        }
        return out.toByteArray();
    }

    private PdfPTable facts(Report report) throws DocumentException {
        long changed = report.lines().stream().filter(line -> line.newPrice() != null).count();
        PdfPTable table = new PdfPTable(new float[] { 2.2f, 1.3f, 1.1f, 0.9f, 1f });
        table.setWidthPercentage(100);
        table.addCell(fact("Dostawca", blank(report.supplier(), "–")));
        table.addCell(fact("Dokument", blank(report.number(), "–")));
        table.addCell(fact("Data", report.date() == null ? "–" : DATE.format(report.date())));
        table.addCell(fact("Pozycje", String.valueOf(report.lines().size())));
        table.addCell(fact("Zmienione ceny", String.valueOf(changed)));
        return table;
    }

    private PdfPCell fact(String label, String value) {
        Phrase phrase = new Phrase();
        phrase.add(new Chunk(label + "\n", font(regular, 7.5f, MUTED)));
        phrase.add(new Chunk(value, font(bold, 12, INK)));
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorderColor(RULE);
        cell.setBackgroundColor(HEAD);
        cell.setLeading(0, 1.15f);
        cell.setPaddingTop(3);
        cell.setPaddingBottom(7);
        cell.setPaddingLeft(7);
        cell.setPaddingRight(7);
        return cell;
    }

    private PdfPTable table(Report report, PdfContentByte canvas) throws DocumentException {
        String[] headers = { "Lp.", "ITM8", "EAN", "Nazwa", "Ilość", "Zakup netto", "VAT", "Cena sprzedaży",
                "Marża", report.suggestedLabel(), "Marża", "Różnica", "Najdroższy sklep", "Nowa cena" };
        PdfPTable table = new PdfPTable(WIDTHS);
        table.setTotalWidth(WIDTHS_TOTAL);
        table.setLockedWidth(true);
        table.setHeaderRows(1);
        for (int i = 0; i < headers.length; i++) {
            PdfPCell cell = cell(new Phrase(headers[i], font(bold, 7.5f, INK)), ALIGN[i], false);
            cell.setBackgroundColor(HEAD);
            table.addCell(cell);
        }
        int index = 1;
        for (Line line : report.lines()) {
            Font text = font(regular, TEXT, INK);
            Font strong = font(bold, TEXT, INK);
            BigDecimal difference = line.salePrice() != null && line.suggestedPrice() != null
                    ? line.salePrice().subtract(line.suggestedPrice()) : null;
            String sale = money(line.salePrice()) + (line.promoPrice() == null ? "" : " (promo " + money(line.promoPrice())
                    + ")");
            PdfPCell[] cells = {
                    cell(new Phrase(String.valueOf(index), text), ALIGN[0], true),
                    cell(new Phrase(blank(line.itm8(), "").replaceFirst("^0+(?=\\d)", ""), text), ALIGN[1], true),
                    cell(PdfBarcodes.ean(canvas, line.ean()), ALIGN[2], true),
                    cell(new Phrase(blank(line.name(), ""), text), ALIGN[3], false),
                    cell(new Phrase(quantity(line.quantity()), text), ALIGN[4], true),
                    cell(new Phrase(money(line.purchaseNet()), text), ALIGN[5], true),
                    cell(new Phrase(line.vatRate() == null ? "" : number(line.vatRate()) + "%", text), ALIGN[6], true),
                    cell(new Phrase(sale, strong), ALIGN[7], false),
                    cell(new Phrase(percent(margin(line.salePrice(), line)), text), ALIGN[8], true),
                    cell(new Phrase(money(line.suggestedPrice()), strong), ALIGN[9], true),
                    cell(new Phrase(percent(margin(line.suggestedPrice(), line)), text), ALIGN[10], true),
                    cell(new Phrase(difference == null ? "" : signed(money(difference), difference), strong),
                            ALIGN[11], true),
                    cell(new Phrase(line.highestPrice() == null ? "–" : money(line.highestPrice()) + " ("
                            + line.highestStore() + ")", text), ALIGN[12], true),
                    cell(new Phrase(money(line.newPrice()), strong), ALIGN[13], true) };
            if (index % 2 == 0) {
                for (PdfPCell cell : cells) cell.setBackgroundColor(ZEBRA);
            }
            if (line.promoPrice() != null) {
                cells[7].setBackgroundColor(PROMO);
            }
            if (difference != null && difference.signum() != 0) {
                cells[11].setBackgroundColor(difference.signum() < 0 ? LOWER : HIGHER);
            }
            for (PdfPCell cell : cells) table.addCell(cell);
            index++;
        }
        return table;
    }

    private static BigDecimal margin(BigDecimal price, Line line) {
        return price == null || line.purchaseNet() == null || line.vatRate() == null ? null
                : Margin.percent(price, line.vatRate(), line.purchaseNet(), 4);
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

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String signed(String formatted, BigDecimal value) {
        return value.signum() > 0 ? "+" + formatted : formatted;
    }

    private static String money(BigDecimal value) {
        return value == null ? "" : format("0.00").format(value.setScale(2, RoundingMode.HALF_UP));
    }

    private static String quantity(BigDecimal value) {
        return value == null ? "" : format("0.###").format(value);
    }

    private static String percent(BigDecimal value) {
        return value == null ? "" : number(value.setScale(1, RoundingMode.HALF_UP)) + "%";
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
