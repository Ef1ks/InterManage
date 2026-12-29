package com.intermanage.backend.collector.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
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
 * Wydruk listy z kolektora (też zwrotu do dostawcy, inwentaryzacji, zamówienia): A4 pionowo, dopóki wybrane kolumny się
 * mieszczą, potem poziomo; na dole sumy i miejsce na podpis. Kolumny wybiera użytkownik przy wydruku ({@link Column});
 * kod kreskowy EAN da się zeskanować z kartki.
 */
@Component
public class CollectorListPdf {

    /** Kolumna wydruku. Nazwa stałej idzie w parametrze {@code columns} adresu wydruku. */
    public enum Column {
        ITM8("ITM8", 48, false),
        EAN("EAN", 72, false),
        BARCODE("Kod kreskowy", 118, false),
        NAME("Nazwa", 196, false),
        BRAND("Marka", 88, false),
        PURCHASE_PRICE("Zakup netto", 54, true),
        PURCHASE_VALUE("Wartość zakupu", 64, true),
        SALE_PRICE("Sprzedaż szt.", 56, true),
        SALE_VALUE("Wartość sprzedaży", 64, true),
        MARGIN("Marża %", 44, true),
        QUANTITY("Ilość", 46, true);

        private final String header;
        private final float width;
        private final boolean right;

        Column(String header, float width, boolean right) {
            this.header = header;
            this.width = width;
            this.right = right;
        }
    }

    /** Bez wyboru: wszystko, a EAN jako kod kreskowy (cyfry są pod kreskami). */
    public static final Set<Column> DEFAULT_COLUMNS = EnumSet.complementOf(EnumSet.of(Column.EAN));

    /** Wybór z adresu; pusty albo brak oznacza {@link #DEFAULT_COLUMNS}. Kolejność zawsze jak w {@link Column}. */
    public static Set<Column> columns(Collection<Column> chosen) {
        return chosen == null || chosen.isEmpty() ? DEFAULT_COLUMNS : EnumSet.copyOf(chosen);
    }

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);
    private static final float MARGIN = 24;
    private static final float MARGIN_BOTTOM = 40;

    private static final float NUMBER_WIDTH = 22;
    /** Najwęższa nazwa na pionowej kartce (zawija się w dwie, trzy linie). */
    private static final float MIN_NAME_WIDTH = 130;
    private static final float PORTRAIT_WIDTH = PageSize.A4.getWidth() - 2 * MARGIN;

    private final BaseFont regular;
    private final BaseFont bold;

    public CollectorListPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(String storeNumber, CollectorListDetails details, String printedBy, Set<Column> columns) {
        String lists = details.lists().stream()
                .map(list -> list.collectorName() + " " + DATE_TIME.format(list.receivedAt().atZone(StoreTime.ZONE)))
                .collect(Collectors.joining(", "));
        List<String> protocols = details.lists().stream().flatMap(list -> list.protocols().stream())
                .map(protocol -> protocol.kind().label()).distinct().toList();
        return pdf("Lista z kolektora", lists, protocols.isEmpty() ? null : "Protokół: " + String.join(", ", protocols),
                storeNumber, details, printedBy, SIGNATURES, columns);
    }

    /** Podpisy pod listą, gdy wydruk nie poda własnych. */
    public static final List<String> SIGNATURES = List.of("Sporządził", "Sprawdził");

    /**
     * Ten sam układ z własnym tytułem (inwentaryzacja, zamówienie, zwrot do dostawcy) i własnymi miejscami na podpis
     * (każde z linią i opisem „data i podpis” pod spodem).
     */
    public byte[] pdf(String title, String subtitle, String note, String storeNumber, CollectorListDetails details,
            String printedBy, List<String> signatures, Set<Column> columns) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(portrait(columns(columns)) ? PageSize.A4 : PageSize.A4.rotate(), MARGIN, MARGIN,
                MARGIN, MARGIN_BOTTOM);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), title + " · sklep " + storeNumber
                    + " · wydruk " + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))
                    + (printedBy != null ? " · " + printedBy : "")));
            document.addTitle(title);
            document.addCreator("Intermanage");
            document.open();
            document.add(header(title, subtitle, note, storeNumber, details));
            document.add(table(details, columns, writer.getDirectContent()));
            document.add(signatures(signatures));
            document.close();
        } catch (DocumentException exception) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku listy", exception);
        }
        return out.toByteArray();
    }

    /**
     * Miejsca na podpis obok siebie: wolne miejsce, linia i pod nią kto podpisuje. Tabela nie dzieli się między strony,
     * więc podpisy nie zostają same na kolejnej kartce bez kontekstu.
     */
    private PdfPTable signatures(List<String> labels) throws DocumentException {
        PdfPTable table = new PdfPTable(labels.size());
        table.setWidthPercentage(labels.size() == 1 ? 40 : Math.min(100, labels.size() * 33));
        table.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.setSpacingBefore(36);
        table.setKeepTogether(true);
        for (String label : labels) {
            PdfPCell cell = new PdfPCell();
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPaddingLeft(12);
            cell.setPaddingRight(12);
            Paragraph space = new Paragraph(" ", font(regular, 9, INK));
            space.setSpacingAfter(22);
            cell.addElement(space);
            PdfPTable line = new PdfPTable(1);
            line.setWidthPercentage(100);
            PdfPCell rule = new PdfPCell(new Phrase(label + " (data i podpis)", font(regular, 8, MUTED)));
            rule.setBorder(Rectangle.TOP);
            rule.setBorderColorTop(INK);
            rule.setBorderWidthTop(0.6f);
            rule.setHorizontalAlignment(Element.ALIGN_CENTER);
            rule.setPaddingTop(3);
            line.addCell(rule);
            cell.addElement(line);
            table.addCell(cell);
        }
        return table;
    }

    private Paragraph header(String title, String subtitle, String note, String storeNumber,
            CollectorListDetails details) {
        Paragraph header = new Paragraph();
        header.setSpacingAfter(8);
        header.add(new Phrase(title + "\n", font(bold, 14, INK)));
        header.add(new Phrase("Sklep " + storeNumber + (subtitle == null || subtitle.isBlank() ? "" : " · " + subtitle)
                + " · ", font(regular, 9, INK)));
        header.add(new Phrase("artykułów: " + details.rows().size() + "\n", font(bold, 9, INK)));
        if (note != null && !note.isBlank()) {
            header.add(new Phrase(note, font(regular, 9, INK)));
        }
        return header;
    }

    private static float fixedWidth(Collection<Column> chosen) {
        float width = NUMBER_WIDTH;
        for (Column column : chosen) {
            width += column == Column.NAME ? 0 : column.width;
        }
        return width;
    }

    private static boolean portrait(Set<Column> chosen) {
        return fixedWidth(chosen) + (chosen.contains(Column.NAME) ? MIN_NAME_WIDTH : 0) <= PORTRAIT_WIDTH;
    }

    /** Na pionowej kartce nazwa bierze resztę szerokości, więc kod kreskowy i kwoty się nie ściskają. */
    private static float width(Column column, List<Column> chosen) {
        return column == Column.NAME && portrait(Set.copyOf(chosen)) ? PORTRAIT_WIDTH - fixedWidth(chosen)
                : column.width;
    }

    private PdfPTable table(CollectorListDetails details, Set<Column> columns, PdfContentByte canvas)
            throws DocumentException {
        List<Column> chosen = List.copyOf(columns(columns));
        float[] widths = new float[chosen.size() + 1];
        widths[0] = NUMBER_WIDTH;
        for (int i = 0; i < chosen.size(); i++) {
            widths[i + 1] = width(chosen.get(i), chosen);
        }
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        table.setSplitRows(false);
        table.addCell(header("Lp.", false));
        for (Column column : chosen) {
            table.addCell(header(column.header, column.right));
        }
        Font text = font(regular, 8, INK);
        Font strong = font(bold, 8, INK);
        int number = 1;
        for (CollectorListDetails.Row row : details.rows()) {
            table.addCell(cell(String.valueOf(number++), text, false));
            for (Column column : chosen) {
                table.addCell(column == Column.BARCODE ? barcode(canvas, row.ean())
                        : cell(value(column, row), column == Column.QUANTITY ? strong : text, column.right));
            }
        }
        if (chosen.stream().anyMatch(column -> total(column, details) != null)) {
            totals(table, chosen, details);
        }
        return table;
    }

    /** Wiersz sum: „Razem” zajmuje kolumny przed pierwszą sumowaną, dalej suma albo puste pole. */
    private void totals(PdfPTable table, List<Column> chosen, CollectorListDetails details) {
        Font total = font(bold, 8, INK);
        int span = 1;
        int index = 0;
        while (index < chosen.size() && total(chosen.get(index), details) == null) {
            span++;
            index++;
        }
        PdfPCell label = cell("Razem", total, false);
        label.setColspan(span);
        table.addCell(label);
        for (; index < chosen.size(); index++) {
            String value = total(chosen.get(index), details);
            table.addCell(cell(value == null ? "" : value, total, true));
        }
    }

    private static String value(Column column, CollectorListDetails.Row row) {
        return switch (column) {
            case ITM8 -> row.itm8().replaceFirst("^0+", "");
            case EAN -> row.ean();
            case BARCODE -> "";
            case NAME -> row.name();
            case BRAND -> row.brand();
            case PURCHASE_PRICE -> money(row.purchasePrice());
            case PURCHASE_VALUE -> money(row.purchaseValue());
            case SALE_PRICE -> money(row.salePrice());
            case SALE_VALUE -> money(row.saleValue());
            case MARGIN -> row.marginPercent() == null ? "" : money(row.marginPercent());
            case QUANTITY -> quantity(row.quantity());
        };
    }

    private static String total(Column column, CollectorListDetails details) {
        return switch (column) {
            case PURCHASE_VALUE -> money(details.totalPurchaseValue());
            case SALE_VALUE -> money(details.totalSaleValue());
            case QUANTITY -> quantity(details.totalQuantity());
            default -> null;
        };
    }

    /** EAN-13/EAN-8 jak na opakowaniu (inny kod jako Code 128), z cyframi pod kreskami; bez kodu puste pole. */
    private PdfPCell barcode(PdfContentByte canvas, String ean) {
        if (ean == null || ean.isBlank()) {
            return cell("", font(regular, 8, INK), false);
        }
        Image image = PdfBarcodes.image(canvas, ean.trim(), 1f, Column.BARCODE.width - 8, 34);
        PdfPCell cell = new PdfPCell(image, false);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(3);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        return cell;
    }

    private PdfPCell header(String text, boolean right) {
        PdfPCell cell = cell(text, font(bold, 7, MUTED), right);
        cell.setBackgroundColor(BAND);
        return cell;
    }

    private static PdfPCell cell(String value, Font font, boolean right) {
        PdfPCell cell = new PdfPCell(new Phrase(value != null ? value : "", font));
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(3);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        if (right) {
            cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        }
        return cell;
    }

    private static String quantity(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String money(BigDecimal value) {
        return value == null ? "" : new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(POLISH))
                .format(value.setScale(2, RoundingMode.HALF_UP));
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
