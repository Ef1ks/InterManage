package com.intermanage.backend.transfernote.component;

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
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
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

/** Wydruk MM do towaru: A4 pionowo, oba sklepy, pozycje z ceną zakupu netto i miejsca na podpisy. */
@Component
public class TransferNotePdf {

    /** {@code number}: z Mercalys albo tymczasowy; {@code cancelled}: MM nie powstała, wydruk to mówi. */
    public record Print(String title, String number, LocalDate date, String from, String to, boolean cancelled,
            List<Line> lines) {
    }

    /** {@code unitNet}: cena netto ostatniego zakupu, {@code null} = nieznana. */
    public record Line(String name, String ean, String itm8, BigDecimal quantity, BigDecimal unitNet) {

        BigDecimal value() {
            return unitNet == null ? null : unitNet.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
        }
    }

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);

    private final BaseFont regular;
    private final BaseFont bold;

    public TransferNotePdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(Print print) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 32, 32, 32, 48);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7.5f), print.number() + " · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))));
            document.addTitle(print.number());
            document.addCreator("Intermanage");
            document.open();
            Paragraph title = new Paragraph(print.title(), font(bold, 17));
            title.setSpacingAfter(4);
            document.add(title);
            document.add(new Paragraph("nr " + print.number() + " · " + DATE.format(print.date()),
                    font(regular, 10.5f)));
            if (print.cancelled()) {
                document.add(new Paragraph("ANULOWANA", font(bold, 13)));
            }
            document.add(stores(print));
            document.add(lines(print.lines(), writer.getDirectContent()));
            document.add(signatures());
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku MM", e);
        }
        return out.toByteArray();
    }

    private PdfPTable stores(Print print) {
        PdfPTable table = table(new float[] {50, 50}, 12);
        for (String[] side : new String[][] {{"Sklep wydający", print.from()}, {"Sklep przyjmujący", print.to()}}) {
            Phrase phrase = new Phrase(side[0] + "\n", muted(8));
            phrase.add(new Phrase(Objects.toString(side[1], "–"), font(bold, 11)));
            PdfPCell cell = new PdfPCell(phrase);
            cell.setBackgroundColor(BAND);
            cell.setBorder(Rectangle.BOX);
            cell.setBorderColor(Color.WHITE);
            cell.setBorderWidth(2);
            cell.setPadding(7);
            cell.setLeading(0, 1.35f);
            table.addCell(cell);
        }
        return table;
    }

    private PdfPTable lines(List<Line> lines, PdfContentByte canvas) {
        PdfPTable table = table(new float[] {6, 53, 13, 13, 15}, 12);
        table.setHeaderRows(1);
        table.setSplitRows(false);
        List<String> labels = List.of("Lp.", "Artykuł", "Ilość", "Cena netto", "Wartość netto");
        for (int i = 0; i < labels.size(); i++) {
            PdfPCell cell = new PdfPCell(new Phrase(labels.get(i), new Font(bold, 8, Font.NORMAL, MUTED)));
            cell.setBackgroundColor(BAND);
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPadding(4);
            cell.setHorizontalAlignment(i == 1 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT);
            table.addCell(cell);
        }
        BigDecimal total = BigDecimal.ZERO;
        int unpriced = 0;
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            Phrase article = new Phrase(Objects.toString(line.name(), "Bez nazwy"), font(regular, 9.5f));
            article.add(new Phrase(line.itm8().isEmpty() ? "\nNie ma w kartotece" : "\nITM8 " + line.itm8(),
                    muted(7.5f)));
            PdfBarcodes.addEan(article, canvas, line.ean());
            table.addCell(body(new Phrase(String.valueOf(i + 1), muted(9)), Element.ALIGN_RIGHT));
            table.addCell(body(article, Element.ALIGN_LEFT));
            table.addCell(body(new Phrase(number("#,##0.###", line.quantity()), font(bold, 10)),
                    Element.ALIGN_RIGHT));
            table.addCell(body(new Phrase(number("#,##0.00##", line.unitNet()), font(regular, 9)),
                    Element.ALIGN_RIGHT));
            table.addCell(body(new Phrase(number("#,##0.00", line.value()), font(regular, 9)), Element.ALIGN_RIGHT));
            if (line.value() == null) {
                unpriced++;
            } else {
                total = total.add(line.value());
            }
        }
        PdfPCell label = total("Razem" + (unpriced > 0 ? " (pozycji bez ceny: " + unpriced + ")" : ""),
                Element.ALIGN_LEFT);
        label.setColspan(4);
        table.addCell(label);
        table.addCell(total(number("#,##0.00", total), Element.ALIGN_RIGHT));
        return table;
    }

    private PdfPTable signatures() {
        PdfPTable table = table(new float[] {45, 10, 45}, 8);
        table.setKeepTogether(true);
        // Miejsce na podpis w tabeli, nie w odstępie przed nią: odstęp ginie, gdy podpisy przejdą na nową stronę.
        PdfPCell space = new PdfPCell(new Phrase(" "));
        space.setColspan(3);
        space.setBorder(Rectangle.NO_BORDER);
        space.setFixedHeight(42);
        table.addCell(space);
        for (String label : List.of("Wydał", "", "Przyjął")) {
            PdfPCell cell = new PdfPCell(new Phrase(label, muted(8)));
            cell.setBorder(label.isEmpty() ? Rectangle.NO_BORDER : Rectangle.TOP);
            cell.setBorderColor(MUTED);
            cell.setPaddingTop(4);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(cell);
        }
        return table;
    }

    private static PdfPTable table(float[] widths, float spacing) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setSpacingBefore(spacing);
        return table;
    }

    private static PdfPCell body(Phrase phrase, int alignment) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setPadding(4);
        cell.setPaddingBottom(5);
        cell.setLeading(0, 1.2f);
        cell.setHorizontalAlignment(alignment);
        return cell;
    }

    private PdfPCell total(String text, int alignment) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font(bold, 9.5f)));
        cell.setBorder(Rectangle.TOP);
        cell.setBorderColor(INK);
        cell.setPadding(4);
        cell.setHorizontalAlignment(alignment);
        return cell;
    }

    private static Font font(BaseFont base, float size) {
        return new Font(base, size, Font.NORMAL, INK);
    }

    private Font muted(float size) {
        return new Font(regular, size, Font.NORMAL, MUTED);
    }

    private static String number(String pattern, BigDecimal value) {
        return value == null ? "" : new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }
}
