package com.intermanage.backend.shelf.component;

import java.io.ByteArrayOutputStream;
import java.util.List;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfBarcodes;
import com.intermanage.backend.common.component.PdfFonts;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Etykiety z kodami regałów i półek do naklejenia. Na razie zwykły arkusz A4 w układzie popularnych naklejek
 * 3 × 8 (70 × 37 mm, bez marginesów), do wydruku na dowolnej drukarce; pod drukarkę etykiet zmieni się sam układ.
 */
@Component
public class ShelfLabelsPdf {

    /**
     * Etykieta: górna linia (alejka), duży napis (regał, półka), kod do skanowania i opcjonalny dopisek pod kodem
     * (na regale numeracja półek: „5 półek · 1 = dół, 5 = góra”).
     */
    public record Label(String top, String title, String code, String note) {

        public Label(String top, String title, String code) {
            this(top, title, code, null);
        }
    }

    private static final float MM = 72f / 25.4f;
    private static final int COLUMNS = 3;
    private static final float LABEL_HEIGHT = 37 * MM;
    private static final float TOP_MARGIN = 0.5f * MM;

    private final PdfFonts fonts;

    public ShelfLabelsPdf(PdfFonts fonts) {
        this.fonts = fonts;
    }

    public byte[] pdf(List<Label> labels) {
        Document document = new Document(PageSize.A4, 0, 0, TOP_MARGIN, 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfWriter writer = PdfWriter.getInstance(document, out);
        document.open();
        PdfContentByte canvas = writer.getDirectContent();
        Font small = new Font(fonts.regular(), 8);
        Font big = new Font(fonts.bold(), 13);
        Font noteFont = new Font(fonts.bold(), 8);
        PdfPTable table = new PdfPTable(COLUMNS);
        table.setWidthPercentage(100);
        for (Label label : labels) {
            PdfPCell cell = new PdfPCell();
            cell.setFixedHeight(LABEL_HEIGHT);
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPadding(6);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            Paragraph top = new Paragraph(label.top() == null ? " " : label.top(), small);
            top.setAlignment(Element.ALIGN_CENTER);
            cell.addElement(top);
            Paragraph title = new Paragraph(label.title(), big);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(3);
            cell.addElement(title);
            com.lowagie.text.Image barcode = PdfBarcodes.image(canvas, label.code(), 1.1f, 60 * MM, 16 * MM);
            barcode.setAlignment(com.lowagie.text.Image.ALIGN_CENTER);
            cell.addElement(barcode);
            if (label.note() != null) {
                Paragraph note = new Paragraph(label.note(), noteFont);
                note.setAlignment(Element.ALIGN_CENTER);
                note.setSpacingBefore(1);
                cell.addElement(note);
            }
            table.addCell(cell);
        }
        table.completeRow();
        document.add(table);
        document.close();
        return out.toByteArray();
    }
}
