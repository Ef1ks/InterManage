package com.intermanage.backend.transfernote.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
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
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.LineStatus;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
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

/**
 * Wydruk MM wydanych i przyjętych: A4 pionowo, każda MM z artykułami. Drukarka w sklepie jest czarno-biała, więc
 * niezgodna pozycja ma szare tło i pogrubienie, a nie kolor.
 */
@Component
public class TransferReportPdf {

    /** {@code differences}: drukować tylko pozycje, które się nie zgadzają. */
    public record Print(String title, String subtitle, boolean differences, List<TransferMovement> movements) {
    }

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(100, 100, 100);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);
    private static final Color WRONG = new Color(222, 222, 222);

    private final BaseFont regular;
    private final BaseFont bold;

    public TransferReportPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(Print print) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 32, 32, 32, 48);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PdfPageFooter(font(regular, 7.5f), print.title() + " · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))));
            document.addTitle(print.title());
            document.addCreator("Intermanage");
            document.open();
            document.add(new Paragraph(print.title(), font(bold, 17)));
            document.add(new Paragraph(print.subtitle(), font(regular, 10.5f)));
            if (print.movements().isEmpty()) {
                Paragraph empty = new Paragraph(print.differences() ? "Nie ma MM z różnicą." : "Nie ma MM.",
                        font(regular, 11));
                empty.setSpacingBefore(16);
                document.add(empty);
            }
            for (TransferMovement movement : print.movements()) {
                document.add(movement(movement, print.differences(), writer.getDirectContent()));
            }
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć raportu MM", e);
        }
        return out.toByteArray();
    }

    /** Nagłówek MM jest w tej samej tabeli co pozycje i powtarza się po przejściu na nową stronę. */
    private PdfPTable movement(TransferMovement movement, boolean differences, PdfContentByte canvas) {
        PdfPTable table = new PdfPTable(new float[] {47, 12, 12, 12, 17});
        table.setWidthPercentage(100);
        table.setSpacingBefore(14);
        table.setSplitRows(false);
        Phrase head = new Phrase(movement.fromStore() + "  →  " + movement.toStore() + "\n", font(bold, 11));
        head.add(new Phrase((movement.receiptId() != null ? "przyjęcie nr " : "nr ") + movement.number() + " · "
                + DATE.format(movement.date()) + " · " + (movement.receiptId() != null
                        && movement.status() == Status.WITHDRAWN ? "skorygowane" : label(movement.status())), font(regular, 9.5f)));
        for (TransferMovement.Receipt receipt : movement.receiptId() != null
                ? List.<TransferMovement.Receipt>of() : movement.receipts()) {
            head.add(new Phrase("\nPrzyjęto " + DATE.format(receipt.date())
                    + (receipt.number() == null ? "" : " · nr " + receipt.number())
                    + (receipt.by() == null ? "" : " · " + receipt.by()), muted(8.5f)));
        }
        if (movement.explanation() != null) {
            head.add(new Phrase("\nWyjaśnione: " + movement.explanation().description() + " ("
                    + movement.explanation().by() + ")", font(regular, 9)));
        }
        PdfPCell top = new PdfPCell(head);
        top.setColspan(5);
        top.setBackgroundColor(BAND);
        top.setBorder(Rectangle.TOP);
        top.setBorderColor(INK);
        top.setPadding(6);
        top.setLeading(0, 1.35f);
        table.addCell(top);
        List<String> labels = List.of("Artykuł", "Wydano", "Przyjęto", "Różnica", "Stan");
        for (int i = 0; i < labels.size(); i++) {
            PdfPCell cell = new PdfPCell(new Phrase(labels.get(i), new Font(bold, 8, Font.NORMAL, MUTED)));
            cell.setBorder(Rectangle.BOTTOM);
            cell.setBorderColor(RULE);
            cell.setPadding(4);
            cell.setHorizontalAlignment(i == 0 || i == 4 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT);
            table.addCell(cell);
        }
        table.setHeaderRows(2);
        List<TransferMovement.Line> lines = movement.lines().stream()
                .filter(line -> !differences || line.status() != LineStatus.RECEIVED).toList();
        for (TransferMovement.Line line : lines) {
            boolean wrong = line.status() != LineStatus.RECEIVED && line.status() != LineStatus.WAITING;
            Phrase article = new Phrase(Objects.toString(line.name(), "Bez nazwy"), font(wrong ? bold : regular, 9.5f));
            if (line.ean() == null || line.ean().isBlank()) {
                article.add(new Phrase("\nEAN brak", muted(7.5f)));
            }
            PdfBarcodes.addEan(article, canvas, line.ean());
            table.addCell(cell(article, Element.ALIGN_LEFT, wrong));
            table.addCell(cell(new Phrase(number(line.issued()), font(regular, 9.5f)), Element.ALIGN_RIGHT, wrong));
            table.addCell(cell(new Phrase(number(line.received()), font(regular, 9.5f)), Element.ALIGN_RIGHT, wrong));
            table.addCell(cell(new Phrase(line.difference() == null || line.difference().signum() == 0 ? "" : (line.difference().signum() > 0
                    ? "+" : "") + number(line.difference()), font(bold, 9.5f)), Element.ALIGN_RIGHT, wrong));
            table.addCell(cell(new Phrase(label(line.status()), font(wrong ? bold : regular, 8.5f)),
                    Element.ALIGN_LEFT, wrong));
        }
        return table;
    }

    private static String label(Status status) {
        return switch (status) {
            case WAITING -> "czeka na przeliczenie";
            case WITHDRAWN -> "wycofana";
            case COUNTED -> "przeliczona, czeka na przyjęcie";
            case RECOUNT -> "do ponownego przeliczenia";
            case UNDERWAY -> "przyjęcie w trakcie";
            case RECEIVED -> "przyjęta w całości";
            case DIFFERENCE -> "różnica";
            case UNISSUED -> "przyjęte bez wydania";
        };
    }

    private static String label(LineStatus status) {
        return switch (status) {
            case WAITING -> "czeka";
            case RECEIVED -> "przyjęty";
            case PARTIAL -> "przyjęty częściowo";
            case MISSING -> "nieprzyjęty";
            case EXCESS -> "przyjęto więcej";
            case UNISSUED -> "bez wydania";
        };
    }

    private static PdfPCell cell(Phrase phrase, int alignment, boolean wrong) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setPadding(4);
        cell.setPaddingBottom(5);
        cell.setLeading(0, 1.2f);
        cell.setHorizontalAlignment(alignment);
        if (wrong) {
            cell.setBackgroundColor(WRONG);
        }
        return cell;
    }

    private static Font font(BaseFont base, float size) {
        return new Font(base, size, Font.NORMAL, INK);
    }

    private Font muted(float size) {
        return new Font(regular, size, Font.NORMAL, MUTED);
    }

    private static String number(BigDecimal value) {
        return value == null ? "" : new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(POLISH)).format(value);
    }
}
