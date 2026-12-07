package com.intermanage.backend.ksef.component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.intermanage.backend.common.component.PdfFonts;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Block;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Entry;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Invoice;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Line;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Party;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.Table;
import com.intermanage.backend.ksef.component.KsefInvoiceReader.TaxRow;
import com.lowagie.text.BadElementException;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.SplitCharacter;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Faktura z KSeF jako PDF do czytania i wydruku, zrobiona z jej XML: nagłówek z numerem KSeF i kodem QR
 * weryfikacji (KOD I z KSeF), strony transakcji, pozycje, podsumowanie stawek, płatność i pozostałe dane z pliku.
 * Puste sekcje są pomijane. Dokumentem pozostaje XML w KSeF.
 */
@Component
public class KsefInvoicePdf {

    private static final ZoneId STORE_ZONE = ZoneId.of("Europe/Warsaw");
    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", POLISH);
    private static final DateTimeFormatter QR_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private static final Color INK = new Color(23, 23, 23);
    private static final Color MUTED = new Color(115, 115, 115);
    private static final Color RULE = new Color(212, 212, 212);
    private static final Color BAND = new Color(244, 244, 245);
    private static final float[] ENTRY_WIDTHS = {30, 70};
    /** Dodatkowy opis pozycji z {@link KsefInvoiceReader}: "Klucz (poz. 000001)". */
    private static final Pattern LINE_NOTE = Pattern.compile("(.*) \\(poz\\. ([^)]+)\\)");
    /** Numery WZ: element WZ faktury ("Dokumenty WZ") i dodatkowe opisy w rodzaju "Nr WZ RABEN". */
    private static final Pattern DELIVERY_NOTES = Pattern.compile("\\bWZ\\b", Pattern.CASE_INSENSITIVE);
    /** Wiersz numerów WZ łamie się tylko na spacji po przecinku, czyli między numerami, nie w środku numeru. */
    private static final SplitCharacter AFTER_COMMA = (start, current, end, chars, chunks) ->
            current > start && chars[current] == ' ' && chars[current - 1] == ',';

    private final KsefInvoiceReader reader;
    private final BaseFont regular;
    private final BaseFont bold;
    private final String verificationBaseUrl;

    public KsefInvoicePdf(KsefInvoiceReader reader, PdfFonts fonts, @Value("${app.ksef.base-url}") String apiUrl) {
        this.reader = reader;
        this.regular = fonts.regular();
        this.bold = fonts.bold();
        this.verificationBaseUrl = verificationBaseUrl(apiUrl);
    }

    /**
     * Adres weryfikacji faktury dla środowiska z {@code app.ksef.base-url}: api.ksef.mf.gov.pl → qr.ksef.mf.gov.pl,
     * api-test → qr-test, api-demo → qr-demo.
     */
    public static String verificationBaseUrl(String apiUrl) {
        String host = URI.create(apiUrl).getHost();
        return "https://" + host.replaceFirst("^api", "qr");
    }

    /**
     * KOD I z KSeF: {@code /invoice/{NIP sprzedawcy}/{data wystawienia DD-MM-RRRR}/{SHA-256 pliku w Base64URL}}.
     * Po zeskanowaniu KSeF pokazuje, czy faktura o tej treści jest w systemie.
     */
    public String verificationUrl(byte[] xml, String sellerNip, LocalDate issueDate) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(xml);
            return verificationBaseUrl + "/invoice/" + sellerNip + "/" + QR_DATE.format(issueDate) + "/"
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Wariant wydruku: pełna faktura albo podstawowa do wprowadzania danych (nagłówek z numerem, pod nim dokumenty WZ
     * w jednej linii, sprzedawca, korekta, pozycje, sumy według stawek i dodatkowe opisy; bez stron, płatności
     * i reszty). W obu wariantach numery WZ stoją zaraz pod numerem dokumentu.
     */
    public enum Variant {
        FULL, BASIC
    }

    /** {@code acceptedAt}: data nadania numeru KSeF. Rzuca {@link KsefInvoiceReader.InvalidInvoiceException}. */
    public byte[] pdf(byte[] xml, String ksefNumber, String sellerNip, Instant acceptedAt) {
        return pdf(xml, ksefNumber, sellerNip, acceptedAt, Variant.FULL);
    }

    public byte[] pdf(byte[] xml, String ksefNumber, String sellerNip, Instant acceptedAt, Variant variant) {
        Invoice invoice = reader.read(xml);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 36, 36, 36, 54);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PageFooter(font(regular, 7.5f, MUTED),
                    invoice.kind() + " " + Objects.toString(invoice.number(), "") + " · KSeF " + ksefNumber));
            document.addTitle(invoice.kind() + " " + Objects.toString(invoice.number(), ksefNumber));
            document.addSubject("Faktura z KSeF " + ksefNumber);
            document.addCreator("Intermanage");
            document.open();

            String qr = invoice.issueDate() != null ? verificationUrl(xml, sellerNip, invoice.issueDate()) : null;
            writeHeader(document, writer.getDirectContent(), invoice, ksefNumber, qr);
            // Numery WZ zaraz pod numerem dokumentu, a nie na końcu wydruku.
            List<Entry> deliveryNotes = deliveryNotes(invoice.additional());
            writeDeliveryNotes(document, deliveryNotes);
            List<Entry> additional = invoice.additional().stream()
                    .filter(entry -> !deliveryNotes.contains(entry)).toList();
            if (variant == Variant.BASIC) {
                writeBasic(document, invoice, additional);
                document.close();
                return out.toByteArray();
            }
            writeDates(document, invoice, acceptedAt);
            writeParties(document, invoice);
            entries(document, "Korekta", invoice.correctionDetails());
            if (!invoice.lines().isEmpty()) {
                document.add(linesTable("Pozycje", invoice.lines()));
            }
            writeTotals(document, invoice);
            writeSettlement(document, invoice);
            if (!invoice.annotations().isEmpty()) {
                PdfPTable annotations = sectionTable("Adnotacje", new float[] {1}, 0);
                for (String annotation : invoice.annotations()) {
                    textRow(annotations, "•  " + annotation, font(bold, 8.5f, INK));
                }
                document.add(annotations);
            }
            entries(document, "Płatność", invoice.payment());
            entries(document, "Warunki transakcji", invoice.transaction());
            entries(document, "Dodatkowe informacje", additional);
            if (!invoice.orderLines().isEmpty()) {
                document.add(linesTable("Zamówienie" + (invoice.orderValue() != null
                        ? " · wartość " + KsefInvoiceReader.money(invoice.orderValue()) + " " + currency(invoice)
                        : ""), invoice.orderLines()));
            }
            for (Block block : invoice.attachment()) {
                writeBlock(document, block);
            }
            if (!invoice.footerNotes().isEmpty() || !invoice.registries().isEmpty()) {
                PdfPTable footer = sectionTable("Informacje sprzedawcy", ENTRY_WIDTHS, 0);
                for (String note : invoice.footerNotes()) {
                    textRow(footer, note, font(regular, 8, INK));
                }
                addEntries(footer, invoice.registries());
                document.add(footer);
            }
            writeSource(document, invoice, ksefNumber);
            document.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Nie udało się utworzyć PDF faktury", e);
        }
        return out.toByteArray();
    }

    /** Wydruk do wprowadzania: sprzedawca i data jednym wierszem, korekta, pozycje, sumy i dodatkowe opisy (WZ są pod nagłówkiem). */
    private void writeBasic(Document document, Invoice invoice, List<Entry> additional) throws DocumentException {
        List<Entry> summary = new ArrayList<>();
        if (invoice.seller() != null) {
            summary.add(new Entry("Sprzedawca", Stream.concat(Stream.of(invoice.seller().name()),
                    invoice.seller().identifiers().stream()).filter(Objects::nonNull)
                    .collect(Collectors.joining(" · "))));
        }
        if (invoice.issueDate() != null) {
            summary.add(new Entry("Data wystawienia", KsefInvoiceReader.formatDate(invoice.issueDate())));
        }
        invoice.payment().stream().filter(entry -> "Termin płatności".equals(entry.label())).forEach(summary::add);
        entries(document, "Faktura", summary);
        entries(document, "Korekta", invoice.correctionDetails());
        // Opisy pozycji (EAN, partia z numerem wiersza) idą pod nazwę pozycji, w "Opis" zostaje to, co o fakturze.
        Map<String, List<String>> lineNotes = new HashMap<>();
        List<Entry> notes = new ArrayList<>();
        for (Entry entry : additional) {
            Matcher row = LINE_NOTE.matcher(Objects.toString(entry.label(), ""));
            if (row.matches() && entry.value() != null) {
                lineNotes.computeIfAbsent(lineKey(row.group(2)), key -> new ArrayList<>())
                        .add(row.group(1) + " " + entry.value());
            } else {
                notes.add(entry);
            }
        }
        List<Line> lines = invoice.lines().stream().map(line -> {
            List<String> extra = line.number() != null ? lineNotes.remove(lineKey(line.number())) : null;
            return extra == null ? line : new Line(line.number(), line.name(),
                    Stream.concat(line.details().stream(), extra.stream()).toList(), line.quantity(), line.unit(),
                    line.unitNet(), line.unitGross(), line.discount(), line.rate(), line.net(), line.vat(),
                    line.gross(), line.beforeCorrection(), line.grossComputed(), line.gtin());
        }).toList();
        // Opis wiersza, którego nie ma wśród pozycji, nie znika.
        lineNotes.forEach((row, values) -> values.forEach(value -> notes.add(new Entry("Poz. " + row, value))));
        if (!lines.isEmpty()) {
            document.add(linesTable("Pozycje", lines));
        }
        writeTotals(document, invoice);
        writeSettlement(document, invoice);
        entries(document, "Opis", notes);
    }

    /**
     * „Dodatkowe rozliczenia na fakturze”: obciążenia i odliczenia (np. „Zwrot z tytułu kaucji”) w tabelach jak na
     * wydruku dostawcy, a pod nimi kwota faktury bez kaucji i z kaucją oraz kwota do zapłaty albo do rozliczenia.
     */
    private void writeSettlement(Document document, Invoice invoice) throws DocumentException {
        KsefInvoiceReader.Settlement settlement = invoice.settlement();
        String currency = currency(invoice);
        if (!settlement.isEmpty()) {
            PdfPTable section = sectionTable("Dodatkowe rozliczenia na fakturze", new float[] {1}, 0);
            settlementTable(section, "Obciążenia", "Powód obciążenia", "Kwota doliczona do kwoty należności ogółem",
                    settlement.charges(), "Suma obciążeń", settlement.chargesSum());
            settlementTable(section, "Odliczenia", "Powód odliczenia", "Kwota odliczona od kwoty należności ogółem",
                    settlement.deductions(), "Suma odliczeń", settlement.deductionsSum());
            document.add(section);
        }

        BigDecimal depositLines = KsefInvoiceReader.depositGross(invoice.lines());
        BigDecimal depositSettled = settlement.depositChange();
        boolean deposit = depositLines.signum() != 0 || depositSettled.signum() != 0;
        List<String[]> rows = new ArrayList<>();
        if (deposit && invoice.total() != null) {
            rows.add(new String[] {"Kwota faktury bez kaucji",
                    KsefInvoiceReader.money(invoice.total().subtract(depositLines)) + " " + currency});
            if (depositLines.signum() != 0) {
                rows.add(new String[] {"Kaucja w pozycjach faktury", KsefInvoiceReader.money(depositLines) + " " + currency});
            }
            if (depositSettled.signum() != 0) {
                rows.add(new String[] {"Kaucja w rozliczeniu", KsefInvoiceReader.money(depositSettled) + " " + currency});
            }
            rows.add(new String[] {"Kwota faktury z kaucją",
                    KsefInvoiceReader.money(invoice.total().add(depositSettled)) + " " + currency});
        }
        BigDecimal finalAmount = settlement.toSettle() != null ? settlement.toSettle() : settlement.toPay();
        String finalLabel = settlement.toSettle() != null ? "Kwota do rozliczenia" : "Kwota do zapłaty";
        if (rows.isEmpty() && finalAmount == null) {
            return;
        }
        PdfPTable summary = new PdfPTable(new float[] {60, 40});
        summary.setWidthPercentage(62);
        summary.setHorizontalAlignment(Element.ALIGN_RIGHT);
        summary.setSpacingBefore(10);
        summary.setKeepTogether(true);
        for (String[] row : rows) {
            boolean strong = row[0].startsWith("Kwota");
            PdfPCell label = cell(new Phrase(row[0], font(strong ? bold : regular, 9, strong ? INK : MUTED)));
            label.setPadding(3);
            label.setBorder(Rectangle.BOTTOM);
            label.setBorderColor(RULE);
            summary.addCell(label);
            PdfPCell value = cell(new Phrase(row[1], font(strong ? bold : regular, 9, INK)));
            value.setPadding(3);
            value.setBorder(Rectangle.BOTTOM);
            value.setBorderColor(RULE);
            value.setHorizontalAlignment(Element.ALIGN_RIGHT);
            summary.addCell(value);
        }
        if (finalAmount != null) {
            Phrase phrase = new Phrase();
            phrase.add(new Phrase(finalLabel + ": ", font(bold, 11, INK)));
            phrase.add(new Phrase(KsefInvoiceReader.money(finalAmount) + " " + currency, font(bold, 16, INK)));
            PdfPCell cell = cell(phrase);
            cell.setColspan(2);
            cell.setBorder(Rectangle.TOP);
            cell.setBorderWidthTop(1.2f);
            cell.setBorderColor(INK);
            cell.setPaddingTop(6);
            cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
            summary.addCell(cell);
        }
        document.add(summary);
    }

    /** Tabela obciążeń albo odliczeń w sekcji rozliczeń: nagłówek, powód i kwota, na dole suma. */
    private void settlementTable(PdfPTable section, String title, String reasonHeader, String amountHeader,
            List<KsefInvoiceReader.SettlementItem> items, String sumLabel, BigDecimal sum) {
        if (items.isEmpty() && sum == null) {
            return;
        }
        PdfPTable table = new PdfPTable(new float[] {70, 30});
        table.setWidthPercentage(100);
        PdfPCell heading = new PdfPCell(new Phrase(title, font(bold, 8, INK)));
        heading.setColspan(2);
        heading.setHorizontalAlignment(Element.ALIGN_CENTER);
        heading.setBackgroundColor(BAND);
        heading.setBorderColor(RULE);
        heading.setPadding(4);
        table.addCell(heading);
        for (String header : List.of(reasonHeader, amountHeader)) {
            PdfPCell cell = new PdfPCell(new Phrase(header, font(bold, 7, MUTED)));
            cell.setHorizontalAlignment(header.equals(reasonHeader) ? Element.ALIGN_CENTER : Element.ALIGN_RIGHT);
            cell.setBorderColor(RULE);
            cell.setPadding(4);
            table.addCell(cell);
        }
        for (KsefInvoiceReader.SettlementItem item : items) {
            settlementRow(table, Objects.toString(item.reason(), "–"), item.amount(), false);
        }
        if (sum != null) {
            settlementRow(table, sumLabel, sum, true);
        }
        PdfPCell holder = new PdfPCell(table);
        holder.setBorder(Rectangle.NO_BORDER);
        holder.setPadding(0);
        holder.setPaddingBottom(8);
        section.addCell(holder);
    }

    private void settlementRow(PdfPTable table, String label, BigDecimal amount, boolean sum) {
        PdfPCell reason = new PdfPCell(new Phrase(label, font(sum ? bold : regular, 8.5f, INK)));
        reason.setHorizontalAlignment(sum ? Element.ALIGN_CENTER : Element.ALIGN_LEFT);
        reason.setBorderColor(RULE);
        reason.setPadding(4);
        table.addCell(reason);
        PdfPCell value = new PdfPCell(new Phrase(amount != null ? KsefInvoiceReader.money(amount) : "–",
                font(sum ? bold : regular, 8.5f, INK)));
        value.setHorizontalAlignment(Element.ALIGN_RIGHT);
        value.setBorderColor(RULE);
        value.setPadding(4);
        table.addCell(value);
    }

    /** Numery WZ faktury: element WZ i opisy z „WZ” w kluczu, bez opisów przypisanych do pozycji. */
    private static List<Entry> deliveryNotes(List<Entry> additional) {
        return additional.stream()
                .filter(entry -> entry.label() != null && entry.value() != null
                        && DELIVERY_NOTES.matcher(entry.label()).find()
                        && !LINE_NOTE.matcher(entry.label()).matches())
                .toList();
    }

    /**
     * Numery WZ na całą szerokość stałą czcionką 9 pt; gdy się nie mieszczą, przechodzą do kolejnych wierszy. Wiersz łamie
     * się tylko między numerami, nigdy w środku numeru (np. na „-” albo spacji).
     */
    private void writeDeliveryNotes(Document document, List<Entry> deliveryNotes) throws DocumentException {
        if (deliveryNotes.isEmpty()) {
            return;
        }
        PdfPTable table = sectionTable("Dokumenty WZ", new float[] {1}, 0);
        Font font = font(regular, 9, INK);
        String notes = deliveryNotes.stream().map(entry -> entry.value().strip()).collect(Collectors.joining(", "));
        Phrase text = new Phrase(12, new Chunk(notes, font).setSplitCharacter(AFTER_COMMA));
        PdfPCell cell = cell(text);
        cell.setPaddingTop(2);
        cell.setPaddingBottom(3);
        table.addCell(cell);
        document.add(table);
    }

    /** Numer wiersza bez zer wiodących: opis ma "000001", pozycja "1". */
    private static String lineKey(String number) {
        return number.trim().replaceFirst("^0+(?=.)", "");
    }

    /** Rodzaj i numer faktury po lewej, kod QR weryfikacji z numerem KSeF po prawej. */
    private void writeHeader(Document document, PdfContentByte canvas, Invoice invoice, String ksefNumber, String qr)
            throws DocumentException {
        PdfPTable header = new PdfPTable(new float[] {64, 36});
        header.setWidthPercentage(100);

        Phrase title = new Phrase();
        title.add(new Phrase("Faktura z KSeF" + (invoice.formCode() != null ? " · " + invoice.formCode() : "")
                + "\n", font(regular, 8, MUTED)));
        title.add(new Phrase(invoice.kind() + "\n", font(bold, 18, INK)));
        title.add(new Phrase("Nr " + Objects.toString(invoice.number(), "–"), font(bold, 12, INK)));
        PdfPCell titleCell = cell(title);
        titleCell.setLeading(0, 1.45f);
        PdfPTable leftTable = new PdfPTable(1);
        leftTable.addCell(titleCell);
        PdfPTable totals = headerTotals(invoice);
        if (totals != null) {
            PdfPCell totalsCell = new PdfPCell(totals);
            totalsCell.setBorder(Rectangle.NO_BORDER);
            totalsCell.setPadding(0);
            totalsCell.setPaddingTop(10);
            totalsCell.setPaddingRight(24);
            leftTable.addCell(totalsCell);
        }
        PdfPCell left = new PdfPCell(leftTable);
        left.setBorder(Rectangle.NO_BORDER);
        left.setPadding(0);
        left.setVerticalAlignment(Element.ALIGN_TOP);
        header.addCell(left);

        PdfPTable right = new PdfPTable(1);
        if (qr != null) {
            PdfPCell code = new PdfPCell(qr(canvas, qr, 78), false);
            code.setBorder(Rectangle.NO_BORDER);
            code.setHorizontalAlignment(Element.ALIGN_RIGHT);
            code.setPaddingBottom(3);
            right.addCell(code);
        }
        Phrase number = new Phrase();
        number.add(new Phrase("Numer KSeF\n", font(regular, 7, MUTED)));
        number.add(new Phrase(ksefNumber, font(bold, 7.5f, INK)));
        if (qr != null) {
            number.add(new Phrase("\nZeskanuj kod, aby sprawdzić fakturę w KSeF", font(regular, 6.5f, MUTED)));
        }
        PdfPCell numberCell = cell(number);
        numberCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        numberCell.setLeading(0, 1.3f);
        right.addCell(numberCell);
        PdfPCell rightCell = new PdfPCell(right);
        rightCell.setBorder(Rectangle.NO_BORDER);
        rightCell.setPadding(0);
        header.addCell(rightCell);
        document.add(header);
    }

    /** Wartości faktury w nagłówku: netto i VAT z podsumowania stawek, brutto = kwota należności (bez niej netto + VAT). */
    private PdfPTable headerTotals(Invoice invoice) {
        BigDecimal net = null;
        BigDecimal vat = null;
        for (TaxRow row : invoice.taxes()) {
            net = (net != null ? net : BigDecimal.ZERO).add(row.net());
            if (row.vat() != null) {
                vat = (vat != null ? vat : BigDecimal.ZERO).add(row.vat());
            }
        }
        BigDecimal gross = invoice.total() != null ? invoice.total()
                : net != null ? net.add(vat != null ? vat : BigDecimal.ZERO) : null;
        if (net == null && gross == null) {
            return null;
        }
        String currency = currency(invoice);
        PdfPTable table = new PdfPTable(new float[] {1, 0.05f, 1, 0.05f, 1.15f});
        table.setWidthPercentage(100);
        table.addCell(headerAmount("Netto", net, currency, false));
        table.addCell(cell(new Phrase("")));
        table.addCell(headerAmount("VAT", vat, currency, false));
        table.addCell(cell(new Phrase("")));
        table.addCell(headerAmount("Brutto", gross, currency, true));
        return table;
    }

    /** Kafelek kwoty w nagłówku: podpis nad kwotą, brutto większe i na ciemniejszym tle. */
    private PdfPCell headerAmount(String label, BigDecimal value, String currency, boolean main) {
        Phrase phrase = new Phrase();
        phrase.add(new Phrase(label + "\n", font(regular, 7, MUTED)));
        phrase.add(new Phrase(value != null ? KsefInvoiceReader.money(value) : "–", font(bold, main ? 13 : 11, INK)));
        if (value != null) {
            phrase.add(new Phrase(" " + currency, font(regular, 7.5f, MUTED)));
        }
        PdfPCell cell = cell(phrase);
        cell.setBackgroundColor(BAND);
        cell.setBorder(main ? Rectangle.LEFT : Rectangle.NO_BORDER);
        cell.setBorderColor(INK);
        cell.setBorderWidthLeft(main ? 2 : 0);
        cell.setPadding(6);
        cell.setPaddingTop(4);
        cell.setLeading(0, 1.3f);
        cell.setVerticalAlignment(Element.ALIGN_BOTTOM);
        return cell;
    }

    private void writeDates(Document document, Invoice invoice, Instant acceptedAt) throws DocumentException {
        String saleLabel = "Data dostawy / wykonania";
        String sale = KsefInvoiceReader.formatDate(invoice.saleDate());
        if (sale == null && (invoice.periodFrom() != null || invoice.periodTo() != null)) {
            saleLabel = "Okres";
            sale = Objects.toString(KsefInvoiceReader.formatDate(invoice.periodFrom()), "…") + " – "
                    + Objects.toString(KsefInvoiceReader.formatDate(invoice.periodTo()), "…");
        }
        PdfPTable dates = new PdfPTable(4);
        dates.setWidthPercentage(100);
        dates.setSpacingBefore(14);
        dates.addCell(infoCell("Data wystawienia", KsefInvoiceReader.formatDate(invoice.issueDate()),
                invoice.issuePlace()));
        dates.addCell(infoCell(saleLabel, sale, null));
        dates.addCell(infoCell("Waluta", invoice.currency(), null));
        dates.addCell(infoCell("Przyjęta w KSeF",
                acceptedAt != null ? DATE_TIME.format(acceptedAt.atZone(STORE_ZONE)) : null, null));
        document.add(dates);
    }

    private PdfPCell infoCell(String label, String value, String note) {
        Phrase phrase = new Phrase();
        phrase.add(new Phrase(label + "\n", font(regular, 7, MUTED)));
        phrase.add(new Phrase(value != null ? value : "–", font(bold, 9, INK)));
        if (note != null) {
            phrase.add(new Phrase("\n" + note, font(regular, 7.5f, INK)));
        }
        PdfPCell cell = cell(phrase);
        cell.setBackgroundColor(BAND);
        cell.setPadding(7);
        cell.setPaddingTop(5);
        cell.setLeading(0, 1.35f);
        return cell;
    }

    private void writeParties(Document document, Invoice invoice) throws DocumentException {
        List<Party> parties = new ArrayList<>();
        parties.add(invoice.seller());
        parties.add(invoice.buyer());
        parties.addAll(invoice.otherParties());
        PdfPTable table = new PdfPTable(2);
        table.setWidthPercentage(100);
        table.setSpacingBefore(14);
        for (Party party : parties) {
            table.addCell(partyCell(party));
        }
        if (parties.size() % 2 == 1) {
            table.addCell(cell(new Phrase(" ")));
        }
        document.add(table);
    }

    private PdfPCell partyCell(Party party) {
        Phrase phrase = new Phrase();
        if (party == null) {
            phrase.add(new Phrase("–", font(regular, 9, MUTED)));
        } else {
            phrase.add(new Phrase(party.role().toUpperCase(POLISH) + "\n", font(bold, 7, MUTED)));
            phrase.add(new Phrase(Objects.toString(party.name(), "–") + "\n", font(bold, 10, INK)));
            for (String identifier : party.identifiers()) {
                phrase.add(new Phrase(identifier + "\n", font(bold, 8.5f, INK)));
            }
            for (String line : party.address()) {
                phrase.add(new Phrase(line + "\n", font(regular, 8.5f, INK)));
            }
            for (String detail : party.details()) {
                phrase.add(new Phrase(detail + "\n", font(regular, 7.5f, MUTED)));
            }
        }
        PdfPCell cell = cell(phrase);
        cell.setBorder(Rectangle.TOP);
        cell.setBorderColor(RULE);
        cell.setPaddingTop(6);
        cell.setPaddingRight(14);
        cell.setPaddingBottom(10);
        cell.setLeading(0, 1.35f);
        return cell;
    }

    /** Kolumny tylko dla danych, które faktura ma (np. cena brutto przy fakturze liczonej od brutto). */
    private PdfPTable linesTable(String title, List<Line> lines) {
        List<Column> columns = new ArrayList<>();
        columns.add(new Column("Lp.", 4, Element.ALIGN_CENTER, Line::number));
        columns.add(null);
        columns.add(new Column("Ilość", 9, Element.ALIGN_RIGHT, KsefInvoicePdf::quantity));
        if (lines.stream().anyMatch(line -> line.unitNet() != null)) {
            columns.add(new Column("Cena jedn. netto", 10, Element.ALIGN_RIGHT, line -> unitPrice(line.unitNet())));
        }
        if (lines.stream().anyMatch(line -> line.unitGross() != null)) {
            columns.add(new Column("Cena jedn. brutto", 10, Element.ALIGN_RIGHT,
                    line -> unitPrice(line.unitGross())));
        }
        if (lines.stream().anyMatch(line -> line.discount() != null)) {
            columns.add(new Column("Rabat", 8, Element.ALIGN_RIGHT,
                    line -> KsefInvoiceReader.money(line.discount())));
        }
        columns.add(new Column("VAT", 7, Element.ALIGN_CENTER, Line::rate));
        if (lines.stream().anyMatch(line -> line.net() != null)) {
            columns.add(new Column("Wartość netto", 11, Element.ALIGN_RIGHT,
                    line -> KsefInvoiceReader.money(line.net())));
        }
        if (lines.stream().anyMatch(line -> line.vat() != null)) {
            columns.add(new Column("Kwota VAT", 10, Element.ALIGN_RIGHT, line -> KsefInvoiceReader.money(line.vat())));
        }
        if (lines.stream().anyMatch(line -> line.gross() != null)) {
            columns.add(new Column("Wartość brutto", 11, Element.ALIGN_RIGHT,
                    line -> KsefInvoiceReader.money(line.gross())));
        }
        float fixed = (float) columns.stream().filter(Objects::nonNull).mapToDouble(Column::width).sum();
        // Nazwa dostaje to, co zostało - przy kilku kolumnach kwot ma najmniej 30%.
        columns.set(1, new Column("Nazwa towaru lub usługi", Math.max(100 - fixed, 30), Element.ALIGN_LEFT, null));

        float[] widths = new float[columns.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = columns.get(i).width();
        }
        PdfPTable table = sectionTable(title, widths, 1);
        for (Column column : columns) {
            PdfPCell cell = new PdfPCell(new Phrase(column.label(), font(bold, 7, MUTED)));
            cell.setBackgroundColor(BAND);
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPadding(4);
            cell.setHorizontalAlignment(column.alignment());
            cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            table.addCell(cell);
        }
        for (Line line : lines) {
            Color color = line.beforeCorrection() ? MUTED : INK;
            for (Column column : columns) {
                Phrase phrase;
                if (column.value() == null) {
                    phrase = new Phrase();
                    if (line.beforeCorrection()) {
                        phrase.add(new Phrase("Przed korektą\n", font(bold, 6.5f, MUTED)));
                    }
                    phrase.add(new Phrase(Objects.toString(line.name(), "–"), font(regular, 8, color)));
                    if (!line.details().isEmpty()) {
                        phrase.add(new Phrase("\n" + String.join(" · ", line.details()), font(regular, 6.5f, MUTED)));
                    }
                } else {
                    String value = column.value().apply(line);
                    phrase = new Phrase(value != null ? value : "", font(column.label().equals("Wartość brutto")
                            ? bold : regular, 8, color));
                }
                PdfPCell cell = new PdfPCell(phrase);
                cell.setBorder(Rectangle.BOTTOM);
                cell.setBorderColor(RULE);
                cell.setPadding(4);
                cell.setPaddingBottom(5);
                cell.setLeading(0, 1.25f);
                cell.setHorizontalAlignment(column.alignment());
                table.addCell(cell);
            }
        }
        if (lines.stream().anyMatch(Line::grossComputed)) {
            textRow(table, "Ceny i wartości brutto pozycji wyliczone z netto i stawki VAT - faktura podaje tylko netto.",
                    font(regular, 6.5f, MUTED));
        }
        return table;
    }

    private record Column(String label, float width, int alignment, Function<Line, String> value) {
    }

    /** Podsumowanie według stawek (prawa strona) i kwota należności. */
    private void writeTotals(Document document, Invoice invoice) throws DocumentException {
        String currency = currency(invoice);
        if (!invoice.taxes().isEmpty()) {
            boolean pln = invoice.taxes().stream().anyMatch(row -> row.vatPln() != null);
            PdfPTable table = new PdfPTable(pln ? new float[] {30, 18, 16, 16, 20} : new float[] {34, 22, 20, 24});
            table.setWidthPercentage(pln ? 72 : 62);
            table.setHorizontalAlignment(Element.ALIGN_RIGHT);
            table.setSpacingBefore(12);
            table.setKeepTogether(true);
            List<String> headers = new ArrayList<>(List.of("Stawka", "Netto", "VAT"));
            if (pln) {
                headers.add("VAT w PLN");
            }
            headers.add("Brutto");
            for (String label : headers) {
                PdfPCell cell = new PdfPCell(new Phrase(label, font(bold, 7, MUTED)));
                cell.setBackgroundColor(BAND);
                cell.setBorder(Rectangle.NO_BORDER);
                cell.setPadding(4);
                cell.setHorizontalAlignment(label.equals("Stawka") ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT);
                table.addCell(cell);
            }
            BigDecimal net = BigDecimal.ZERO;
            BigDecimal vat = BigDecimal.ZERO;
            for (TaxRow row : invoice.taxes()) {
                BigDecimal rowVat = row.vat() != null ? row.vat() : BigDecimal.ZERO;
                net = net.add(row.net());
                vat = vat.add(rowVat);
                List<String> values = new ArrayList<>(List.of(row.rate(), KsefInvoiceReader.money(row.net()),
                        row.vat() != null ? KsefInvoiceReader.money(row.vat()) : "–"));
                if (pln) {
                    values.add(row.vatPln() != null ? KsefInvoiceReader.money(row.vatPln()) : "–");
                }
                values.add(KsefInvoiceReader.money(row.net().add(rowVat)));
                totalsRow(table, values, false);
            }
            if (invoice.taxes().size() > 1) {
                List<String> values = new ArrayList<>(List.of("Razem", KsefInvoiceReader.money(net),
                        KsefInvoiceReader.money(vat)));
                if (pln) {
                    values.add("");
                }
                values.add(KsefInvoiceReader.money(net.add(vat)));
                totalsRow(table, values, true);
            }
            document.add(table);
        }
        if (invoice.total() != null) {
            PdfPTable total = new PdfPTable(1);
            total.setWidthPercentage(62);
            total.setHorizontalAlignment(Element.ALIGN_RIGHT);
            total.setSpacingBefore(8);
            total.setKeepTogether(true);
            Phrase phrase = new Phrase();
            phrase.add(new Phrase((invoice.correction() ? "Kwota korekty należności" : "Kwota należności ogółem")
                    + "\n", font(regular, 8, MUTED)));
            phrase.add(new Phrase(KsefInvoiceReader.money(invoice.total()) + " " + currency, font(bold, 16, INK)));
            PdfPCell cell = cell(phrase);
            cell.setBorder(Rectangle.TOP);
            cell.setBorderWidthTop(1.2f);
            cell.setBorderColor(INK);
            cell.setPaddingTop(6);
            cell.setLeading(0, 1.35f);
            cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
            total.addCell(cell);
            document.add(total);
        }
    }

    private void totalsRow(PdfPTable table, List<String> values, boolean emphasized) {
        for (int i = 0; i < values.size(); i++) {
            PdfPCell cell = new PdfPCell(new Phrase(values.get(i), font(emphasized ? bold : regular, 8, INK)));
            cell.setBorder(emphasized ? Rectangle.TOP : Rectangle.BOTTOM);
            cell.setBorderColor(emphasized ? MUTED : RULE);
            cell.setPadding(4);
            cell.setHorizontalAlignment(i == 0 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT);
            table.addCell(cell);
        }
    }

    /** Blok załącznika; jego tabele są wierszami sekcji, żeby tytuł nie odrywał się od treści. */
    private void writeBlock(Document document, Block block) throws DocumentException {
        PdfPTable section = sectionTable("Załącznik" + (block.title() != null ? " · " + block.title() : ""),
                ENTRY_WIDTHS, 0);
        addEntries(section, block.meta());
        for (String paragraph : block.paragraphs()) {
            textRow(section, paragraph, font(regular, 8, INK));
        }
        for (Table table : block.tables()) {
            if (table.description() != null) {
                textRow(section, table.description(), font(bold, 8.5f, INK));
            }
            addEntries(section, table.meta());
            int columns = Math.max(table.header().size(), table.rows().stream().mapToInt(List::size).max().orElse(0));
            if (columns == 0) {
                continue;
            }
            PdfPTable grid = new PdfPTable(columns);
            grid.setWidthPercentage(100);
            grid.setHeaderRows(table.header().isEmpty() ? 0 : 1);
            if (!table.header().isEmpty()) {
                gridRow(grid, table.header(), columns, font(bold, 7, MUTED), BAND);
            }
            for (List<String> row : table.rows()) {
                gridRow(grid, row, columns, font(regular, 7.5f, INK), null);
            }
            if (!table.sum().isEmpty()) {
                gridRow(grid, table.sum(), columns, font(bold, 7.5f, INK), null);
            }
            PdfPCell cell = new PdfPCell(grid);
            cell.setColspan(ENTRY_WIDTHS.length);
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPadding(0);
            cell.setPaddingTop(4);
            cell.setPaddingBottom(6);
            section.addCell(cell);
        }
        if (section.size() == section.getHeaderRows()) {
            textRow(section, " ", font(regular, 8, INK));
        }
        document.add(section);
    }

    private static void gridRow(PdfPTable grid, List<String> values, int columns, Font font, Color background) {
        for (int i = 0; i < columns; i++) {
            String value = i < values.size() ? values.get(i) : null;
            PdfPCell cell = new PdfPCell(new Phrase(value != null ? value : "", font));
            cell.setBorder(Rectangle.BOTTOM);
            cell.setBorderColor(RULE);
            cell.setPadding(3);
            if (background != null) {
                cell.setBackgroundColor(background);
                cell.setBorder(Rectangle.NO_BORDER);
            }
            grid.addCell(cell);
        }
    }

    /** Skąd jest wydruk: oryginałem faktury jest XML w KSeF. */
    private void writeSource(Document document, Invoice invoice, String ksefNumber) throws DocumentException {
        StringBuilder text = new StringBuilder("Wizualizacja faktury pobranej z KSeF. Oryginałem jest plik XML"
                + " faktury o numerze KSeF " + ksefNumber + ".");
        if (invoice.createdAt() != null || invoice.system() != null) {
            text.append(" Faktura utworzona");
            if (invoice.createdAt() != null) {
                text.append(" ").append(DATE_TIME.format(invoice.createdAt().atZoneSameInstant(STORE_ZONE)));
            }
            if (invoice.system() != null) {
                text.append(" w systemie ").append(invoice.system());
            }
            text.append(".");
        }
        Paragraph paragraph = new Paragraph(text.toString(), font(regular, 7, MUTED));
        paragraph.setSpacingBefore(18);
        paragraph.setLeading(0, 1.35f);
        document.add(paragraph);
    }

    private void entries(Document document, String title, List<Entry> entries) throws DocumentException {
        if (!entries.isEmpty()) {
            PdfPTable table = sectionTable(title, ENTRY_WIDTHS, 0);
            addEntries(table, entries);
            document.add(table);
        }
    }

    /**
     * Tabela sekcji z tytułem (i odstępem pod nim) w wierszach nagłówka: tytuł nie zostaje sam na dole strony,
     * a gdy sekcja przechodzi na następną stronę, powtarza się tam razem z {@code extraHeaderRows} (np. kolumnami).
     */
    private PdfPTable sectionTable(String title, float[] widths, int extraHeaderRows) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setSpacingBefore(14);
        table.setHeaderRows(2 + extraHeaderRows);
        table.setSplitLate(true);
        PdfPCell heading = cell(new Phrase(title, font(bold, 10, INK)));
        heading.setColspan(widths.length);
        heading.setBorder(Rectangle.BOTTOM);
        heading.setBorderColor(RULE);
        heading.setPaddingBottom(5);
        table.addCell(heading);
        PdfPCell gap = cell(new Phrase(" ", font(regular, 3, INK)));
        gap.setColspan(widths.length);
        table.addCell(gap);
        return table;
    }

    private static void textRow(PdfPTable table, String text, Font font) {
        PdfPCell cell = cell(new Phrase(text, font));
        cell.setColspan(table.getNumberOfColumns());
        cell.setPaddingTop(2);
        cell.setPaddingBottom(3);
        cell.setLeading(0, 1.35f);
        table.addCell(cell);
    }

    private void addEntries(PdfPTable table, List<Entry> entries) {
        for (Entry entry : entries) {
            PdfPCell label = cell(new Phrase(Objects.toString(entry.label(), ""), font(regular, 8, MUTED)));
            label.setPadding(2.5f);
            label.setPaddingLeft(0);
            table.addCell(label);
            PdfPCell value = cell(new Phrase(Objects.toString(entry.value(), "–"), font(regular, 8.5f, INK)));
            value.setPadding(2.5f);
            value.setLeading(0, 1.3f);
            table.addCell(value);
        }
    }

    private static String currency(Invoice invoice) {
        return invoice.currency() != null ? invoice.currency() : "PLN";
    }

    private static String quantity(Line line) {
        if (line.quantity() == null) {
            return line.unit();
        }
        String quantity = new DecimalFormat("#,##0.######", DecimalFormatSymbols.getInstance(POLISH))
                .format(line.quantity());
        return line.unit() != null ? quantity + " " + line.unit() : quantity;
    }

    /** Cena jednostkowa: co najmniej dwa miejsca, a dalsze tylko wtedy, gdy są w pliku. */
    private static String unitPrice(BigDecimal price) {
        return price != null
                ? new DecimalFormat("#,##0.00######", DecimalFormatSymbols.getInstance(POLISH)).format(price) : null;
    }

    /** Kod QR jako wektor: ciągi modułów w wierszu łączone w jeden prostokąt, żeby nie było szczelin. */
    private static Image qr(PdfContentByte canvas, String content, float size) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, Map.of(
                    EncodeHintType.MARGIN, 0, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
            int modules = matrix.getWidth();
            PdfTemplate template = canvas.createTemplate(modules, modules);
            template.setColorFill(INK);
            for (int y = 0; y < modules; y++) {
                int x = 0;
                while (x < modules) {
                    if (!matrix.get(x, y)) {
                        x++;
                        continue;
                    }
                    int start = x;
                    while (x < modules && matrix.get(x, y)) {
                        x++;
                    }
                    template.rectangle(start, modules - 1 - y, x - start, 1);
                }
            }
            template.fill();
            Image image = Image.getInstance(template);
            image.scaleAbsolute(size, size);
            return image;
        } catch (WriterException | BadElementException e) {
            throw new IllegalStateException("Nie udało się utworzyć kodu QR", e);
        }
    }

    private static PdfPCell cell(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(0);
        return cell;
    }

    private static Font font(BaseFont base, float size, Color color) {
        return new Font(base, size, Font.NORMAL, color);
    }

    /** Stopka: faktura i numer KSeF po lewej, "Strona X z Y" po prawej (liczba stron dopisywana na końcu). */
    private static final class PageFooter extends PdfPageEventHelper {

        private static final float TOTAL_WIDTH = 24;

        private final Font font;
        private final String text;
        private PdfTemplate total;
        private int pages;

        PageFooter(Font font, String text) {
            this.font = font;
            this.text = text;
        }

        @Override
        public void onOpenDocument(PdfWriter writer, Document document) {
            total = writer.getDirectContent().createTemplate(TOTAL_WIDTH, 12);
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            pages = writer.getPageNumber();
            PdfContentByte canvas = writer.getDirectContent();
            float y = document.bottom() - 24;
            ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, new Phrase(text, font), document.left(), y, 0);
            float right = document.right() - TOTAL_WIDTH;
            ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, new Phrase("Strona " + pages + " z", font),
                    right, y, 0);
            canvas.addTemplate(total, right + 3, y - 3);
        }

        @Override
        public void onCloseDocument(PdfWriter writer, Document document) {
            ColumnText.showTextAligned(total, Element.ALIGN_LEFT, new Phrase(String.valueOf(pages), font), 0, 3, 0);
        }
    }
}
