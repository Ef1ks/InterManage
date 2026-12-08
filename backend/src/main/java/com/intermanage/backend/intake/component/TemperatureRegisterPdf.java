package com.intermanage.backend.intake.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.common.component.PdfPageFooter;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.store.entity.Store;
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
 * Rejestr temperatur przyjęć (HACCP): A4 poziomo, dostawy z temperaturą w okresie, temperatura poza normą pogrubiona
 * z „poza normą”, ostatnia kolumna na podpis.
 */
@Component
public class TemperatureRegisterPdf {

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);
    private static final Color ALERT = new Color(185, 28, 28);

    private static final float MARGIN = 28;
    private static final String[] HEADERS = {"Data i godzina", "Dostawca", "Dokument", "Chłodzone °C", "Mrożone °C",
            "Przyjął", "Uwagi", "Podpis"};
    private static final float[] WIDTHS = {78, 150, 95, 62, 62, 95, 150, 80};

    private final BaseFont regular;
    private final BaseFont bold;

    public TemperatureRegisterPdf(PdfFonts fonts) {
        this.regular = fonts.regular();
        this.bold = fonts.bold();
    }

    public byte[] pdf(Store store, LocalDate from, LocalDate to, List<Delivery> deliveries, String printedBy) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        com.lowagie.text.Document document = new com.lowagie.text.Document(PageSize.A4.rotate(), MARGIN, MARGIN,
                MARGIN, 40);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String footer = "Rejestr temperatur przyjęć · sklep " + store.getNumber() + " · wydruk "
                    + DATE_TIME.format(ZonedDateTime.now(StoreTime.ZONE))
                    + (printedBy != null ? " · " + printedBy : "");
            writer.setPageEvent(new PdfPageFooter(font(regular, 7, MUTED), footer));
            document.addTitle("Rejestr temperatur przyjęć");
            document.addCreator("Intermanage");
            document.open();
            document.add(header(store, from, to, deliveries.size()));
            document.add(table(deliveries));
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć wydruku rejestru temperatur", e);
        }
        return out.toByteArray();
    }

    private Paragraph header(Store store, LocalDate from, LocalDate to, int count) {
        Paragraph header = new Paragraph();
        header.setSpacingAfter(8);
        header.add(new Phrase("Rejestr temperatur przyjęć towaru\n", font(bold, 14, INK)));
        header.add(new Phrase("Sklep " + store.getNumber() + " · " + store.getName() + " · okres "
                + DATE.format(from) + " - " + DATE.format(to) + " · dostaw: " + count + "\n", font(regular, 9, INK)));
        header.add(new Phrase("Norma przyjęcia: towar chłodzony do "
                + DeliveryIntakeService.CHILLED_MAX.toPlainString() + " °C, mrożony do "
                + DeliveryIntakeService.FROZEN_MAX.toPlainString() + " °C.", font(regular, 7.5f, MUTED)));
        return header;
    }

    private PdfPTable table(List<Delivery> deliveries) throws DocumentException {
        PdfPTable table = new PdfPTable(WIDTHS);
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        for (String title : HEADERS) {
            PdfPCell cell = cell(new Phrase(title, font(bold, 7, MUTED)));
            cell.setBackgroundColor(BAND);
            table.addCell(cell);
        }
        for (Delivery delivery : deliveries) {
            table.addCell(text(DATE_TIME.format(delivery.getCreatedAt().atZone(StoreTime.ZONE))));
            table.addCell(text(supplier(delivery)));
            table.addCell(text(delivery.getDocumentNumber()));
            table.addCell(temperature(delivery.getChilledTemperature(),
                    over(delivery.getChilledTemperature(), DeliveryIntakeService.CHILLED_MAX)));
            table.addCell(temperature(delivery.getFrozenTemperature(),
                    over(delivery.getFrozenTemperature(), DeliveryIntakeService.FROZEN_MAX)));
            table.addCell(text(delivery.getCreatedBy().getDisplayName()));
            table.addCell(text(delivery.getDescription()));
            PdfPCell signature = text(null);
            signature.setMinimumHeight(20);
            table.addCell(signature);
        }
        return table;
    }

    private static String supplier(Delivery delivery) {
        if (delivery.getSupplier() != null) {
            return delivery.getSupplier().getName();
        }
        return delivery.getSupplierName() != null ? delivery.getSupplierName() : "Kurier";
    }

    private static boolean over(BigDecimal value, BigDecimal max) {
        return value != null && value.compareTo(max) > 0;
    }

    private PdfPCell temperature(BigDecimal value, boolean alert) {
        if (value == null) {
            return text(null);
        }
        String label = value.toPlainString().replace('.', ',') + (alert ? "  poza normą" : "");
        PdfPCell cell = cell(new Phrase(label, alert ? font(bold, 8, ALERT) : font(regular, 8, INK)));
        cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        return cell;
    }

    private PdfPCell text(String value) {
        return cell(new Phrase(value != null ? value : "", font(regular, 8, INK)));
    }

    private static PdfPCell cell(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(0.5f);
        cell.setPadding(4);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        return cell;
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }
}
