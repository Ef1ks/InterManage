package com.intermanage.backend.stocktake.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.stocktake.dto.AnomalyReport;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Brand;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Entry;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Line;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Never;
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

/** Wydruk raportu anomalii, A4 poziomo: marki, artykuły i co przy nich sprawdzić, każdy artykuł z ITM8 i kodem EAN. */
@Component
public class AnomalyReportPdf {

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);

    private final BaseFont regular;
    private final BaseFont bold;

    public AnomalyReportPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public record Sheet(String store, String inventory, String regions, LocalDate day, LocalDate previous,
            Instant createdAt, AnomalyReport report, Set<String> checked, String printedBy) {
    }

    public byte[] pdf(Sheet sheet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4.rotate(), 28, 28, 28, 40);
        String title = "Marki i artykuły z anomaliami: " + sheet.regions();
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), title + " · sklep " + sheet.store()
                    + " · wydruk " + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE)) + " · " + sheet.printedBy()));
            document.addTitle(title);
            document.addCreator("Intermanage");
            document.open();
            PdfContentByte canvas = writer.getDirectContent();
            AnomalyReport report = sheet.report();
            document.add(header(title, sheet));
            brands(document, "Marki z brakami", report.shortBrands(), sheet.checked(), canvas);
            brands(document, "Marki z nadwyżkami", report.overBrands(), sheet.checked(), canvas);
            entries(document, "Konkretne artykuły", report.articles(), sheet.checked(), canvas);
            entries(document, "Duże różnice bez opisu", report.undescribed(), sheet.checked(), canvas);
            entries(document, "Prawie ta sama nazwa na dwóch kodach", report.lookAlikes(), sheet.checked(), canvas);
            never(document, report.neverReceived(), sheet.checked(), canvas);
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku anomalii", e);
        }
        return out.toByteArray();
    }

    private Paragraph header(String title, Sheet sheet) {
        Paragraph header = new Paragraph();
        header.setLeading(0, 1.35f);
        header.setSpacingAfter(4);
        header.add(new Phrase(title + "\n", font(bold, 14, INK)));
        header.add(new Phrase("Sklep " + sheet.store() + " · " + sheet.inventory() + " z " + DAY.format(sheet.day())
                + " · poprzednia " + DAY.format(sheet.previous()) + " · raport z "
                + DATE_TIME.format(sheet.createdAt().atZone(StoreTime.ZONE)) + "\n", font(regular, 9, INK)));
        header.add(new Phrase("Artykułów z różnicą: " + sheet.report().articleCount() + ", razem "
                + money(sheet.report().value()) + ". Kwoty policzył program, opisy napisała AI. Przyczyna to wniosek do "
                + "sprawdzenia, nie dowód.\n", font(regular, 8, MUTED)));
        if (!sheet.report().summary().isEmpty()) {
            header.add(new Phrase(sheet.report().summary(), font(regular, 9, INK)));
        }
        return header;
    }

    private void brands(Document document, String title, List<Brand> brands, Set<String> checked,
            PdfContentByte canvas) throws DocumentException {
        if (brands.isEmpty()) {
            return;
        }
        PdfPTable table = table(new float[] {13, 53, 18, 16}, "Marka", "Największe różnice", "Co widać",
                "Co sprawdzić");
        for (Brand brand : brands) {
            Phrase name = new Phrase(brand.name(), font(bold, 9, INK));
            name.add(new Phrase("\n" + money(brand.value()), font(bold, 8, INK)));
            name.add(new Phrase("\n" + brand.count() + " z " + brand.total() + " artykułów", font(regular, 7, MUTED)));
            tick(name, brand.key(), checked);
            table.addCell(cell(name));
            table.addCell(lines(brand.lines(), canvas));
            table.addCell(cell(what(brand.type().label(), brand.what())));
            table.addCell(cell(new Phrase(brand.check(), font(regular, 8, INK))));
        }
        add(document, title, table);
    }

    private void entries(Document document, String title, List<Entry> entries, Set<String> checked,
            PdfContentByte canvas) throws DocumentException {
        if (entries.isEmpty()) {
            return;
        }
        PdfPTable table = table(new float[] {57, 23, 20}, "Artykuł", "Co widać", "Co sprawdzić");
        for (Entry entry : entries) {
            table.addCell(lines(entry.lines(), canvas));
            Phrase what = what(entry.type().label(), entry.what());
            tick(what, entry.key(), checked);
            table.addCell(cell(what));
            table.addCell(cell(new Phrase(entry.check(), font(regular, 8, INK))));
        }
        add(document, title, table);
    }

    private void never(Document document, List<Never> articles, Set<String> checked, PdfContentByte canvas)
            throws DocumentException {
        if (articles.isEmpty()) {
            return;
        }
        PdfPTable table = table(new float[] {60, 13, 13, 14}, "Artykuł", "Sprzedano", "Różnica", "Wartość zakupu");
        for (Never never : articles) {
            Phrase article = article(never.line(), canvas);
            tick(article, never.key(), checked);
            table.addCell(cell(article));
            table.addCell(right(new Phrase(format(never.sold(), "#,##0.###"), font(regular, 8, INK))));
            table.addCell(right(new Phrase(quantity(never.line().quantity()), font(regular, 8, INK))));
            table.addCell(right(new Phrase(money(never.line().value()), font(bold, 8, INK))));
        }
        add(document, "Sprzedawane, a nigdy nieprzyjęte: poproś dostawcę o listę faktur", table);
    }

    private void add(Document document, String title, PdfPTable table) throws DocumentException {
        Paragraph heading = new Paragraph(title, font(bold, 11, INK));
        heading.setSpacingBefore(10);
        heading.setSpacingAfter(4);
        heading.setKeepTogether(true);
        document.add(heading);
        document.add(table);
    }

    private PdfPTable table(float[] widths, String... labels) throws DocumentException {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        table.setSplitLate(true);
        for (String label : labels) {
            PdfPCell cell = cell(new Phrase(label, font(bold, 7, MUTED)));
            cell.setBackgroundColor(BAND);
            table.addCell(cell);
        }
        return table;
    }

    private PdfPCell lines(List<Line> lines, PdfContentByte canvas) throws DocumentException {
        // Dwa artykuły obok siebie: z kodem kreskowym każdy jest wysoki i w jednej kolumnie marka zajmowała całą stronę.
        PdfPTable table = new PdfPTable(new float[] {36, 14, 36, 14});
        table.setWidthPercentage(100);
        table.getDefaultCell().setBorder(Rectangle.NO_BORDER);
        for (Line line : lines) {
            PdfPCell article = cell(article(line, canvas));
            Phrase numbers = new Phrase(quantity(line.quantity()), font(regular, 8, INK));
            numbers.add(new Phrase("\n" + money(line.value()), font(bold, 8, INK)));
            PdfPCell difference = right(numbers);
            difference.setPaddingRight(10);
            for (PdfPCell cell : List.of(article, difference)) {
                cell.setBorder(Rectangle.NO_BORDER);
                cell.setPaddingTop(1.5f);
                cell.setPaddingBottom(1.5f);
                table.addCell(cell);
            }
        }
        table.completeRow();
        PdfPCell cell = new PdfPCell(table);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(2);
        return cell;
    }

    private Phrase article(Line line, PdfContentByte canvas) {
        Phrase article = new Phrase(line.name(), font(regular, 8, INK));
        article.add(new Phrase("\n" + line.itm8() + (line.scanned() ? "" : " · niepoliczony"),
                font(regular, 6.5f, MUTED)));
        PdfBarcodes.addEan(article, canvas, line.ean());
        return article;
    }

    private Phrase what(String label, String text) {
        Phrase what = new Phrase(label, font(bold, 8, INK));
        what.add(new Phrase("\n" + text, font(regular, 8, INK)));
        return what;
    }

    private void tick(Phrase phrase, String key, Set<String> checked) {
        if (checked.contains(key)) {
            phrase.add(new Phrase("\nSprawdzone", font(bold, 7, MUTED)));
        }
    }

    private static PdfPCell cell(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(3);
        cell.setPaddingBottom(4);
        cell.setLeading(0, 1.15f);
        cell.setVerticalAlignment(Element.ALIGN_TOP);
        return cell;
    }

    private static PdfPCell right(Phrase phrase) {
        PdfPCell cell = cell(phrase);
        cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        return cell;
    }

    private static String quantity(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + format(value, "#,##0.###");
    }

    private static String money(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + format(value, "#,##0.00") + " zł";
    }

    private static String format(BigDecimal value, String pattern) {
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
