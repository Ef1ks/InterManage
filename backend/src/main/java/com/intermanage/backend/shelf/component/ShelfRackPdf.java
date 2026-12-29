package com.intermanage.backend.shelf.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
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
 * Wydruk regału (A4 pionowo): schemat półek od góry (najwyższa) do dołu (półka 1) z liczbą artykułów i krótkich
 * terminów, a pod nim zawartość każdej półki w tej samej kolejności, z kodem półki do zeskanowania. Krótki termin
 * (partia w oknie alertu) jest na kolorowym tle i z pogrubioną datą.
 */
@Component
public class ShelfRackPdf {

    /** Półka do wydruku: numer, kod i produkty z alertem ({@code ShelfItem.risk}). */
    public record ShelfPrint(int position, String code, List<ShelfDtos.ShelfItem> items) {
    }

    /** Regał do wydruku; {@code shelves} od półki 1 (dół). */
    public record RackPrint(String name, String kindLabel, String aisle, String code, String shelfWord,
            List<ShelfPrint> shelves, LocalDateTime printedAt) {
    }

    private static final Color MUTED = new Color(0x55, 0x5b, 0x66);
    private static final Color LINE = new Color(0xc8, 0xcd, 0xd5);
    private static final Color HEAD = new Color(0xee, 0xf0, 0xf3);
    private static final Color HIGH = new Color(0xfc, 0xa5, 0xa5);
    private static final Color MEDIUM = new Color(0xfc, 0xd3, 0x4d);
    private static final Color LIKELY = new Color(0xd4, 0xd4, 0xd8);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final PdfFonts fonts;

    public ShelfRackPdf(PdfFonts fonts) {
        this.fonts = fonts;
    }

    public byte[] pdf(RackPrint rack) {
        Document document = new Document(PageSize.A4, 32, 32, 30, 36);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfWriter writer = PdfWriter.getInstance(document, out);
        BaseFont regular = fonts.regular();
        BaseFont bold = fonts.bold();
        writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), rack.name()
                + " · wydruk " + STAMP.format(rack.printedAt())));
        document.open();

        // Nagłówek: nazwa, alejka i kod regału z kodem kreskowym po prawej.
        PdfPTable header = new PdfPTable(new float[] { 3, 1.4f });
        header.setWidthPercentage(100);
        PdfPCell title = cell(Rectangle.NO_BORDER);
        title.addElement(new Paragraph(rack.name(), font(bold, 20, Color.BLACK)));
        String sub = (rack.aisle() == null ? "" : rack.aisle() + " · ") + rack.shelves().size() + " "
                + plural(rack.shelfWord(), rack.shelves().size()) + " · stan na " + STAMP.format(rack.printedAt());
        title.addElement(new Paragraph(sub, font(regular, 9, MUTED)));
        header.addCell(title);
        PdfPCell code = cell(Rectangle.NO_BORDER);
        if (rack.code() != null) {
            Image barcode = PdfBarcodes.image(writer.getDirectContent(), rack.code(), 1.1f, 140, 34);
            barcode.setAlignment(Image.ALIGN_RIGHT);
            code.addElement(barcode);
        }
        header.addCell(code);
        document.add(header);

        // Schemat: najwyższa półka na górze, jak regał stoi w sklepie.
        document.add(spaced(new Paragraph("Schemat", font(bold, 11, Color.BLACK)), 10, 4));
        PdfPTable scheme = new PdfPTable(new float[] { 1.1f, 3, 1.6f });
        scheme.setWidthPercentage(100);
        int top = rack.shelves().size();
        for (int i = top - 1; i >= 0; i--) {
            ShelfPrint shelf = rack.shelves().get(i);
            Color fill = fill(worst(shelf.items()));
            long alerts = shelf.items().stream().filter(item -> item.risk() != null).count();
            String where = shelf.position() == 1 && top > 1 ? " (dół)" : shelf.position() == top && top > 1
                    ? " (góra)" : "";
            scheme.addCell(schemeCell(rack.shelfWord() + " " + shelf.position() + where, bold, fill));
            scheme.addCell(schemeCell(shelf.items().isEmpty() ? "pusta" : shelf.items().size() + " art.", regular,
                    fill));
            scheme.addCell(schemeCell(alerts == 0 ? "" : alerts + " krótki termin", bold, fill));
        }
        document.add(scheme);

        // Zawartość półek w tej samej kolejności co schemat.
        for (int i = top - 1; i >= 0; i--) {
            ShelfPrint shelf = rack.shelves().get(i);
            PdfPTable heading = new PdfPTable(new float[] { 3, 1.4f });
            heading.setWidthPercentage(100);
            heading.setSpacingBefore(14);
            heading.setKeepTogether(true);
            PdfPCell label = cell(Rectangle.BOTTOM);
            label.setBorderColor(LINE);
            label.setVerticalAlignment(Element.ALIGN_BOTTOM);
            Phrase text = new Phrase();
            text.add(new Chunk(rack.shelfWord() + " " + shelf.position(), font(bold, 13, Color.BLACK)));
            text.add(new Chunk("   " + shelf.items().size() + " art." + (shelf.code() == null ? ""
                    : " · " + shelf.code()), font(regular, 9, MUTED)));
            label.addElement(new Paragraph(text));
            heading.addCell(label);
            PdfPCell shelfCode = cell(Rectangle.BOTTOM);
            shelfCode.setBorderColor(LINE);
            if (shelf.code() != null) {
                Image barcode = PdfBarcodes.image(writer.getDirectContent(), shelf.code(), 0.9f, 110, 22);
                barcode.setAlignment(Image.ALIGN_RIGHT);
                shelfCode.addElement(barcode);
            }
            heading.addCell(shelfCode);
            document.add(heading);
            if (shelf.items().isEmpty()) {
                document.add(spaced(new Paragraph("Półka jest pusta.", font(regular, 9, MUTED)), 4, 0));
                continue;
            }
            document.add(items(shelf.items(), regular, bold, writer.getDirectContent()));
        }
        document.close();
        return out.toByteArray();
    }

    private PdfPTable items(List<ShelfDtos.ShelfItem> items, BaseFont regular, BaseFont bold,
            PdfContentByte canvas) {
        PdfPTable table = new PdfPTable(new float[] { 0.5f, 4.3f, 1.6f, 2.4f, 1.3f, 0.9f, 1.5f });
        table.setWidthPercentage(100);
        table.setSpacingBefore(4);
        table.setHeaderRows(1);
        for (String head : new String[] { "Lp.", "Nazwa", "Marka", "EAN", "ITM8", "Stan", "Najbl. data" }) {
            PdfPCell cell = new PdfPCell(new Phrase(head, font(bold, 7.5f, MUTED)));
            cell.setBackgroundColor(HEAD);
            cell.setBorderColor(LINE);
            cell.setPadding(3);
            table.addCell(cell);
        }
        int number = 1;
        for (ShelfDtos.ShelfItem item : items) {
            Color fill = fill(item.risk());
            Font text = font(regular, 8, Color.BLACK);
            table.addCell(row(String.valueOf(number++), text, fill, Element.ALIGN_RIGHT));
            table.addCell(row(item.name() == null ? "" : item.name(), font(bold, 8, Color.BLACK), fill,
                    Element.ALIGN_LEFT));
            table.addCell(row(item.brand() == null ? "" : item.brand(), text, fill, Element.ALIGN_LEFT));
            table.addCell(row(PdfBarcodes.ean(canvas, item.ean()), fill, Element.ALIGN_LEFT));
            table.addCell(row(item.itm8().replaceFirst("^0+(?=.)", ""), text, fill, Element.ALIGN_LEFT));
            table.addCell(row(stock(item.stock()), text, fill, Element.ALIGN_RIGHT));
            LocalDate expiry = item.nearestExpiry();
            table.addCell(row(expiry == null ? "" : DAY.format(expiry),
                    item.risk() == null ? text : font(bold, 8, Color.BLACK), fill, Element.ALIGN_LEFT));
        }
        return table;
    }

    private static ShelfDtos.ShelfItem worstHolder(List<ShelfDtos.ShelfItem> items) {
        ShelfDtos.ShelfItem worst = null;
        for (ShelfDtos.ShelfItem item : items) {
            if (item.risk() != null && (worst == null || item.risk().ordinal() < worst.risk().ordinal())) {
                worst = item;
            }
        }
        return worst;
    }

    private static ExpiryScoring.Risk worst(List<ShelfDtos.ShelfItem> items) {
        ShelfDtos.ShelfItem holder = worstHolder(items);
        return holder == null ? null : holder.risk();
    }

    private static Color fill(ExpiryScoring.Risk risk) {
        if (risk == null) {
            return null;
        }
        return switch (risk) {
            case HIGH_RISK -> HIGH;
            case MEDIUM_RISK -> MEDIUM;
            case LIKELY_SOLD -> LIKELY;
        };
    }

    private PdfPCell schemeCell(String text, BaseFont base, Color fill) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font(base, 10, Color.BLACK)));
        cell.setMinimumHeight(24);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPaddingLeft(6);
        cell.setBorderColor(Color.DARK_GRAY);
        cell.setBorderWidth(1);
        if (fill != null) {
            cell.setBackgroundColor(fill);
        }
        return cell;
    }

    private static PdfPCell row(String text, Font font, Color fill, int align) {
        return row(new Phrase(text, font), fill, align);
    }

    private static PdfPCell row(Phrase phrase, Color fill, int align) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setHorizontalAlignment(align);
        cell.setBorderColor(LINE);
        cell.setPadding(3);
        if (fill != null) {
            cell.setBackgroundColor(fill);
        }
        return cell;
    }

    private static PdfPCell cell(int border) {
        PdfPCell cell = new PdfPCell();
        cell.setBorder(border);
        cell.setPadding(2);
        return cell;
    }

    private static Paragraph spaced(Paragraph paragraph, float before, float after) {
        paragraph.setSpacingBefore(before);
        paragraph.setSpacingAfter(after);
        return paragraph;
    }

    private static String stock(BigDecimal stock) {
        return stock == null ? "" : stock.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String plural(String word, int count) {
        boolean part = word.startsWith("Cz");
        if (count == 1) {
            return part ? "część" : "półka";
        }
        boolean few = count % 10 >= 2 && count % 10 <= 4 && (count % 100 < 10 || count % 100 >= 20);
        return part ? "części" : few ? "półki" : "półek";
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
