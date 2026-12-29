package com.intermanage.backend.inventory.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.inventory.dto.InventoryDtos.Difference;
import com.intermanage.backend.inventory.dto.InventoryDtos.Filter;
import com.intermanage.backend.inventory.dto.InventoryDtos.Measure;
import com.intermanage.backend.inventory.dto.InventoryDtos.Scope;
import com.intermanage.backend.inventory.dto.InventoryDtos.Summary;
import com.lowagie.text.Document;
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

/** Wydruk różnic inwentury z wybranych filtrów, A4 pionowo: artykuł z kodami, stan, policzone, różnica i jej wartość. */
@Component
public class InventoryComparisonPdf {

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);
    private static final int MAX_NAMES = 6;

    private final BaseFont regular;
    private final BaseFont bold;

    public InventoryComparisonPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    /** {@code nomenclatures} i {@code suppliers}: nazwy po kodzie; {@code rows} są już przefiltrowane i ułożone. */
    public record Sheet(String store, int number, String name, LocalDateTime stockReportAt, boolean frozen,
            Filter filter, Map<String, String> nomenclatures, Map<String, String> suppliers, List<InventoryComparison.Row> rows, String printedBy) {
    }

    public byte[] pdf(Sheet sheet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 28, 28, 28, 44);
        String title = "Różnice inwentaryzacji nr " + sheet.number();
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), title + " · sklep " + sheet.store()
                    + " · wydruk " + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE)) + " · " + sheet.printedBy()));
            document.addTitle(title);
            document.addCreator("Intermanage");
            document.open();
            document.add(header(title, sheet));
            document.add(table(sheet, writer.getDirectContent()));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku różnic", e);
        }
        return out.toByteArray();
    }

    private Paragraph header(String title, Sheet sheet) {
        Paragraph header = new Paragraph();
        header.setLeading(0, 1.35f);
        header.setSpacingAfter(8);
        header.add(new Phrase(title + "\n", font(bold, 14, INK)));
        header.add(new Phrase("Sklep " + sheet.store() + (sheet.name() == null ? "" : " · " + sheet.name()) + "\n",
                font(regular, 9, INK)));
        header.add(new Phrase((sheet.stockReportAt() == null ? "Sklep nie ma jeszcze kartoteki, stany są puste"
                : (sheet.frozen() ? "Stany zatrzymane z " : "Stany tymczasowe, z raportu ")
                        + DATE_TIME.format(sheet.stockReportAt())) + "\n", font(sheet.frozen() ? regular : bold, 9, INK)));
        header.add(new Phrase(describe(sheet), font(regular, 8, MUTED)));
        return header;
    }

    private static String describe(Sheet sheet) {
        Filter filter = sheet.filter();
        List<String> parts = new ArrayList<>();
        parts.add(filter.scope() == Scope.COUNTED ? "Policzone"
                : filter.scope() == Scope.UNCOUNTED ? "Niepoliczone ze stanem innym niż 0" : "Policzone i niepoliczone");
        if (filter.difference() != Difference.ANY) {
            parts.add(switch (filter.difference()) {
                case SHORT -> "brakuje";
                case OVER -> "nadwyżka";
                case EQUAL -> "zgodne";
                default -> "z różnicą";
            });
        }
        if (filter.minimum() != null && filter.minimum().signum() > 0) {
            parts.add("różnica co najmniej " + quantity(filter.minimum())
                    + (filter.measure() == Measure.VALUE ? " zł" : " szt."));
        }
        if (!filter.nomenclatures().isEmpty()) {
            parts.add(names(filter.nomenclatures(), code -> (code + " "
                    + sheet.nomenclatures().getOrDefault(code, "")).strip()));
        }
        if (!filter.brands().isEmpty()) {
            parts.add("marka: " + names(filter.brands(),
                    brand -> brand.equals(InventoryComparison.NONE) ? "bez marki" : brand));
        }
        if (!filter.suppliers().isEmpty()) {
            parts.add("ostatni dostawca: " + names(filter.suppliers(),
                    code -> code.equals(InventoryComparison.NONE) ? "bez dostawcy"
                            : (code + " " + sheet.suppliers().getOrDefault(code, "")).strip()));
        }
        if (!filter.search().isEmpty()) {
            parts.add("szukane: " + filter.search());
        }
        parts.add("artykułów: " + sheet.rows().size());
        return String.join(" · ", parts);
    }

    private static String names(List<String> values, UnaryOperator<String> label) {
        return values.stream().limit(MAX_NAMES).map(label).collect(Collectors.joining(", "))
                + (values.size() > MAX_NAMES ? " i " + (values.size() - MAX_NAMES) + " innych" : "");
    }

    private PdfPTable table(Sheet sheet, PdfContentByte canvas) throws DocumentException {
        PdfPTable table = new PdfPTable(new float[] {5, 47, 10, 11, 11, 16});
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        table.setSplitRows(false);
        List<String> labels = List.of("Lp.", "Artykuł", "Stan", "Policzono", "Różnica", "Wartość zakupu");
        for (int i = 0; i < labels.size(); i++) {
            PdfPCell cell = cell(new Phrase(labels.get(i), font(bold, 7, MUTED)), i != 1);
            cell.setBackgroundColor(BAND);
            table.addCell(cell);
        }
        Font text = font(regular, 8, INK);
        Font strong = font(bold, 8, INK);
        int number = 1;
        for (InventoryComparison.Row row : sheet.rows()) {
            table.addCell(cell(new Phrase(String.valueOf(number++), font(regular, 7, MUTED)), true));
            Phrase article = new Phrase(row.name(), text);
            article.add(new Phrase("\n" + Objects.toString(row.itm8(), ""), font(regular, 6.5f, MUTED)));
            PdfBarcodes.addEan(article, canvas, row.ean());
            table.addCell(cell(article, false));
            table.addCell(cell(new Phrase(quantity(row.stock()), text), true));
            table.addCell(cell(new Phrase(row.counted() == null ? "nie" : quantity(row.counted()), text), true));
            table.addCell(cell(new Phrase(signed(row.difference(), "#,##0.###"), strong), true));
            table.addCell(cell(new Phrase(row.differenceValue() == null ? "–"
                    : signed(row.differenceValue(), "#,##0.00"), text), true));
        }
        Summary summary = InventoryComparison.summary(sheet.rows());
        total(table, "Brakuje (" + summary.shortCount() + ")", summary.shortValue(), text);
        total(table, "Nadwyżka (" + summary.overCount() + ")", summary.overValue(), text);
        total(table, "Razem", summary.netValue(), strong);
        return table;
    }

    private static void total(PdfPTable table, String label, BigDecimal value, Font font) {
        PdfPCell cell = cell(new Phrase(label, font), true);
        cell.setColspan(5);
        table.addCell(cell);
        table.addCell(cell(new Phrase(signed(value, "#,##0.00"), font), true));
    }

    private static PdfPCell cell(Phrase phrase, boolean right) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(3);
        cell.setPaddingBottom(4);
        cell.setLeading(0, 1.15f);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
        return cell;
    }

    private static String signed(BigDecimal value, String pattern) {
        return (value.signum() > 0 ? "+" : "") + format(value, pattern);
    }

    private static String quantity(BigDecimal value) {
        return format(value, "#,##0.###");
    }

    private static String format(BigDecimal value, String pattern) {
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
