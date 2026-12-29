package com.intermanage.backend.sales.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.sales.dto.SalesFigures;
import com.intermanage.backend.sales.dto.SalesScope;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Wydruk porównania sprzedaży: A4 poziomo, na górze podsumowanie (całość, w promocji, bez promocji), pod nim drzewo
 * nomenklatury z artykułami. Kolumny: ilość, sprzedaż (brutto albo netto), marża zł i marża %, każda z okresem
 * porównania, aktualnym i zmianą (% albo p.p.). Nagłówek tabeli powtarza się na każdej stronie.
 */
@Component
public class SalesComparisonPdf {

    public enum RowKind {
        REGION, FAMILY, SUBFAMILY, ARTICLE, UNASSIGNED
    }

    /** Wiersz drzewa; EAN i marka tylko przy artykule. */
    public record PrintRow(RowKind kind, String code, String name, String ean, String brand, int indent,
            SalesFigures previous, SalesFigures current) {
    }

    public record SummaryRow(String label, SalesFigures previous, SalesFigures current) {
    }

    public record Sheet(String storeNumber, String storeName, LocalDate previousFrom, LocalDate previousTo,
            LocalDate currentFrom, LocalDate currentTo, String previousLabel, SalesScope scope, boolean gross,
            List<String> notes, List<SummaryRow> summary, List<PrintRow> rows, SalesFigures totalPrevious,
            SalesFigures totalCurrent, String printedBy) {
    }

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color REGION = new Color(219, 234, 254);
    private static final Color FAMILY = new Color(237, 233, 254);
    private static final Color SUBFAMILY = new Color(236, 253, 245);
    private static final Color HEAD = new Color(244, 244, 245);
    private static final Color UP = new Color(21, 128, 61);
    private static final Color DOWN = new Color(185, 28, 28);

    private static final float MARGIN = 22;
    private static final float MARGIN_BOTTOM = 36;
    private static final float INDENT = 9;
    private static final float[] WIDTHS = {200, 42, 42, 34, 54, 54, 34, 50, 50, 34, 34, 34, 34};

    private final BaseFont regular;
    private final BaseFont bold;

    public SalesComparisonPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(Sheet sheet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        com.lowagie.text.Document document = new com.lowagie.text.Document(PageSize.A4.rotate(), MARGIN, MARGIN,
                MARGIN, MARGIN_BOTTOM);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String footer = "Porównanie sprzedaży · sklep " + sheet.storeNumber() + " · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))
                    + (sheet.printedBy() != null ? " · " + sheet.printedBy() : "");
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), footer));
            document.addTitle("Porównanie sprzedaży");
            document.addCreator("Intermanage");
            document.open();
            document.add(header(sheet));
            PdfPTable summary = table(sheet, "Podsumowanie");
            for (SummaryRow row : sheet.summary()) {
                row(summary, new Phrase(row.label(), font(bold, 8, INK)), row.previous(), row.current(), sheet, 0,
                        bold, 8, null);
            }
            summary.setSpacingAfter(10);
            document.add(summary);
            PdfPTable rows = table(sheet, "Pozycja");
            for (PrintRow row : sheet.rows()) {
                boolean article = row.kind() == RowKind.ARTICLE;
                row(rows, label(row, writer.getDirectContent()), row.previous(), row.current(), sheet, row.indent(),
                        article || row.kind() == RowKind.SUBFAMILY ? regular : bold, article ? 7 : 7.5f,
                        background(row.kind()));
            }
            row(rows, new Phrase(scopeTotal(sheet.scope()), font(bold, 8, INK)), sheet.totalPrevious(),
                    sheet.totalCurrent(), sheet, 0, bold, 8, HEAD);
            document.add(rows);
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku porównania sprzedaży", e);
        }
        return out.toByteArray();
    }

    private Paragraph header(Sheet sheet) {
        Paragraph header = new Paragraph();
        header.setSpacingAfter(8);
        header.add(new Phrase("Porównanie sprzedaży\n", font(bold, 14, INK)));
        header.add(new Phrase("Sklep " + sheet.storeNumber() + " · " + sheet.storeName() + " · aktualny "
                + range(sheet.currentFrom(), sheet.currentTo()) + " · " + sheet.previousLabel().toLowerCase(POLISH)
                + " " + range(sheet.previousFrom(), sheet.previousTo()) + "\n", font(bold, 9, INK)));
        String notes = scopeNote(sheet.scope()) + " " + String.join(". ", sheet.notes()) + ". Sprzedaż i marża % "
                + (sheet.gross() ? "od brutto" : "od netto") + ", zakup w cenach FIFO. W promocji = dni, w których "
                + "artykuł był na liście promocji, w gazetce, MEA albo miał cenę poniżej 85% zwykłej.";
        header.add(new Phrase(notes, font(regular, 7.5f, MUTED)));
        return header;
    }

    private PdfPTable table(Sheet sheet, String first) throws DocumentException {
        PdfPTable table = new PdfPTable(WIDTHS);
        table.setWidthPercentage(100);
        table.setHeaderRows(2);
        PdfPCell corner = cell(new Phrase(first, font(bold, 7, MUTED)), HEAD);
        corner.setRowspan(2);
        corner.setVerticalAlignment(Element.ALIGN_BOTTOM);
        table.addCell(corner);
        for (String group : new String[] {"Ilość", sheet.gross() ? "Sprzedaż brutto" : "Sprzedaż netto",
            "Marża zł", "Marża %"}) {
            PdfPCell cell = cell(new Phrase(group, font(bold, 7, INK)), HEAD);
            cell.setColspan(3);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(cell);
        }
        String previous = shortLabel(sheet.previousLabel());
        for (int group = 0; group < 4; group++) {
            for (String head : new String[] {previous, "Aktualny", group == 3 ? "p.p." : "Zmiana"}) {
                PdfPCell cell = cell(new Phrase(head, font(regular, 6.5f, MUTED)), HEAD);
                cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                table.addCell(cell);
            }
        }
        return table;
    }

    private void row(PdfPTable table, Phrase label, SalesFigures previous, SalesFigures current, Sheet sheet,
            int indent, BaseFont base, float size, Color background) {
        PdfPCell name = cell(label, background);
        name.setPaddingLeft(3 + indent * INDENT);
        table.addCell(name);
        BigDecimal previousSale = sheet.gross() ? previous.saleValueGross() : previous.saleValueNet();
        BigDecimal currentSale = sheet.gross() ? current.saleValueGross() : current.saleValueNet();
        BigDecimal previousPercent = percent(previous.marginValue(), previousSale);
        BigDecimal currentPercent = percent(current.marginValue(), currentSale);
        value(table, quantity(previous.quantity()), base, size, MUTED, background);
        value(table, quantity(current.quantity()), base, size, INK, background);
        change(table, previous.quantity(), current.quantity(), size, background);
        value(table, money(previousSale), base, size, MUTED, background);
        value(table, money(currentSale), base, size, INK, background);
        change(table, previousSale, currentSale, size, background);
        value(table, money(previous.marginValue()), base, size, MUTED, background);
        value(table, money(current.marginValue()), base, size, INK, background);
        change(table, previous.marginValue(), current.marginValue(), size, background);
        value(table, percentText(previousPercent), base, size, MUTED, background);
        value(table, percentText(currentPercent), base, size, INK, background);
        if (previousPercent == null || currentPercent == null) {
            value(table, "–", regular, size, MUTED, background);
        } else {
            BigDecimal points = currentPercent.subtract(previousPercent);
            value(table, signed(points, "0.0"), regular, size, color(points), background);
        }
    }

    private void change(PdfPTable table, BigDecimal previous, BigDecimal current, float size, Color background) {
        if (previous == null || current == null || previous.signum() <= 0) {
            value(table, current != null && current.signum() > 0 && (previous == null || previous.signum() == 0)
                    ? "nowe" : "–", regular, size, MUTED, background);
            return;
        }
        BigDecimal change = current.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
        value(table, signed(change, "0.0") + "%", regular, size, color(change), background);
    }

    private void value(PdfPTable table, String text, BaseFont base, float size, Color color, Color background) {
        PdfPCell cell = cell(new Phrase(text, font(base, size, color)), background);
        cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.addCell(cell);
    }

    private Phrase label(PrintRow row, PdfContentByte canvas) {
        float size = row.kind() == RowKind.ARTICLE ? 7 : 7.5f;
        if (row.kind() == RowKind.UNASSIGNED) {
            return new Phrase("Bez nomenklatury", font(bold, size, INK));
        }
        Phrase phrase = new Phrase();
        if (row.kind() == RowKind.ARTICLE) {
            phrase.add(new Phrase(row.name() != null ? row.name() : "Brak w kartotece", font(regular, size, INK)));
            String details = "ITM8 " + row.code().replaceFirst("^0+", "")
                    + (row.brand() != null && !row.brand().isBlank() ? " · " + row.brand() : "");
            phrase.add(new Phrase("\n" + details, font(regular, 6, MUTED)));
            PdfBarcodes.addEan(phrase, canvas, row.ean());
            return phrase;
        }
        phrase.add(new Phrase(TopSalesPdf.spaced(row.code()) + "  ", font(regular, size - 1, MUTED)));
        phrase.add(new Phrase(row.name() != null && !row.name().isEmpty()
                ? TopSalesPdf.nomenclatureName(row.name()) : "Brak nazwy w nomenklaturze",
                font(row.kind() == RowKind.SUBFAMILY ? regular : bold, size, INK)));
        return phrase;
    }

    private static Color background(RowKind kind) {
        return switch (kind) {
            case REGION, UNASSIGNED -> REGION;
            case FAMILY -> FAMILY;
            case SUBFAMILY -> SUBFAMILY;
            case ARTICLE -> null;
        };
    }

    private static PdfPCell cell(Phrase phrase, Color background) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(2.5f);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        if (background != null) {
            cell.setBackgroundColor(background);
        }
        return cell;
    }

    private static String scopeNote(SalesScope scope) {
        return switch (scope) {
            case ALL -> "Wiersze: cała sprzedaż.";
            case PROMOTION -> "Wiersze: tylko sprzedaż z dni promocji.";
            case REGULAR -> "Wiersze: sprzedaż bez dni promocji.";
        };
    }

    private static String scopeTotal(SalesScope scope) {
        return switch (scope) {
            case ALL -> "Razem";
            case PROMOTION -> "Razem w promocji";
            case REGULAR -> "Razem bez promocji";
        };
    }

    private static String shortLabel(String label) {
        return label.length() > 10 ? label.substring(0, 10) : label;
    }

    private static String range(LocalDate from, LocalDate to) {
        return from.equals(to) ? DATE.format(from) : DATE.format(from) + " – " + DATE.format(to);
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (part == null || whole == null || whole.signum() == 0) {
            return null;
        }
        return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_UP);
    }

    private static Color color(BigDecimal change) {
        return change.signum() > 0 ? UP : change.signum() < 0 ? DOWN : MUTED;
    }

    private static String signed(BigDecimal value, String pattern) {
        String text = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(POLISH)).format(value);
        return value.signum() > 0 ? "+" + text : text;
    }

    private static String quantity(BigDecimal value) {
        return value != null ? new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(POLISH)).format(value)
                : "";
    }

    private static String money(BigDecimal value) {
        return value != null ? new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(POLISH)).format(value)
                : "";
    }

    private static String percentText(BigDecimal value) {
        return value != null ? new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(POLISH)).format(value) + "%"
                : "–";
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
