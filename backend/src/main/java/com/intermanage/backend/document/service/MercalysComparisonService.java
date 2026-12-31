package com.intermanage.backend.document.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.ChunkedUploads;
import com.intermanage.backend.common.component.XlsxBook;
import com.intermanage.backend.common.component.XlsxWriter.Cell;
import com.intermanage.backend.common.component.XlsxWriter.Column;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.document.component.DocumentReportParser;
import com.intermanage.backend.document.dto.DocumentLineRow;
import com.intermanage.backend.document.dto.ParsedDocumentReport;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentKsefInvoice;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentKsefInvoiceRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Raport zgodności z Mercalys: każda linia wgranych raportów Wejścia/Wyjścia obok tej samej linii w aplikacji, kilka
 * sklepów w jednym Excelu. Punktem odniesienia jest plik, a nie baza, więc wynik nie porównuje bazy z nią samą.
 * Linia jest „taka sama”, „tylko w aplikacji” (Mercalys jej nie podaje, np. po usunięciu artykułu) albo „do
 * sprawdzenia” (inne liczby albo brak w aplikacji). Przy przyjęciach z różnicą rozstrzyga faktura z KSeF.
 * Cena sprzedaży „aktualna” nie jest porównywana, bo raport podaje cenę z dnia wydruku.
 */
@Service
public class MercalysComparisonService {

    private static final Logger log = LoggerFactory.getLogger(MercalysComparisonService.class);

    static final String SAME = "Taka sama";
    static final String MORE = "Tylko w aplikacji";
    static final String CHECK = "Do sprawdzenia";

    /** Tyle linii z plików mieści się w jednym porównaniu (czas odpowiedzi serwera). */
    private static final int MAX_LINES = 400_000;
    private static final int BATCH = 200;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final List<Column> LINE_COLUMNS = List.of(new Column("Wynik", 18), new Column("Uwagi", 34),
            new Column("Typ", 24), new Column("Nr dokumentu", 18), new Column("Data", 12),
            new Column("Nr dok. dostawcy", 22), new Column("Dostawca", 34), new Column("Linia", 8),
            new Column("ITM8", 16), new Column("EAN", 16), new Column("Artykuł", 36),
            new Column("Mercalys: ilość", 14), new Column("Aplikacja: ilość", 14),
            new Column("Mercalys: cena zakupu", 14), new Column("Aplikacja: cena zakupu", 14),
            new Column("Mercalys: zakup netto", 16), new Column("Aplikacja: zakup netto", 16),
            new Column("Mercalys: sprzedaż brutto", 16), new Column("Aplikacja: sprzedaż brutto", 16),
            new Column("Mercalys: sprzedaż netto", 16), new Column("Aplikacja: sprzedaż netto", 16),
            new Column("Mercalys: marża zł", 14), new Column("Aplikacja: marża zł", 14));

    private final DocumentReportParser parser;
    private final DocumentRepository documents;
    private final DocumentKsefInvoiceRepository ksefInvoices;
    private final StoreRepository stores;
    private final ChunkedUploads uploads;
    private final TransactionTemplate reading;

    public MercalysComparisonService(DocumentReportParser parser, DocumentRepository documents,
            DocumentKsefInvoiceRepository ksefInvoices, StoreRepository stores, ChunkedUploads uploads,
            PlatformTransactionManager transactions) {
        this.parser = parser;
        this.documents = documents;
        this.ksefInvoices = ksefInvoices;
        this.stores = stores;
        this.uploads = uploads;
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    public DocumentService.ExportFile compare(UUID storeId, List<UUID> uploadIds, AppUserPrincipal principal) {
        List<ChunkedUploads.UploadedFile> files = new ArrayList<>();
        try (XlsxBook book = new XlsxBook()) {
            String owner = ChunkedUploads.owner(storeId, principal.getId());
            uploadIds.stream().distinct().forEach(id -> files.add(uploads.take(owner, id)));
            Comparison result = new Comparison(book);
            for (ChunkedUploads.UploadedFile file : files) {
                result.add(file.getOriginalFilename(), parse(file), principal);
            }
            result.finish();
            String numbers = result.byStore.keySet().stream().collect(Collectors.joining("-"));
            log.info("Porównanie dokumentów z Mercalys: sklepy {}, pliki {}, linie {}", numbers, files.size(),
                    result.lines);
            return new DocumentService.ExportFile("zgodnosc-z-mercalys-" + numbers + ".xlsx", XLSX, book.finish());
        } finally {
            files.forEach(ChunkedUploads.UploadedFile::close);
        }
    }

    private ParsedDocumentReport parse(ChunkedUploads.UploadedFile file) {
        Path temp = null;
        try {
            temp = Files.createTempFile("mercalys-comparison-", ".xlsx");
            file.transferTo(temp);
            return parser.parse(temp);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(file.getOriginalFilename() + ": " + e.getMessage())
                    .withProperty("rowErrors", e.errors())
                    .withProperty("rowErrorCount", e.errorCount());
        } catch (IOException e) {
            log.warn("Nie udało się odczytać pliku do porównania", e);
            throw ApiException.badRequest(file.getOriginalFilename() + ": nie udało się odczytać pliku.");
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("Nie udało się usunąć pliku tymczasowego {}", temp, e);
                }
            }
        }
    }

    /** Liczby jednego typu dokumentów (albo całego sklepu) po obu stronach. */
    private static final class Totals {
        private int reportDocuments;
        private int appDocuments;
        private int reportLines;
        private int appLines;
        private BigDecimal reportPurchase = BigDecimal.ZERO;
        private BigDecimal appPurchase = BigDecimal.ZERO;
        private int same;
        private int more;
        private int check;
        /** Dokumenty z inną datą albo innym numerem dokumentu dostawcy (bez poprawek ręcznych). */
        private int headers;

        private void add(Totals other) {
            reportDocuments += other.reportDocuments;
            appDocuments += other.appDocuments;
            reportLines += other.reportLines;
            appLines += other.appLines;
            reportPurchase = reportPurchase.add(other.reportPurchase);
            appPurchase = appPurchase.add(other.appPurchase);
            same += other.same;
            more += other.more;
            check += other.check;
            headers += other.headers;
        }

        private String verdict() {
            if (check > 0 || headers > 0) {
                return "Do sprawdzenia";
            }
            return more > 0 ? "Zgodny, aplikacja ma więcej" : "Taki sam";
        }
    }

    private record Period(LocalDate from, LocalDate to, LocalDateTime generatedAt) {

        private boolean covers(LocalDate day) {
            return !day.isBefore(from) && !day.isAfter(to);
        }
    }

    private static final class StoreResult {
        private final Store store;
        private final XlsxBook.Sheet sheet;
        private final Map<DocumentType, Totals> types = new TreeMap<>();
        private final List<Period> periods = new ArrayList<>();
        /** Dokument (typ i numer) → skrót linii z pierwszego pliku, w którym był; w następnych plikach go pomijamy. */
        private final Map<String, Integer> seen = new HashMap<>();
        private final Map<String, Integer> skippedTypes = new TreeMap<>();
        private int repeated;
        private int repeatedDifferent;
        private int newer;
        private int closerApp;
        private int closerReport;

        private StoreResult(Store store, XlsxBook.Sheet sheet) {
            this.store = store;
            this.sheet = sheet;
        }

        private Totals totals(DocumentType type) {
            return types.computeIfAbsent(type, key -> new Totals());
        }
    }

    private final class Comparison {

        private final XlsxBook book;
        private final XlsxBook.Sheet summary;
        private final XlsxBook.Sheet differentDocuments;
        private final XlsxBook.Sheet differences;
        private final Map<String, StoreResult> byStore = new LinkedHashMap<>();
        private final List<Object[]> fileRows = new ArrayList<>();
        private int lines;

        private Comparison(XlsxBook book) {
            this.book = book;
            summary = book.sheet("Zestawienie", List.of(new Column("Sklep", 12), new Column("Dokumenty", 28),
                    new Column("Wynik", 30), new Column("Mercalys: dokumenty", 14),
                    new Column("Aplikacja: dokumenty", 14), new Column("Mercalys: linie", 14),
                    new Column("Aplikacja: linie", 14), new Column("Mercalys: zakup netto", 18),
                    new Column("Aplikacja: zakup netto", 18), new Column("Różnica zakupu", 16),
                    new Column("Linie takie same", 14), new Column("Linie tylko w aplikacji", 14),
                    new Column("Linie do sprawdzenia", 14)));
            differentDocuments = book.sheet("Dokumenty z różnicami", List.of(new Column("Sklep", 10),
                    new Column("Typ", 24), new Column("Nr dokumentu", 18), new Column("Data", 12),
                    new Column("Nr dok. dostawcy", 22), new Column("Dostawca", 34),
                    new Column("Mercalys: zakup netto", 18), new Column("Aplikacja: zakup netto", 18),
                    new Column("Różnica", 14), new Column("Linie tylko w aplikacji", 14),
                    new Column("Linie do sprawdzenia", 14), new Column("Faktura KSeF netto", 18),
                    new Column("Bliżej faktury", 18), new Column("Uwagi", 40)));
            List<Column> withStore = new ArrayList<>(List.of(new Column("Sklep", 10)));
            withStore.addAll(LINE_COLUMNS);
            differences = book.sheet("Linie z różnicami", withStore);
        }

        private void add(String fileName, ParsedDocumentReport report, AppUserPrincipal principal) {
            if (report.storeNumber() == null) {
                throw ApiException.badRequest(fileName + ": nie widać numeru sklepu w nagłówku raportu.");
            }
            lines += report.lines().size();
            if (lines > MAX_LINES) {
                throw ApiException.badRequest("Wybrane pliki mają razem ponad 400 tysięcy linii. "
                        + "Porównaj krótszy okres albo mniej sklepów naraz.");
            }
            Store store = accessibleStore(fileName, report.storeNumber(), principal);
            StoreResult result = byStore.computeIfAbsent(store.getNumber(),
                    number -> new StoreResult(store, book.sheet(number, LINE_COLUMNS)));
            if (report.periodFrom() != null && report.periodTo() != null) {
                result.periods.add(new Period(report.periodFrom(), report.periodTo(), report.generatedAt()));
            }
            report.skippedLinesByType().forEach((type, count) -> result.skippedTypes.merge(type, count, Integer::sum));
            fileRows.add(new Object[] {result.store.getNumber(), fileName,
                    report.periodFrom() == null ? "bez okresu" : DAY.format(report.periodFrom()) + " – "
                            + DAY.format(report.periodTo()),
                    report.generatedAt() == null ? null : "wygenerowany " + DAY_TIME.format(report.generatedAt()),
                    null, number(report.totalLines())});

            Map<DocumentType, Map<String, List<DocumentLineRow>>> byType = report.lines().stream()
                    .collect(Collectors.groupingBy(DocumentLineRow::type, TreeMap::new,
                            Collectors.groupingBy(DocumentLineRow::documentNumber, LinkedHashMap::new, Collectors.toList())));
            byType.forEach((type, byNumber) -> {
                byNumber.entrySet().removeIf(entry -> {
                    // Raporty nachodzą na siebie: ten sam dokument z drugiego pliku nie liczy się podwójnie.
                    int content = entry.getValue().hashCode();
                    Integer previous = result.seen.putIfAbsent(type + "/" + entry.getKey(), content);
                    if (previous == null) {
                        return false;
                    }
                    if (previous != content) {
                        result.repeatedDifferent++;
                    }
                    result.repeated++;
                    return true;
                });
                for (List<String> numbers : batches(new ArrayList<>(byNumber.keySet()))) {
                    reading.executeWithoutResult(status -> compareBatch(result, type, numbers, byNumber));
                }
            });
        }

        private void compareBatch(StoreResult result, DocumentType type, List<String> numbers,
                Map<String, List<DocumentLineRow>> report) {
            Map<String, Document> inApp = documents.findWithLines(result.store.getId(), type, numbers).stream()
                    .collect(Collectors.toMap(Document::getNumber, Function.identity()));
            List<DocumentDifference> different = new ArrayList<>();
            for (String number : numbers) {
                DocumentDifference difference = compareDocument(result, type, report.get(number), inApp.get(number));
                if (difference != null) {
                    different.add(difference);
                }
            }
            writeDifferentDocuments(result, different);
        }

        /** Zapisuje linie dokumentu; {@code null}, gdy wszystkie są takie same i nagłówek też. */
        private DocumentDifference compareDocument(StoreResult result, DocumentType type, List<DocumentLineRow> report,
                Document document) {
            Totals totals = result.totals(type);
            totals.reportDocuments++;
            totals.reportLines += report.size();
            BigDecimal reportPurchase = sum(report, DocumentLineRow::purchaseValue);
            totals.reportPurchase = totals.reportPurchase.add(reportPurchase);
            int moreBefore = totals.more;
            int checkBefore = totals.check;
            BigDecimal appPurchase = BigDecimal.ZERO;
            DocumentLineRow header = report.getFirst();

            Map<DocumentLineRow, DocumentLine> pairs = new IdentityHashMap<>();
            List<DocumentLine> left = new ArrayList<>();
            if (document != null) {
                totals.appDocuments++;
                totals.appLines += document.getLines().size();
                appPurchase = sum(document.getLines(), DocumentLine::getPurchaseValue);
                totals.appPurchase = totals.appPurchase.add(appPurchase);
                left = pair(report, document.getLines(), pairs);
            }
            for (DocumentLineRow line : report) {
                DocumentLine app = pairs.get(line);
                String notes = document == null ? "brak dokumentu w aplikacji" : app == null ? "brak linii w aplikacji"
                        : differentFigures(line, app);
                boolean same = notes.isEmpty();
                if (same) {
                    totals.same++;
                    if (app.getLineNumber() != line.lineNumber()) {
                        notes = "w aplikacji linia " + app.getLineNumber();
                    }
                } else {
                    totals.check++;
                }
                write(result, same ? SAME : CHECK, cells(same ? SAME : CHECK, notes, type, line, app));
            }
            for (DocumentLine app : left) {
                totals.more++;
                write(result, MORE, cells(MORE, "nie ma w raporcie z Mercalys", document, app));
            }
            String notes = document == null ? "brak dokumentu w aplikacji" : headerNotes(header, document);
            if (document != null && (!header.documentDate().equals(document.getDocumentDate())
                    || (document.getSupplierDocumentNumberEditedAt() == null && !Objects.equals(
                            header.supplierDocumentNumber(), document.getSupplierDocumentNumber())))) {
                totals.headers++;
            }
            if (totals.more == moreBefore && totals.check == checkBefore && notes.isEmpty()) {
                return null;
            }
            return new DocumentDifference(type, header.documentNumber(), header.documentDate(),
                    header.supplierDocumentNumber(), header.supplierName(), document, reportPurchase, appPurchase,
                    totals.more - moreBefore, totals.check - checkBefore, notes);
        }

        /** Dokumenty z okresów plików, których w plikach nie ma; te z nowszych raportów tylko liczy. */
        private void addMissingInReport(StoreResult result) {
            if (result.periods.isEmpty()) {
                return;
            }
            LocalDate from = result.periods.stream().map(Period::from).min(LocalDate::compareTo).orElseThrow();
            LocalDate to = result.periods.stream().map(Period::to).max(LocalDate::compareTo).orElseThrow();
            List<UUID> missing = reading.execute(status -> {
                List<UUID> ids = new ArrayList<>();
                for (Document document : documents.findAllBetween(result.store.getId(), from.atStartOfDay(),
                        to.plusDays(1).atStartOfDay())) {
                    LocalDate day = document.getDocumentDate().toLocalDate();
                    List<Period> covering = result.periods.stream().filter(period -> period.covers(day)).toList();
                    if (covering.isEmpty() || result.seen.containsKey(document.getType() + "/" + document.getNumber())) {
                        continue;
                    }
                    if (covering.stream().allMatch(period -> isNewer(document, period))) {
                        result.newer++;
                    } else {
                        ids.add(document.getId());
                    }
                }
                return ids;
            });
            for (List<UUID> ids : batches(missing)) {
                reading.executeWithoutResult(status -> {
                    List<DocumentDifference> different = new ArrayList<>();
                    for (Document document : documents.findWithLines(result.store.getId(), ids)) {
                        Totals totals = result.totals(document.getType());
                        BigDecimal purchase = sum(document.getLines(), DocumentLine::getPurchaseValue);
                        totals.appDocuments++;
                        totals.appLines += document.getLines().size();
                        totals.appPurchase = totals.appPurchase.add(purchase);
                        totals.more += document.getLines().size();
                        for (DocumentLine line : document.getLines()) {
                            write(result, MORE, cells(MORE, "nie ma dokumentu w raporcie z Mercalys", document, line));
                        }
                        different.add(new DocumentDifference(document.getType(), document.getNumber(),
                                document.getDocumentDate(), document.getSupplierDocumentNumber(),
                                document.getSupplierName(), document, BigDecimal.ZERO, purchase,
                                document.getLines().size(), 0, "nie ma dokumentu w raporcie z Mercalys"));
                    }
                    writeDifferentDocuments(result, different);
                });
            }
        }

        private void writeDifferentDocuments(StoreResult result, List<DocumentDifference> different) {
            Map<UUID, BigDecimal> invoices = invoiceAmounts(result.store.getId(), different);
            for (DocumentDifference item : different) {
                BigDecimal invoice = item.document() == null ? null : invoices.get(item.document().getId());
                String closer = closer(item, invoice);
                if ("aplikacja".equals(closer)) {
                    result.closerApp++;
                } else if ("Mercalys".equals(closer)) {
                    result.closerReport++;
                }
                differentDocuments.row(result.store.getNumber(), item.type().singular(), item.number(),
                        DAY.format(item.date()), item.supplierDocument(), item.supplier(),
                        Cell.money(item.reportPurchase()), Cell.money(item.appPurchase()),
                        Cell.money(item.appPurchase().subtract(item.reportPurchase())), number(item.more()),
                        number(item.check()), Cell.money(invoice), closer, item.notes());
            }
        }

        private void write(StoreResult result, String verdict, Object[] cells) {
            result.sheet.row(cells);
            if (!verdict.equals(SAME)) {
                Object[] withStore = new Object[cells.length + 1];
                withStore[0] = result.store.getNumber();
                System.arraycopy(cells, 0, withStore, 1, cells.length);
                differences.row(withStore);
            }
        }

        private void finish() {
            byStore.values().forEach(this::addMissingInReport);
            for (StoreResult result : byStore.values()) {
                Totals all = new Totals();
                result.types.values().forEach(all::add);
                summaryRow(result.store.getNumber(), "Razem", all, true);
                result.types.forEach((type, totals) -> summaryRow(result.store.getNumber(), type.label(), totals, false));
            }
            summary.row();
            summary.row(Cell.bold("Uwagi"));
            for (StoreResult result : byStore.values()) {
                String store = result.store.getNumber();
                summary.row(store, "Dokumenty z inną kwotą zakupu bliższe fakturze KSeF: aplikacja "
                        + result.closerApp + ", Mercalys " + result.closerReport);
                int headers = result.types.values().stream().mapToInt(totals -> totals.headers).sum();
                if (headers > 0) {
                    summary.row(store, "Dokumenty z inną datą albo numerem dokumentu dostawcy: " + headers);
                }
                if (result.repeated > 0) {
                    summary.row(store, "Dokumenty powtórzone w kilku plikach, policzone raz: " + result.repeated
                            + (result.repeatedDifferent > 0 ? ", w tym z inną treścią w drugim pliku: "
                                    + result.repeatedDifferent : ""));
                }
                if (result.newer > 0) {
                    summary.row(store, "Dokumenty wczytane z raportów nowszych niż pliki, nieporównane: " + result.newer);
                }
                if (!result.skippedTypes.isEmpty()) {
                    summary.row(store, "Linie typów, których aplikacja nie wczytuje: " + result.skippedTypes.entrySet()
                            .stream().map(entry -> entry.getKey() + " " + entry.getValue())
                            .collect(Collectors.joining(", ")));
                }
            }
            summary.row(null, "Porównane: ilość, cena i wartość zakupu, wartość sprzedaży brutto i netto, VAT i marża. "
                    + "Bez aktualnej ceny sprzedaży, bo raport podaje cenę z dnia wydruku.");
            summary.row(null, "Dokumenty oznaczone w aplikacji jako błędne są porównywane tylko, gdy są w pliku.");
            summary.row();
            summary.row(Cell.bold("Pliki z Mercalys"), Cell.bold("Nazwa"), Cell.bold("Okres"), null, null,
                    Cell.bold("Linie"));
            fileRows.forEach(row -> summary.row(row[0], row[1], row[2], row[3], row[4], row[5]));
        }

        private void summaryRow(String store, String name, Totals totals, boolean bold) {
            Function<Object, Object> text = value -> bold ? Cell.bold(value) : value;
            Function<BigDecimal, Object> money = value -> bold ? Cell.boldMoney(value) : Cell.money(value);
            summary.row(text.apply(store), text.apply(name), text.apply(totals.verdict()),
                    text.apply(number(totals.reportDocuments)), text.apply(number(totals.appDocuments)),
                    text.apply(number(totals.reportLines)), text.apply(number(totals.appLines)),
                    money.apply(totals.reportPurchase), money.apply(totals.appPurchase),
                    money.apply(totals.appPurchase.subtract(totals.reportPurchase)), text.apply(number(totals.same)),
                    text.apply(number(totals.more)), text.apply(number(totals.check)));
        }
    }

    /** Dokument z różnicą: kwoty po obu stronach i liczba linii; {@code document} jest pusty, gdy nie ma go u nas. */
    private record DocumentDifference(DocumentType type, String number, LocalDateTime date, String supplierDocument,
            String supplier, Document document, BigDecimal reportPurchase, BigDecimal appPurchase, int more, int check,
            String notes) {
    }

    private Store accessibleStore(String fileName, String number, AppUserPrincipal principal) {
        return stores.findActiveOrdered().stream().filter(store -> store.hasNumber(number))
                .filter(store -> principal.isOwner() || (stores.isAssigned(principal.getId(), store.getId())
                        && principal.forStore(store.getId()).has("DOCUMENTS:VIEW")))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest(fileName + ": to raport sklepu " + number
                        + ", do którego dokumentów nie masz dostępu."));
    }

    /**
     * Łączy linie raportu z liniami z aplikacji: najpierw po numerze i ITM8, potem po samym ITM8 (Mercalys potrafi
     * przenumerować linie), najchętniej z tymi samymi liczbami. Zwraca linie z aplikacji bez pary.
     */
    private static List<DocumentLine> pair(List<DocumentLineRow> report, Collection<DocumentLine> app,
            Map<DocumentLineRow, DocumentLine> pairs) {
        Map<String, DocumentLine> byKey = app.stream()
                .collect(Collectors.toMap(DocumentLine::lineKey, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        for (DocumentLineRow line : report) {
            DocumentLine match = byKey.remove(line.lineKey());
            if (match != null) {
                pairs.put(line, match);
            }
        }
        for (boolean exact : new boolean[] {true, false}) {
            for (DocumentLineRow line : report) {
                if (pairs.containsKey(line)) {
                    continue;
                }
                byKey.values().stream().filter(candidate -> candidate.getItm8().equals(line.itm8()))
                        .filter(candidate -> !exact || differentFigures(line, candidate).isEmpty())
                        .findFirst()
                        .ifPresent(match -> {
                            byKey.remove(match.lineKey());
                            pairs.put(line, match);
                        });
            }
        }
        return List.copyOf(byKey.values());
    }

    private static String differentFigures(DocumentLineRow report, DocumentLine app) {
        List<String> names = new ArrayList<>();
        check(names, "ilość", report.quantity(), app.getQuantity());
        check(names, "cena zakupu", report.purchasePrice(), app.getPurchasePrice());
        check(names, "zakup netto", report.purchaseValue(), app.getPurchaseValue());
        check(names, "sprzedaż brutto", report.saleValueGross(), app.getSaleValueGross());
        check(names, "sprzedaż netto", report.saleValueNet(), app.getSaleValueNet());
        check(names, "VAT", report.vatValue(), app.getVatValue());
        check(names, "marża", report.marginValue(), app.getMarginValue());
        return names.isEmpty() ? "" : "inne: " + String.join(", ", names);
    }

    private static void check(List<String> names, String name, BigDecimal report, BigDecimal app) {
        if (report == null ? app != null : app == null || report.compareTo(app) != 0) {
            names.add(name);
        }
    }

    private static String headerNotes(DocumentLineRow header, Document document) {
        List<String> notes = new ArrayList<>();
        if (!header.documentDate().equals(document.getDocumentDate())) {
            notes.add("data w aplikacji " + DAY.format(document.getDocumentDate()));
        }
        if (!Objects.equals(header.supplierDocumentNumber(), document.getSupplierDocumentNumber())) {
            notes.add("nr dok. dostawcy w aplikacji " + Objects.requireNonNullElse(
                    document.getSupplierDocumentNumber(), "pusty")
                    + (document.getSupplierDocumentNumberEditedAt() != null ? " (poprawiony ręcznie)" : ""));
        }
        return String.join("; ", notes);
    }

    private static Object[] cells(String verdict, String notes, DocumentType type, DocumentLineRow line, DocumentLine app) {
        return new Object[] {verdict, notes.isEmpty() ? null : notes, type.singular(), line.documentNumber(),
                DAY.format(line.documentDate()), line.supplierDocumentNumber(), line.supplierName(),
                number(line.lineNumber()), line.itm8(), line.ean(), line.name(),
                line.quantity(), app == null ? null : app.getQuantity(),
                line.purchasePrice(), app == null ? null : app.getPurchasePrice(),
                Cell.money(line.purchaseValue()), Cell.money(app == null ? null : app.getPurchaseValue()),
                Cell.money(line.saleValueGross()), Cell.money(app == null ? null : app.getSaleValueGross()),
                Cell.money(line.saleValueNet()), Cell.money(app == null ? null : app.getSaleValueNet()),
                Cell.money(line.marginValue()), Cell.money(app == null ? null : app.getMarginValue())};
    }

    private static Object[] cells(String verdict, String notes, Document document, DocumentLine app) {
        return new Object[] {verdict, notes, document.getType().singular(), document.getNumber(),
                DAY.format(document.getDocumentDate()), document.getSupplierDocumentNumber(), app.getSupplierName(),
                number(app.getLineNumber()), app.getItm8(), app.getEan(), app.getName(),
                null, app.getQuantity(), null, app.getPurchasePrice(), null, Cell.money(app.getPurchaseValue()),
                null, Cell.money(app.getSaleValueGross()), null, Cell.money(app.getSaleValueNet()),
                null, Cell.money(app.getMarginValue())};
    }

    /** Kwota faktury przypiętej tylko do tego przyjęcia; faktury na kilka przyjęć nie da się porównać z jednym. */
    private Map<UUID, BigDecimal> invoiceAmounts(UUID storeId, List<DocumentDifference> different) {
        List<UUID> ids = different.stream().filter(item -> item.document() != null && item.type() == DocumentType.PZ
                && item.reportPurchase().compareTo(item.appPurchase()) != 0).map(item -> item.document().getId()).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<DocumentKsefInvoice>> byDocument = ksefInvoices.findActiveByDocumentIds(ids).stream()
                .collect(Collectors.groupingBy(link -> link.getDocument().getId()));
        List<UUID> invoiceIds = byDocument.values().stream().flatMap(List::stream)
                .map(link -> link.getInvoice().getId()).distinct().toList();
        Map<UUID, Long> uses = invoiceIds.isEmpty() ? Map.of()
                : ksefInvoices.findActiveByInvoiceIds(storeId, invoiceIds).stream()
                        .collect(Collectors.groupingBy(link -> link.getInvoice().getId(), Collectors.counting()));
        Map<UUID, BigDecimal> result = new HashMap<>();
        byDocument.forEach((id, links) -> {
            if (links.stream().allMatch(link -> uses.getOrDefault(link.getInvoice().getId(), 0L) == 1
                    && link.getInvoice().getNetAmount() != null && "PLN".equals(link.getInvoice().getCurrency()))) {
                result.put(id, sum(links, link -> link.getInvoice().getNetAmount()));
            }
        });
        return result;
    }

    private static String closer(DocumentDifference item, BigDecimal invoice) {
        if (invoice == null) {
            return null;
        }
        int compared = item.appPurchase().subtract(invoice).abs().compareTo(item.reportPurchase().subtract(invoice).abs());
        return compared < 0 ? "aplikacja" : compared > 0 ? "Mercalys" : "tak samo";
    }

    private static boolean isNewer(Document document, Period period) {
        LocalDateTime first = document.firstReportGeneratedAt();
        return first != null && period.generatedAt() != null && first.isAfter(period.generatedAt());
    }

    private static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> value) {
        return items.stream().map(value).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal number(int value) {
        return BigDecimal.valueOf(value);
    }

    private static <T> List<List<T>> batches(List<T> items) {
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i += BATCH) {
            result.add(items.subList(i, Math.min(items.size(), i + BATCH)));
        }
        return result;
    }
}
