package com.intermanage.backend.meat.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.meat.dto.MeatReport;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Wydruk (PDF, A4 poziomo) i Excel porównania cen mięsa: te same trzy tabele co na ekranie (zakup netto za kg,
 * sprzedaż brutto za kg, marża), w wierszu najniższa wartość zielona, najwyższa czerwona (bez cen zastępczych), ceny
 * zastępcze szare, na dole wiersz średnich. Liczy tak samo jak front ({@code MeatReportView}).
 */
@Component
public class MeatReportFiles {

    private enum Kind {
        PURCHASE("Cena zakupu netto za kg", "Średni zakup", "Zielone: najtańszy zakup, czerwone: najdroższy. "
                + "Puste pole: sklep w tym okresie nie kupił."),
        SALE("Cena sprzedaży brutto za kg", "Średnia sprzedaż", "Zielone: najtaniej, czerwone: najdrożej. "
                + "Pogrubione: sprzedaż z dnia dostawy. Szare: ostatnia znana cena (sprzedaż z dnia dostawy jeszcze "
                + "niewgrana albo brak zakupu)."),
        MARGIN("Marża", "Średnia marża", "Zielone: najniższa marża, czerwone: najwyższa. Marża od sprzedaży brutto: "
                + "(sprzedaż bez VAT − zakup) ÷ sprzedaż z VAT.");

        final String title;
        final String total;
        final String note;

        Kind(String title, String total, String note) {
            this.title = title;
            this.total = total;
            this.note = note;
        }
    }

    /** Wartość komórki; {@code exact} = z zakupem i bez ceny zastępczej (pogrubiona, bierze udział w kolorach). */
    private record Value(BigDecimal value, boolean fallback, boolean exact) {
    }

    private enum Extreme {
        LOW, HIGH
    }

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd.MM", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color FAINT = new Color(150, 150, 150);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color HEAD = new Color(244, 244, 245);
    private static final Color LOW = new Color(167, 243, 208);
    private static final Color HIGH = new Color(254, 202, 202);

    private static final float MARGIN = 22;
    private static final float MARGIN_BOTTOM = 36;

    private final BaseFont regular;
    private final BaseFont bold;
    private final XlsxWriter xlsx;

    public MeatReportFiles(PdfFonts fonts, XlsxWriter xlsx) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
        this.xlsx = xlsx;
    }

    public String fileName(MeatReport report, String extension) {
        String period = report.from().equals(report.to()) ? report.from().toString()
                : report.from() + "_" + report.to();
        return "zakup-miesa-" + period + "." + extension;
    }

    public byte[] pdf(MeatReport report, String printedBy) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        com.lowagie.text.Document document = new com.lowagie.text.Document(PageSize.A4.rotate(), MARGIN, MARGIN,
                MARGIN, MARGIN_BOTTOM);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String footer = "Zakup mięsa · porównanie cen · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))
                    + (printedBy != null ? " · " + printedBy : "");
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), footer));
            document.addTitle("Zakup mięsa – porównanie cen");
            document.addCreator("Intermanage");
            document.open();
            Paragraph header = new Paragraph();
            header.setSpacingAfter(6);
            header.add(new Phrase("Zakup mięsa – porównanie cen\n", font(bold, 14, INK)));
            header.add(new Phrase(subtitle(report), font(bold, 9, INK)));
            document.add(header);
            if (report.rows().isEmpty()) {
                document.add(new Paragraph("W tym okresie żaden sklep nie wprowadził dokumentu WZ.",
                        font(regular, 9, MUTED)));
            }
            for (Kind kind : report.rows().isEmpty() ? new Kind[0] : Kind.values()) {
                Paragraph title = new Paragraph();
                title.setSpacingBefore(8);
                title.add(new Phrase(kind.title + "\n", font(bold, 11, INK)));
                title.add(new Phrase(kind.note, font(regular, 7, MUTED)));
                title.setSpacingAfter(4);
                document.add(title);
                document.add(table(report, kind));
            }
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku zakupu mięsa", e);
        }
        return out.toByteArray();
    }

    public byte[] xlsx(MeatReport report) {
        boolean split = split(report);
        List<XlsxWriter.Column> columns = new ArrayList<>();
        columns.add(new XlsxWriter.Column("Nazwa", 40));
        columns.add(new XlsxWriter.Column("Gatunek", 16));
        if (split) {
            columns.add(new XlsxWriter.Column("Data", 11));
        }
        report.stores().forEach(store -> columns.add(new XlsxWriter.Column(store.name(), 14)));
        int lead = split ? 3 : 2;

        List<XlsxWriter.Row> rows = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            if (!rows.isEmpty()) {
                rows.add(XlsxWriter.Row.of());
            }
            rows.add(XlsxWriter.Row.of(XlsxWriter.Cell.bold(kind == Kind.MARGIN ? "Marża %" : kind.title)));
            for (MeatReport.Row row : report.rows()) {
                List<Object> cells = new ArrayList<>(lead(row, split));
                for (Value value : values(kind, row)) {
                    cells.add(value.value() == null ? null
                            : value.exact() ? XlsxWriter.Cell.boldMoney(value.value())
                                    : XlsxWriter.Cell.money(value.value()));
                }
                rows.add(new XlsxWriter.Row(cells, 0));
            }
            List<Object> total = new ArrayList<>();
            total.add(XlsxWriter.Cell.bold(kind.total));
            for (int i = 1; i < lead; i++) {
                total.add(null);
            }
            summary(kind, report).forEach(value -> total.add(value == null ? null : XlsxWriter.Cell.boldMoney(value)));
            rows.add(new XlsxWriter.Row(total, 0));
        }
        List<XlsxWriter.Row> intro = List.of(
                XlsxWriter.Row.of(XlsxWriter.Cell.bold("Zakup mięsa – porównanie cen")),
                XlsxWriter.Row.of(subtitle(report)),
                XlsxWriter.Row.of("Pogrubione: cena z dnia dostawy; zwykłe: ostatnia znana cena sprzedaży."));
        return xlsx.writeRows("Zakup mięsa", intro, columns, rows);
    }

    private PdfPTable table(MeatReport report, Kind kind) throws DocumentException {
        boolean split = split(report);
        int stores = report.stores().size();
        float[] widths = new float[(split ? 3 : 2) + stores];
        widths[0] = 150;
        widths[1] = 60;
        if (split) {
            widths[2] = 34;
        }
        for (int i = split ? 3 : 2; i < widths.length; i++) {
            widths[i] = 52;
        }
        PdfPTable table = new PdfPTable(widths);
        // Mało sklepów: tabela nie rozciąga się na całą szerokość strony (kolumny cen zostają wąskie).
        table.setWidthPercentage(Math.min(100, 40 + stores * 10 + (split ? 5 : 0)));
        table.setHorizontalAlignment(Element.ALIGN_LEFT);
        table.setHeaderRows(1);
        table.addCell(head("Nazwa", Element.ALIGN_LEFT));
        table.addCell(head("Gatunek", Element.ALIGN_LEFT));
        if (split) {
            table.addCell(head("Data", Element.ALIGN_LEFT));
        }
        report.stores().forEach(store -> table.addCell(head(store.name(), Element.ALIGN_RIGHT)));

        for (MeatReport.Row row : report.rows()) {
            Phrase name = new Phrase(Objects.toString(row.name(), "–"), font(regular, 7.5f, INK));
            if (row.itm8() == null) {
                name.add(new Phrase("  bez artykułu", font(regular, 6.5f, MUTED)));
            }
            table.addCell(cell(name, null, Element.ALIGN_LEFT));
            table.addCell(cell(new Phrase(Objects.toString(row.brand(), "–"), font(regular, 7, MUTED)), null,
                    Element.ALIGN_LEFT));
            if (split) {
                table.addCell(cell(new Phrase(row.date() == null ? "" : SHORT_DATE.format(row.date()),
                        font(regular, 7, MUTED)), null, Element.ALIGN_LEFT));
            }
            List<Value> values = values(kind, row);
            List<Extreme> extremes = extremes(values);
            for (int i = 0; i < values.size(); i++) {
                Value value = values.get(i);
                Extreme extreme = extremes.get(i);
                Color background = extreme == Extreme.LOW ? LOW : extreme == Extreme.HIGH ? HIGH : null;
                table.addCell(cell(new Phrase(format(kind, value.value()),
                        font(value.exact() ? bold : regular, 7.5f, value.fallback() ? FAINT : INK)), background,
                        Element.ALIGN_RIGHT));
            }
        }

        PdfPCell total = cell(new Phrase(kind.total, font(bold, 7.5f, INK)), HEAD, Element.ALIGN_LEFT);
        total.setColspan(split ? 3 : 2);
        table.addCell(total);
        summary(kind, report).forEach(value -> table.addCell(
                cell(new Phrase(format(kind, value), font(bold, 7.5f, INK)), HEAD, Element.ALIGN_RIGHT)));
        return table;
    }

    private static List<Object> lead(MeatReport.Row row, boolean split) {
        List<Object> cells = new ArrayList<>();
        cells.add(row.itm8() == null ? Objects.toString(row.name(), "") + " (bez artykułu)" : row.name());
        cells.add(row.brand());
        if (split) {
            cells.add(row.date() == null ? null : DATE.format(row.date()));
        }
        return cells;
    }

    private static List<Value> values(Kind kind, MeatReport.Row row) {
        return row.cells().stream().map(cell -> {
            boolean purchased = cell.purchasePrice() != null;
            BigDecimal value = switch (kind) {
                case PURCHASE -> cell.purchasePrice();
                case SALE -> cell.salePrice();
                case MARGIN -> purchased ? margin(cell.purchasePrice(), cell.salePrice(), row.vatPercent()) : null;
            };
            boolean fallback = kind != Kind.PURCHASE && cell.saleFallback();
            return new Value(value, fallback, value != null && purchased && !fallback);
        }).toList();
    }

    /** Najniższa i najwyższa wartość w wierszu, gdy są co najmniej dwie różne (bez cen zastępczych). */
    private static List<Extreme> extremes(List<Value> values) {
        List<BigDecimal> compared = values.stream().filter(Value::exact).map(Value::value).toList();
        List<Extreme> result = new ArrayList<>();
        BigDecimal min = compared.stream().min(BigDecimal::compareTo).orElse(null);
        BigDecimal max = compared.stream().max(BigDecimal::compareTo).orElse(null);
        boolean colored = compared.size() > 1 && min.compareTo(max) < 0;
        for (Value value : values) {
            if (!colored || !value.exact()) {
                result.add(null);
            } else if (value.value().compareTo(min) == 0) {
                result.add(Extreme.LOW);
            } else if (value.value().compareTo(max) == 0) {
                result.add(Extreme.HIGH);
            } else {
                result.add(null);
            }
        }
        return result;
    }

    /**
     * Wiersz średnich: średnia cen zakupu, średnia cen sprzedaży z dni dostaw (bez cen zastępczych) i marża z sum po
     * pozycjach z obiema cenami.
     */
    private static List<BigDecimal> summary(Kind kind, MeatReport report) {
        List<BigDecimal> result = new ArrayList<>();
        for (int index = 0; index < report.stores().size(); index++) {
            List<BigDecimal> purchases = new ArrayList<>();
            List<BigDecimal> sales = new ArrayList<>();
            BigDecimal net = BigDecimal.ZERO;
            BigDecimal gross = BigDecimal.ZERO;
            BigDecimal cost = BigDecimal.ZERO;
            for (MeatReport.Row row : report.rows()) {
                MeatReport.Cell cell = row.cells().get(index);
                if (cell.purchasePrice() != null) {
                    purchases.add(cell.purchasePrice());
                }
                if (cell.purchasePrice() != null && cell.salePrice() != null && !cell.saleFallback()) {
                    sales.add(cell.salePrice());
                    net = net.add(Margin.netOf(cell.salePrice(), row.vatPercent()));
                    gross = gross.add(cell.salePrice());
                    cost = cost.add(cell.purchasePrice());
                }
            }
            result.add(switch (kind) {
                case PURCHASE -> average(purchases);
                case SALE -> average(sales);
                case MARGIN -> gross.signum() > 0
                        ? net.subtract(cost).multiply(HUNDRED).divide(gross, 2, RoundingMode.HALF_UP)
                        : null;
            });
        }
        return result;
    }

    private static BigDecimal margin(BigDecimal purchase, BigDecimal sale, BigDecimal vatPercent) {
        if (purchase == null || sale == null || sale.signum() <= 0) {
            return null;
        }
        return Margin.percent(sale, vatPercent, purchase, 2);
    }

    private static BigDecimal average(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return null;
        }
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }

    private static boolean split(MeatReport report) {
        return "SPLIT".equals(report.mode());
    }

    private static String subtitle(MeatReport report) {
        String period = report.from().equals(report.to()) ? DATE.format(report.from())
                : DATE.format(report.from()) + " – " + DATE.format(report.to());
        String stores = String.join(", ", report.stores().stream()
                .map(store -> store.number() + " " + store.name()).toList());
        return "Okres " + period + " · " + (split(report) ? "po dniach dostaw" : "średnia z okresu") + " · sklepy: "
                + stores;
    }

    private static String format(Kind kind, BigDecimal value) {
        if (value == null) {
            return "";
        }
        if (kind == Kind.MARGIN) {
            return new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(POLISH)).format(value) + "%";
        }
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }

    private PdfPCell head(String text, int alignment) {
        return cell(new Phrase(text, font(bold, 7, MUTED)), HEAD, alignment);
    }

    private static PdfPCell cell(Phrase phrase, Color background, int alignment) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(2.5f);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setHorizontalAlignment(alignment);
        if (background != null) {
            cell.setBackgroundColor(background);
        }
        return cell;
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
