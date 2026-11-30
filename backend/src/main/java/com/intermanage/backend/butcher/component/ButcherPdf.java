package com.intermanage.backend.butcher.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Wydruki karty HACCP rzeźni (układ arkuszy pliku E-haccp):
 * <ul>
 * <li>rejestr produkcji wędlin oraz rozchodu przypraw i dodatków (arkusz PRODUKCJA, A4 poziomo): wyrób z ilością
 * pobranego surowca, pobrane mięso i przyprawy z numerami partii, ilość wyrobu gotowego, odczyt temperatury CCP 1
 * i podpis;</li>
 * <li>protokół przekazania wewnętrznego z działu produkcji mięsa do działu wędliny (arkusz PRZEKAZANIE DRUK), trzy
 * na kartce A4;</li>
 * <li>formularz do uzupełnienia: wyroby alfabetycznie w dwóch kolumnach z polem na ilość gotowego wyrobu i kodem
 * kreskowym do zeskanowania.</li>
 * </ul>
 */
@Component
public class ButcherPdf {

    static final int FORM_ROWS = 20;
    static final int TRANSFERS_PER_PAGE = 3;

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(120, 120, 120);
    private static final Color LIGHT_RULE = new Color(200, 200, 200);
    private static final Color BAND = new Color(244, 244, 245);
    private static final Color MISSING = new Color(185, 28, 28);

    /** Kolumny rejestru: poz., wyrób, surowiec, mięso (3), przyprawy (4), gotowy, CCP 1 (3), podpis. */
    private static final float[] REGISTER_WIDTHS = {20, 100, 40, 78, 34, 56, 108, 38, 18, 56, 38, 30, 30, 40, 52};

    private final BaseFont regular;
    private final BaseFont bold;

    public ButcherPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public record Register(String storeLabel, LocalDate productionDate, List<RegisterLine> lines) {
    }

    /** {@code position} = numer wyrobu (z arkusza albo kod formularza). */
    public record RegisterLine(String position, String name, String productionBatch, LocalDate expiryDate,
            BigDecimal meatQuantity, BigDecimal productQuantity, BigDecimal chamberTemperature,
            BigDecimal coreTemperature, List<Usage> meat, List<Usage> additives) {
    }

    /** {@code batchNumber} pusty = brak partii, na wydruku czerwone „brak”. */
    public record Usage(String name, BigDecimal quantity, String unit, String batchNumber) {
    }

    public record Form(String storeLabel, List<FormLine> lines) {
    }

    public record FormLine(String name, String code) {
    }

    public byte[] register(Register register) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4.rotate(), 22, 22, 22, 36);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED),
                    "Rejestr produkcji wędlin · " + register.storeLabel() + " · "
                            + DATE.format(register.productionDate())));
            document.addTitle("Rejestr produkcji " + DATE.format(register.productionDate()));
            document.open();
            document.add(registerHeader(register));
            document.add(registerTable(register.lines()));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF rejestru produkcji", e);
        }
        return out.toByteArray();
    }

    private PdfPTable registerHeader(Register register) {
        PdfPTable header = new PdfPTable(new float[] {6, 2});
        header.setWidthPercentage(100);
        header.setSpacingAfter(8);
        Phrase title = new Phrase();
        title.add(new Phrase("REJESTR PRODUKCJI WĘDLIN ORAZ ROZCHODU PRZYPRAW I DODATKÓW\n", font(bold, 12, INK)));
        title.add(new Phrase(register.storeLabel(), font(regular, 8, MUTED)));
        PdfPCell titleCell = plain(title);
        titleCell.setLeading(0, 1.3f);
        header.addCell(titleCell);
        PdfPCell date = plain(new Phrase("Data produkcji: " + DATE.format(register.productionDate()),
                font(bold, 10, INK)));
        date.setHorizontalAlignment(Element.ALIGN_RIGHT);
        date.setVerticalAlignment(Element.ALIGN_BOTTOM);
        header.addCell(date);
        return header;
    }

    private PdfPTable registerTable(List<RegisterLine> lines) throws DocumentException {
        PdfPTable table = new PdfPTable(REGISTER_WIDTHS);
        table.setWidthPercentage(100);
        table.setHeaderRows(2);
        table.addCell(head("Poz.", 1, 2));
        table.addCell(head("Nazwa wyrobu", 1, 2));
        table.addCell(head("Ilość\npobranego\nsurowca\nmięsnego", 1, 2));
        table.addCell(head("Pobrano mięso", 3, 1));
        table.addCell(head("Przyprawy i dodatki", 4, 1));
        table.addCell(head("Ilość\nwyrób\ngotowy", 1, 2));
        table.addCell(head("Odczyt temperatury CCP 1", 3, 1));
        table.addCell(head("Podpis\npracownika\nodpowie-\ndzialnego", 1, 2));
        for (String label : List.of("rodzaj", "ilość kg", "nr partii", "nazwa", "ilość", "jm", "nr partii",
                "komora", "baton", "wyrywkowa\nkontrola")) {
            table.addCell(head(label, 1, 1));
        }
        for (RegisterLine line : lines) {
            int rows = Math.max(1, Math.max(line.meat().size(), line.additives().size()));
            table.addCell(body(line.position(), Element.ALIGN_CENTER, rows));
            Phrase name = new Phrase();
            name.add(new Phrase(line.name() + "\n", font(bold, 7, INK)));
            name.add(new Phrase("partia " + line.productionBatch(), font(regular, 6, MUTED)));
            if (line.expiryDate() != null) {
                name.add(new Phrase("\nspożyć do " + DATE.format(line.expiryDate()), font(regular, 6, MUTED)));
            }
            PdfPCell nameCell = new PdfPCell(name);
            border(nameCell);
            nameCell.setRowspan(rows);
            nameCell.setLeading(0, 1.2f);
            table.addCell(nameCell);
            table.addCell(body(quantity(line.meatQuantity()), Element.ALIGN_RIGHT, rows));
            for (int row = 0; row < rows; row++) {
                usage(table, row < line.meat().size() ? line.meat().get(row) : null, false);
                usage(table, row < line.additives().size() ? line.additives().get(row) : null, true);
                if (row == 0) {
                    table.addCell(body(quantity(line.productQuantity()), Element.ALIGN_RIGHT, rows));
                    table.addCell(body(degrees(line.chamberTemperature()), Element.ALIGN_CENTER, rows));
                    table.addCell(body(degrees(line.coreTemperature()), Element.ALIGN_CENTER, rows));
                    table.addCell(body("", Element.ALIGN_CENTER, rows));
                    table.addCell(body("", Element.ALIGN_CENTER, rows));
                }
            }
        }
        return table;
    }

    /** Mięso: rodzaj, kg, nr partii; przyprawa: nazwa, ilość, jm, nr partii. Pusty wiersz bez pozycji. */
    private void usage(PdfPTable table, Usage usage, boolean additive) {
        if (usage == null) {
            for (int i = 0; i < (additive ? 4 : 3); i++) {
                table.addCell(body("", Element.ALIGN_LEFT, 1));
            }
            return;
        }
        table.addCell(body(usage.name(), Element.ALIGN_LEFT, 1));
        table.addCell(body(quantity(usage.quantity()), Element.ALIGN_RIGHT, 1));
        if (additive) {
            table.addCell(body(usage.unit(), Element.ALIGN_CENTER, 1));
        }
        PdfPCell batch = usage.batchNumber() != null ? body(usage.batchNumber(), Element.ALIGN_LEFT, 1)
                : cell(new Phrase("brak", font(bold, 6.5f, MISSING)), Element.ALIGN_LEFT, 1);
        table.addCell(batch);
    }

    private PdfPCell head(String text, int colspan, int rowspan) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font(bold, 6, INK)));
        cell.setColspan(colspan);
        cell.setRowspan(rowspan);
        cell.setBackgroundColor(BAND);
        cell.setBorderColor(RULE);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(2);
        cell.setPaddingBottom(3);
        cell.setLeading(0, 1.1f);
        return cell;
    }

    private PdfPCell body(String text, int align, int rowspan) {
        return cell(new Phrase(text == null ? "" : text, font(regular, 6.5f, INK)), align, rowspan);
    }

    private static PdfPCell cell(Phrase phrase, int align, int rowspan) {
        PdfPCell cell = new PdfPCell(phrase);
        border(cell);
        cell.setRowspan(rowspan);
        cell.setHorizontalAlignment(align);
        return cell;
    }

    private static void border(PdfPCell cell) {
        cell.setBorderColor(RULE);
        cell.setPadding(2);
        cell.setPaddingBottom(3);
        cell.setMinimumHeight(13);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
    }

    /** Protokoły przekazania wewnętrznego, po jednym na wyrób. */
    public byte[] transfers(Register register) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 36, 36, 30, 30);
        try {
            PdfWriter.getInstance(document, out);
            document.addTitle("Protokoły przekazania " + DATE.format(register.productionDate()));
            document.open();
            for (int i = 0; i < register.lines().size(); i++) {
                if (i > 0 && i % TRANSFERS_PER_PAGE == 0) {
                    document.newPage();
                }
                document.add(transfer(register, register.lines().get(i)));
            }
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF protokołów przekazania", e);
        }
        return out.toByteArray();
    }

    private PdfPTable transfer(Register register, RegisterLine line) {
        PdfPTable table = new PdfPTable(new float[] {3, 4, 3, 2});
        table.setWidthPercentage(100);
        table.setSpacingAfter(26);
        table.setKeepTogether(true);
        PdfPCell title = new PdfPCell(new Phrase(
                "PROTOKÓŁ PRZEKAZANIA WEWNĘTRZNEGO Z DZIAŁU PRODUKCJI MIĘSA DO DZIAŁU WĘDLINY TRADYCJA",
                font(bold, 9.5f, INK)));
        title.setColspan(4);
        title.setBorder(Rectangle.BOTTOM);
        title.setBorderColor(RULE);
        title.setPaddingBottom(6);
        table.addCell(title);
        transferRow(table, "Data przekazania", DATE.format(register.productionDate()), "Ilość przekazana",
                quantity(line.productQuantity()) + " kg");
        transferRow(table, "Nazwa produktu", line.name(), "", "");
        transferRow(table, "Numer partii produkcyjnej", line.productionBatch(),
                "Termin przydatności do spożycia - spożyć do",
                line.expiryDate() != null ? DATE.format(line.expiryDate()) : "-");
        PdfPCell giving = plain(new Phrase("Podpis przekazującego: ............................",
                font(regular, 8.5f, INK)));
        giving.setColspan(2);
        giving.setPaddingTop(22);
        table.addCell(giving);
        PdfPCell taking = plain(new Phrase("Podpis odbierającego: ............................",
                font(regular, 8.5f, INK)));
        taking.setColspan(2);
        taking.setPaddingTop(22);
        taking.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.addCell(taking);
        return table;
    }

    private void transferRow(PdfPTable table, String label, String value, String secondLabel, String secondValue) {
        table.addCell(transferCell(label, regular, MUTED));
        table.addCell(transferCell(value, bold, INK));
        table.addCell(transferCell(secondLabel, regular, MUTED));
        table.addCell(transferCell(secondValue, bold, INK));
    }

    private PdfPCell transferCell(String text, BaseFont base, Color color) {
        PdfPCell cell = plain(new Phrase(text, font(base, 8.5f, color)));
        cell.setPaddingTop(7);
        cell.setLeading(0, 1.2f);
        return cell;
    }

    /** Formularz do uzupełnienia długopisem: ilość gotowego wyrobu przy wyprodukowanych wyrobach. */
    public byte[] form(Form form) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 28, 28, 28, 44);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED),
                    "Formularz karty HACCP · " + form.storeLabel() + " · wydruk " + DATE.format(LocalDate.now())));
            document.addTitle("Formularz karty HACCP");
            document.open();
            int perPage = FORM_ROWS * 2;
            int pages = Math.max(1, (form.lines().size() + perPage - 1) / perPage);
            for (int page = 0; page < pages; page++) {
                if (page > 0) {
                    document.newPage();
                }
                document.add(formHeader(form));
                int from = page * perPage;
                List<FormLine> left = slice(form.lines(), from, FORM_ROWS);
                List<FormLine> right = slice(form.lines(), from + FORM_ROWS, FORM_ROWS);
                PdfPTable columns = new PdfPTable(new float[] {1, 0.05f, 1});
                columns.setWidthPercentage(100);
                columns.addCell(nested(formColumn(writer.getDirectContent(), left)));
                columns.addCell(plain(new Phrase(" ")));
                columns.addCell(
                        nested(right.isEmpty() ? new PdfPTable(1) : formColumn(writer.getDirectContent(), right)));
                document.add(columns);
            }
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF formularza", e);
        }
        return out.toByteArray();
    }

    private PdfPTable formHeader(Form form) {
        PdfPTable header = new PdfPTable(new float[] {3, 2});
        header.setWidthPercentage(100);
        header.setSpacingAfter(10);
        Phrase title = new Phrase();
        title.add(new Phrase("Karta HACCP rzeźni - formularz\n", font(bold, 14, INK)));
        title.add(new Phrase(form.storeLabel() + " · wpisz ilość gotowego wyrobu (kg) przy wyprodukowanych",
                font(regular, 8, MUTED)));
        PdfPCell titleCell = plain(title);
        titleCell.setLeading(0, 1.3f);
        header.addCell(titleCell);
        PdfPCell date = plain(new Phrase("Data: ............................", font(bold, 10, INK)));
        date.setHorizontalAlignment(Element.ALIGN_RIGHT);
        date.setVerticalAlignment(Element.ALIGN_BOTTOM);
        header.addCell(date);
        return header;
    }

    private PdfPTable formColumn(PdfContentByte canvas, List<FormLine> lines) {
        PdfPTable table = new PdfPTable(new float[] {120, 40, 102});
        table.setWidthPercentage(100);
        for (String label : List.of("Wyrób", "Ilość kg", "Kod")) {
            PdfPCell cell = new PdfPCell(new Phrase(label, font(bold, 7.5f, MUTED)));
            cell.setBackgroundColor(BAND);
            cell.setBorderColor(LIGHT_RULE);
            cell.setPadding(4);
            cell.setHorizontalAlignment(label.equals("Wyrób") ? Element.ALIGN_LEFT : Element.ALIGN_CENTER);
            table.addCell(cell);
        }
        for (FormLine line : lines) {
            PdfPCell name = new PdfPCell(new Phrase(line.name(), font(regular, 7.5f, INK)));
            formBodyCell(name);
            table.addCell(name);
            PdfPCell quantity = new PdfPCell(new Phrase(" "));
            formBodyCell(quantity);
            table.addCell(quantity);
            PdfPCell code = new PdfPCell(PdfBarcodes.image(canvas, line.code(), 1f, 98, 28), false);
            formBodyCell(code);
            code.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(code);
        }
        return table;
    }

    private static void formBodyCell(PdfPCell cell) {
        cell.setBorderColor(LIGHT_RULE);
        cell.setPadding(3);
        cell.setFixedHeight(34);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
    }

    private static List<FormLine> slice(List<FormLine> lines, int from, int size) {
        return from >= lines.size() ? List.of() : lines.subList(from, Math.min(lines.size(), from + size));
    }

    private static PdfPCell nested(PdfPTable table) {
        PdfPCell cell = new PdfPCell(table);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(0);
        return cell;
    }

    private static PdfPCell plain(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(0);
        cell.setPaddingBottom(2);
        return cell;
    }

    private static String degrees(BigDecimal value) {
        return value != null ? quantity(value) + "°C" : "-";
    }

    private static String quantity(BigDecimal value) {
        return value == null ? "-" : new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
