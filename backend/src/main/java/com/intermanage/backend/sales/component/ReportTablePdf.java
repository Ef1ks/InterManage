package com.intermanage.backend.sales.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.sales.dto.ReportTableRequest;
import com.intermanage.backend.sales.dto.ReportTableRequest.Column;
import com.intermanage.backend.sales.dto.ReportTableRequest.Kind;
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
 * Wydruk dowolnej tabeli raportu (wspólny dla raportów bez własnego wydruku): A4, poziomo przy więcej niż 6 kolumnach,
 * tytuł, sklep i opis filtrów nad tabelą, nagłówek kolumn na każdej stronie. Liczby do prawej, w zapisie polskim.
 * Kolumna „EAN” to kod kreskowy z cyframi pod spodem, o stałej szerokości.
 */
@Component
public class ReportTablePdf {

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);

    private static final float MARGIN = 24;
    private static final float MARGIN_BOTTOM = 40;
    private static final float CELL_PADDING = 2.5f;
    private static final int PORTRAIT_MAX_COLUMNS = 6;

    private final BaseFont regular;
    private final BaseFont bold;

    public ReportTablePdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(ReportTableRequest request, String storeLabel, String printedBy) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean landscape = request.columns().size() > PORTRAIT_MAX_COLUMNS;
        com.lowagie.text.Document document = new com.lowagie.text.Document(
                landscape ? PageSize.A4.rotate() : PageSize.A4, MARGIN, MARGIN, MARGIN, MARGIN_BOTTOM);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String footer = request.title() + " · " + storeLabel + " · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE)) + (printedBy != null ? " · " + printedBy : "");
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), footer));
            document.addTitle(request.title());
            document.addCreator("Intermanage");
            document.open();
            document.add(header(request, storeLabel));
            document.add(table(request, document.right() - document.left(), writer.getDirectContent()));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku raportu", e);
        }
        return out.toByteArray();
    }

    private Paragraph header(ReportTableRequest request, String storeLabel) {
        Paragraph header = new Paragraph();
        header.setSpacingAfter(8);
        header.add(new Phrase(request.title() + "\n", font(bold, 14, INK)));
        header.add(new Phrase(storeLabel + " · wierszy: " + request.rows().size(), font(regular, 9, INK)));
        List<String> notes = request.notes() != null ? request.notes() : List.of();
        if (!notes.isEmpty()) {
            header.add(new Phrase("\n" + String.join(" · ", notes), font(regular, 7.5f, MUTED)));
        }
        return header;
    }

    private PdfPTable table(ReportTableRequest request, float pageWidth, PdfContentByte canvas)
            throws DocumentException {
        List<Column> columns = request.columns();
        PdfPTable table = new PdfPTable(widths(columns, pageWidth));
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        for (Column column : columns) {
            PdfPCell cell = cell(new Phrase(column.header(), font(bold, 7, MUTED)));
            cell.setBackgroundColor(BAND);
            if (column.kind() != Kind.TEXT) {
                cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
            }
            table.addCell(cell);
        }
        for (List<String> row : request.rows()) {
            for (int c = 0; c < columns.size(); c++) {
                Kind kind = columns.get(c).kind();
                String value = c < row.size() ? row.get(c) : null;
                PdfPCell cell = cell(isEan(columns.get(c)) ? PdfBarcodes.ean(canvas, value)
                        : new Phrase(format(kind, value), font(regular, 7.5f, INK)));
                if (kind != Kind.TEXT) {
                    cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                }
                table.addCell(cell);
            }
        }
        return table;
    }

    private static boolean isEan(Column column) {
        return column.kind() == Kind.TEXT && "EAN".equals(column.header());
    }

    /** Kolumny EAN mają szerokość kodu kreskowego, pozostałe dzielą resztę kartki w swoich proporcjach. */
    private static float[] widths(List<Column> columns, float pageWidth) {
        float codes = columns.stream().filter(ReportTablePdf::isEan).count() * PdfBarcodes.EAN_COLUMN_WIDTH;
        float others = columns.stream().filter(column -> !isEan(column)).mapToInt(Column::width).sum();
        float scale = others > 0 ? Math.max(pageWidth - codes, pageWidth / 3) / others : 1;
        float[] widths = new float[columns.size()];
        for (int c = 0; c < widths.length; c++) {
            widths[c] = isEan(columns.get(c)) ? PdfBarcodes.EAN_COLUMN_WIDTH : columns.get(c).width() * scale;
        }
        return widths;
    }

    private static String format(Kind kind, String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (kind == Kind.TEXT) {
            return value;
        }
        BigDecimal number = ReportTableValues.number(value);
        if (number == null) {
            return value;
        }
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(POLISH);
        return switch (kind) {
            case MONEY -> new DecimalFormat("#,##0.00", symbols).format(number);
            case PERCENT -> new DecimalFormat("0.00", symbols).format(number) + "%";
            default -> new DecimalFormat("#,##0.###", symbols).format(number);
        };
    }

    private static PdfPCell cell(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(CELL_PADDING);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        return cell;
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
