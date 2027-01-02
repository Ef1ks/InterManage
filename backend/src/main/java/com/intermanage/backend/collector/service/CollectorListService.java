package com.intermanage.backend.collector.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.component.CollectorCatalogFile;
import com.intermanage.backend.collector.component.CollectorListPdf;
import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.collector.dto.CollectorListResponse;
import com.intermanage.backend.collector.entity.CollectorList;
import com.intermanage.backend.collector.entity.CollectorListLine;
import com.intermanage.backend.collector.entity.CollectorListOutput;
import com.intermanage.backend.collector.entity.CollectorListProtocol;
import com.intermanage.backend.collector.entity.StoreCollector;
import com.intermanage.backend.collector.mapper.CollectorListMapper;
import com.intermanage.backend.collector.repository.CollectorListLineRepository;
import com.intermanage.backend.collector.repository.CollectorListProtocolRepository;
import com.intermanage.backend.collector.repository.CollectorListRepository;
import com.intermanage.backend.collector.repository.StoreCollectorRepository;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.ProtocolRequest;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Listy zeskanowane na kolektorach: przyjęcie listy z podstawki, podgląd z cenami z kartoteki, protokół (PROTO1-PROTO6
 * tym samym plikiem co z wprowadzania danych), Excel i wydruk. Kilka list można złożyć w jeden protokół.
 */
@Service
public class CollectorListService {

    static final int LIST_LIMIT = 100;
    /** Najwięcej list w archiwum na raz (najnowsze). */
    static final int ARCHIVE_LIMIT = 500;
    /**
     * Po tylu godzinach od przyjęcia lista (z protokołem i bez) znika z bieżących do archiwum, skąd da się ją dalej
     * otworzyć i użyć.
     */
    public static final Duration ARCHIVE_AFTER = Duration.ofHours(24);
    private static final int MAX_LINES = 5000;
    private static final int FIELDS = 8;
    private static final DateTimeFormatter STARTED = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999");
    private static final String COLLECTOR_LOGIN = "kolektor";

    private final CollectorListRepository lists;
    private final CollectorListLineRepository lines;
    private final CollectorListProtocolRepository protocols;
    private final StoreCollectorRepository collectors;
    private final ProductRepository products;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final DataEntryProtocolService protocolFiles;
    private final CollectorListMapper mapper;
    private final CollectorListPdf pdf;
    private final XlsxWriter xlsx;
    private final LiveEvents live;
    private final StoreFileQueueService fileQueue;

    public CollectorListService(CollectorListRepository lists, CollectorListLineRepository lines,
            CollectorListProtocolRepository protocols, StoreCollectorRepository collectors, ProductRepository products,
            StoreRepository stores, AppUserRepository users, DataEntryProtocolService protocolFiles,
            CollectorListMapper mapper, CollectorListPdf pdf, XlsxWriter xlsx, LiveEvents live,
            StoreFileQueueService fileQueue) {
        this.lists = lists;
        this.lines = lines;
        this.protocols = protocols;
        this.collectors = collectors;
        this.products = products;
        this.stores = stores;
        this.users = users;
        this.protocolFiles = protocolFiles;
        this.mapper = mapper;
        this.pdf = pdf;
        this.xlsx = xlsx;
        this.live = live;
        this.fileQueue = fileQueue;
    }

    /**
     * Lista z kolektora: wiersz na linię, pola oddzielone tabulatorem (ITM8, zeskanowany kod, główny EAN, nazwa, marka,
     * wpisana ilość, ilość w jednostce głównego kodu, numer). Ta sama lista drugi raz (urwane potwierdzenie) jest pomijana.
     * Zwraca, czy lista jest nowa; wiadomość o niej wysyła {@link #announce}, gdy wiadomo, co z niej powstało.
     */
    @Transactional
    public boolean receive(CollectorContext context, UUID id, String started, String name, String text) {
        CollectorList existing = lists.findById(id).orElse(null);
        if (existing != null) {
            if (!existing.getCollector().getId().equals(context.collectorId())) {
                throw ApiException.conflict("Ta lista jest już z innego kolektora");
            }
            return false;
        }
        List<CollectorListLine> parsed = parse(id, text);
        StoreCollector collector = collectors.findById(context.collectorId())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono kolektora"));
        String listName = listName(name);
        lists.saveAndFlush(new CollectorList(id, collector, started(started), listName, parsed.size()));
        lines.saveAll(parsed);
        return true;
    }

    /**
     * Co kolektor zamówił razem z listą: {@code error} = nie powstało i dlaczego, {@code macro} = „ok” albo powód, dla
     * którego makro nie ruszyło ({@code null} = bez makra), {@code inventory} = trwająca inwentura.
     */
    public record Ordered(CollectorListOutput output, String error, String macro, String inventory) {
    }

    /** Powiadomienie o liście z kolektora; {@code ordered} puste = sama lista, czeka na wybór w Danych z kolektorów. */
    @Transactional(readOnly = true)
    public void announce(CollectorContext context, UUID listId, Ordered ordered) {
        CollectorList list = collectorList(context, listId);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("action", "received");
        fields.put("id", listId.toString());
        fields.put("collector", list.getCollector().getName());
        fields.put("name", list.getName() == null ? "" : list.getName());
        fields.put("lines", list.getLineCount());
        if (ordered != null) {
            fields.put("output", ordered.output().name());
            fields.put("label", ordered.output().label());
            fields.put("error", ordered.error());
            fields.put("macro", ordered.macro());
            fields.put("inventory", ordered.inventory());
        }
        live.publish(context.storeId(), "collector-lists", fields);
    }

    /** Login w nazwie plików zamówionych z kolektora (kolektor nie ma logowania osoby). */
    public static String collectorLogin() {
        return COLLECTOR_LOGIN;
    }

    /** Lista wysłana przez ten kolektor (zamówienie protokołu, zamówienia albo inwentaryzacji przy wysyłce). */
    @Transactional(readOnly = true)
    public CollectorList collectorList(CollectorContext context, UUID listId) {
        return lists.findById(listId)
                .filter(found -> found.getCollector().getId().equals(context.collectorId()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono listy z kolektora"));
    }

    /** Plik tego rodzaju już powstał z listy (i nie cofnięto oznaczenia): powtórzona wysyłka nie robi drugiego. */
    @Transactional(readOnly = true)
    public boolean hasOutput(UUID listId, CollectorListOutput output) {
        return protocols.findByLists(List.of(listId)).stream()
                .anyMatch(done -> done.getKind() == output && done.getUndoneAt() == null);
    }

    /** Plik złożony z listy kolektora do kolejki plików sklepu (folder protokołów, zapisze go agent). */
    public void queueFile(UUID storeId, String fileName, byte[] content) {
        fileQueue.add(storeId, DefaultFolders.PROTO, "Protokół", null, null, fileName, content, null);
    }

    /**
     * Protokół zamówiony na kolektorze razem z wysyłką listy („Wyślij i zrób…”, protokół): plik PROTO idzie do kolejki
     * plików sklepu (zapisze go agent w folderze protokołów, jak cenówki promocji z kolektora), a lista dostaje
     * oznaczenie protokołu bez osoby, więc w Danych z kolektorów jest w historii jak zapisany ze strony. Powtórzona
     * wysyłka (urwane potwierdzenie) nie robi drugiego pliku. Zwraca nazwę zapisanego pliku albo {@code null}, gdy
     * plik już był.
     */
    @Transactional
    public String protocolFromCollector(CollectorContext context, UUID listId, ProtocolKind kind) {
        CollectorList list = collectorList(context, listId);
        CollectorListOutput output = CollectorListOutput.of(kind);
        if (hasOutput(listId, output)) {
            return null;
        }
        DataEntryProtocolService.ProtocolFile file = protocol(list.getStoreId(), kind, List.of(listId),
                COLLECTOR_LOGIN);
        queueFile(list.getStoreId(), file.fileName(), file.content());
        markSaved(list.getStoreId(), output, List.of(listId), file.fileName(), null);
        published(context, listId, output);
        return file.fileName();
    }

    /** Rodzaj protokołu z kolektora: numer pliku PROTO (1-6); pusty = bez protokołu. */
    public static ProtocolKind protocolKind(String number) {
        if (number == null || number.isBlank()) {
            return null;
        }
        for (ProtocolKind kind : ProtocolKind.values()) {
            if (String.valueOf(kind.number()).equals(number.strip())) {
                return kind;
            }
        }
        throw ApiException.badRequest("Nieznany rodzaj pliku z kolektora: " + cut(number, 10));
    }

    /** Wiadomość na żywo: Dane z kolektorów odświeżają oznaczenia list. */
    public void published(CollectorContext context, UUID listId, CollectorListOutput output) {
        live.publish(context.storeId(), "collector-lists", Map.of("action", "output", "id", listId.toString(),
                "kind", output.name()));
    }

    /** Nazwa z kolektora: bez znaków sterujących, do 60 znaków; pusta = bez nazwy (kolektor sprzed 1.11.0). */
    static String listName(String name) {
        if (name == null) {
            return null;
        }
        String clean = name.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (clean.isEmpty()) {
            return null;
        }
        return clean.length() > 60 ? clean.substring(0, 60).strip() : clean;
    }

    @Transactional(readOnly = true)
    public List<CollectorListResponse> list(UUID storeId) {
        return list(storeId, false);
    }

    /** Bieżące listy (ostatnie 24 godziny) albo ({@code archived}) archiwum, czyli starsze. */
    @Transactional(readOnly = true)
    public List<CollectorListResponse> list(UUID storeId, boolean archived) {
        Instant border = Instant.now().minus(ARCHIVE_AFTER);
        return responses(archived ? lists.findArchived(storeId, border, Limit.of(ARCHIVE_LIMIT))
                : lists.findLatest(storeId, border, Limit.of(LIST_LIMIT)));
    }

    @Transactional(readOnly = true)
    public long countWaiting(UUID storeId) {
        return lists.countWaiting(storeId, Instant.now().minus(ARCHIVE_AFTER));
    }

    @Transactional(readOnly = true)
    public CollectorListDetails details(UUID storeId, Collection<UUID> ids) {
        List<CollectorList> found = find(storeId, ids);
        Map<String, List<CollectorListLine>> byArticle = lines.findByLists(found.stream().map(CollectorList::getId).toList())
                .stream().collect(Collectors.groupingBy(CollectorListLine::getItm8, LinkedHashMap::new,
                        Collectors.toList()));
        Map<String, Product> catalog = products.findByStoreIdAndItm8In(storeId, byArticle.keySet()).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity()));
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        List<CollectorListDetails.Row> rows = new ArrayList<>();
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal purchase = BigDecimal.ZERO;
        BigDecimal sale = BigDecimal.ZERO;
        for (List<CollectorListLine> scanned : byArticle.values()) {
            CollectorListDetails.Row row = row(scanned, catalog.get(scanned.getFirst().getItm8()), today);
            rows.add(row);
            quantity = quantity.add(row.quantity());
            if (row.purchaseValue() != null) {
                purchase = purchase.add(row.purchaseValue());
            }
            if (row.saleValue() != null) {
                sale = sale.add(row.saleValue());
            }
        }
        return new CollectorListDetails(responses(found), rows, quantity, purchase.setScale(2, RoundingMode.HALF_UP), sale);
    }

    /** Pozycja spoza listy kolektora (historia inwentaryzacji i zamówień, zwrot do dostawcy). */
    public record Item(String itm8, String ean, String name, String brand, BigDecimal quantity) {
    }

    /** Podgląd jak listy: ceny i marża z kartoteki z chwili odczytu, bez list i rozbicia skanów. */
    @Transactional(readOnly = true)
    public CollectorListDetails detailsOfItems(UUID storeId, List<Item> items) {
        Map<String, Product> catalog = products.findByStoreIdAndItm8In(storeId, items.stream().map(Item::itm8)
                .filter(itm8 -> itm8 != null && !itm8.isBlank()).distinct().toList()).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        List<CollectorListDetails.Row> rows = new ArrayList<>();
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal purchase = BigDecimal.ZERO;
        BigDecimal sale = BigDecimal.ZERO;
        for (Item item : items) {
            Product product = item.itm8() == null ? null : catalog.get(item.itm8());
            BigDecimal amount = item.quantity().stripTrailingZeros();
            BigDecimal purchasePrice = product == null ? null : product.getPurchasePrice();
            BigDecimal salePrice = product == null ? null : salePrice(product, today);
            Integer vat = product == null ? null : vat(product.getVatCode());
            CollectorListDetails.Row row = new CollectorListDetails.Row(item.itm8() == null ? "" : item.itm8(),
                    item.ean(), product == null ? item.name() : product.getName(),
                    product == null ? item.brand() : product.getBrand(), purchasePrice,
                    purchasePrice == null ? null : purchasePrice.multiply(amount).setScale(2, RoundingMode.HALF_UP),
                    salePrice, salePrice == null ? null : salePrice.multiply(amount).setScale(2, RoundingMode.HALF_UP),
                    purchasePrice == null || salePrice == null || salePrice.signum() <= 0 || vat == null ? null
                            : Margin.percent(salePrice, BigDecimal.valueOf(vat), purchasePrice, 2),
                    amount, List.of(), product != null);
            rows.add(row);
            quantity = quantity.add(amount);
            if (row.purchaseValue() != null) {
                purchase = purchase.add(row.purchaseValue());
            }
            if (row.saleValue() != null) {
                sale = sale.add(row.saleValue());
            }
        }
        return new CollectorListDetails(List.of(), rows, quantity, purchase.setScale(2, RoundingMode.HALF_UP), sale);
    }

    /** Excel podglądu (listy, historia, zwrot): te same kolumny co lista z kolektora. */
    public byte[] xlsxOf(String sheet, CollectorListDetails details) {
        return xlsxOf(sheet, List.of(), details);
    }

    /** Z opisem nad tabelą: tytuł, data sporządzenia, stan (wiersze {@code label: wartość}). */
    public byte[] xlsxOf(String sheet, List<XlsxWriter.Row> intro, CollectorListDetails details) {
        List<XlsxWriter.Row> rows = new ArrayList<>();
        for (CollectorListDetails.Row row : details.rows()) {
            rows.add(XlsxWriter.Row.of(itm8(row.itm8()), row.ean(), row.name(), row.brand(), money(row.purchasePrice()),
                    money(row.purchaseValue()), money(row.salePrice()), money(row.saleValue()), row.marginPercent(),
                    row.quantity()));
        }
        rows.add(XlsxWriter.Row.of(XlsxWriter.Cell.bold("Razem"), null, null, null, null,
                XlsxWriter.Cell.boldMoney(details.totalPurchaseValue()), null,
                XlsxWriter.Cell.boldMoney(details.totalSaleValue()), null, XlsxWriter.Cell.bold(details.totalQuantity())));
        return xlsx.writeRows(sheet, intro, List.of(new XlsxWriter.Column("ITM8", 12), new XlsxWriter.Column("EAN", 16),
                new XlsxWriter.Column("Nazwa", 38), new XlsxWriter.Column("Marka", 18),
                new XlsxWriter.Column("Cena zakupu netto", 18),
                new XlsxWriter.Column("Wartość zakupu netto", 18), new XlsxWriter.Column("Cena sprzedaży szt.", 18),
                new XlsxWriter.Column("Wartość sprzedaży", 18), new XlsxWriter.Column("Marża %", 10),
                new XlsxWriter.Column("Ilość", 10)), rows);
    }

    /** Wydruk podglądu z własnym tytułem i miejscami na podpis. */
    @Transactional(readOnly = true)
    public byte[] pdfOf(UUID storeId, String title, String subtitle, String note, CollectorListDetails details,
            String printedBy, List<String> signatures, Collection<CollectorListPdf.Column> columns) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        return pdf.pdf(title, subtitle, note, store.getNumber(), details, printedBy, signatures,
                CollectorListPdf.columns(columns));
    }

    /** Plik protokołu; zapisanie go na dysku potwierdza {@link #markSaved}. */
    @Transactional(readOnly = true)
    public DataEntryProtocolService.ProtocolFile protocol(UUID storeId, ProtocolKind kind, Collection<UUID> ids,
            String username) {
        List<ProtocolRequest.Line> articles = details(storeId, ids).rows().stream()
                .filter(row -> row.quantity().signum() != 0)
                .map(row -> new ProtocolRequest.Line(row.ean(), row.quantity()))
                .toList();
        return protocolFiles.generate(storeId, kind, new ProtocolRequest(articles), username);
    }

    @Transactional
    public List<CollectorListResponse> markSaved(UUID storeId, CollectorListOutput kind, Collection<UUID> ids,
            String fileName,
            UUID actorId) {
        if (fileName == null || fileName.isBlank()) {
            throw ApiException.badRequest("Brak nazwy pliku protokołu");
        }
        for (CollectorList list : find(storeId, ids)) {
            // Bez osoby: plik zamówiony z kolektora (w historii „z kolektora”).
            protocols.save(new CollectorListProtocol(list.getId(), kind, fileName,
                    actorId == null ? null : users.getReferenceById(actorId)));
        }
        protocols.flush();
        return list(storeId);
    }

    /** Cofnięcie oznaczenia (np. plik trafił w złe miejsce): lista znów czeka na protokół. */
    @Transactional
    public List<CollectorListResponse> undoProtocol(UUID storeId, UUID listId, UUID protocolId, UUID actorId) {
        find(storeId, List.of(listId));
        CollectorListProtocol done = protocols.findById(protocolId)
                .filter(found -> found.getListId().equals(listId) && found.getUndoneAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono protokołu"));
        if (done.getKind() == CollectorListOutput.INVENTORY && lists.countInventories(listId) > 0) {
            throw ApiException.conflict("Z tej listy jest już inwentaryzacja, a drugi raz policzyłaby towar podwójnie. "
                    + "Czekającą da się usunąć w Kolektory, Inwentaryzacje.");
        }
        done.undo(users.getReferenceById(actorId));
        protocols.flush();
        return list(storeId);
    }

    @Transactional
    public List<CollectorListResponse> remove(UUID storeId, UUID listId, UUID actorId) {
        find(storeId, List.of(listId)).getFirst().markDeleted(users.getReferenceById(actorId));
        lists.flush();
        return list(storeId);
    }

    @Transactional
    public List<CollectorListResponse> restore(UUID storeId, UUID listId) {
        lists.findById(listId)
                .filter(found -> found.getStoreId().equals(storeId) && found.getDeletedAt() != null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono listy"))
                .restore();
        lists.flush();
        return list(storeId);
    }

    @Transactional(readOnly = true)
    public byte[] pdf(UUID storeId, Collection<UUID> ids, String printedBy,
            Collection<CollectorListPdf.Column> columns) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        return pdf.pdf(store.getNumber(), details(storeId, ids), printedBy, CollectorListPdf.columns(columns));
    }

    @Transactional(readOnly = true)
    public byte[] xlsx(UUID storeId, Collection<UUID> ids) {
        return xlsxOf("Kolektor", details(storeId, ids));
    }

    private CollectorListDetails.Row row(List<CollectorListLine> scanned, Product product, LocalDate today) {
        CollectorListLine first = scanned.getFirst();
        BigDecimal quantity = scanned.stream().map(CollectorListLine::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add)
                .stripTrailingZeros();
        String ean = product != null && CollectorCatalogFile.number(product.getEan()) > 0 ? product.getEan() : first.getEan();
        BigDecimal purchase = product == null ? null : product.getPurchasePrice();
        BigDecimal sale = product == null ? null : salePrice(product, today);
        Integer vat = product == null ? null : vat(product.getVatCode());
        boolean plain = scanned.size() == 1
                && CollectorCatalogFile.number(first.getScannedCode()) == CollectorCatalogFile.number(ean)
                && first.getEnteredQuantity().compareTo(first.getQuantity()) == 0;
        List<CollectorListDetails.Scan> scans = plain ? List.of() : scanned.stream()
                .map(line -> new CollectorListDetails.Scan(line.getScannedCode(),
                        line.getEnteredQuantity().stripTrailingZeros(), line.getQuantity().stripTrailingZeros()))
                .toList();
        return new CollectorListDetails.Row(first.getItm8(), ean, product == null ? first.getName() : product.getName(),
                product == null ? first.getBrand() : product.getBrand(), purchase,
                purchase == null ? null : purchase.multiply(quantity).setScale(2, RoundingMode.HALF_UP), sale,
                sale == null ? null : sale.multiply(quantity).setScale(2, RoundingMode.HALF_UP),
                purchase == null || sale == null || sale.signum() <= 0 || vat == null ? null
                        : Margin.percent(sale, BigDecimal.valueOf(vat), purchase, 2),
                quantity, scans, product != null);
    }

    /** Cena na kasie: trwająca promocja z kasy, a bez niej cena z kartoteki. */
    private static BigDecimal salePrice(Product product, LocalDate today) {
        boolean promotion = product.getPromoPrice() != null && product.getPromoTo() != null
                && !product.getPromoTo().isBefore(today)
                && (product.getPromoFrom() == null || !product.getPromoFrom().isAfter(today));
        return promotion ? product.getPromoPrice() : product.getSalePrice();
    }

    /** Stawka VAT z kodu kartoteki (pozostałe kody, np. kaucje, bez stawki). */
    private static Integer vat(Short code) {
        return code == null ? null : switch (code) {
            case 1 -> 23;
            case 2 -> 8;
            case 6 -> 5;
            default -> null;
        };
    }

    private List<CollectorList> find(UUID storeId, Collection<UUID> ids) {
        List<CollectorList> found = lists.findActive(storeId, ids);
        if (ids.isEmpty() || found.size() != ids.stream().distinct().count()) {
            throw ApiException.notFound("Nie znaleziono listy z kolektora");
        }
        return found;
    }

    private List<CollectorListResponse> responses(List<CollectorList> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<CollectorListProtocol>> saved = protocols
                .findByLists(found.stream().map(CollectorList::getId).toList()).stream()
                .collect(Collectors.groupingBy(CollectorListProtocol::getListId));
        return found.stream().map(list -> mapper.toResponse(list, saved.getOrDefault(list.getId(), List.of()))).toList();
    }

    private static List<CollectorListLine> parse(UUID id, String text) {
        List<CollectorListLine> result = new ArrayList<>();
        for (String row : (text == null ? "" : text).split("\n")) {
            if (row.isBlank()) {
                continue;
            }
            String[] fields = row.replace("\r", "").split("\t", -1);
            if (fields.length < FIELDS || result.size() >= MAX_LINES) {
                throw ApiException.badRequest("Lista z kolektora jest uszkodzona");
            }
            if (!fields[0].matches("\\d{1,13}") || !fields[1].matches("\\d{1,20}") || !fields[2].matches("\\d{1,14}")) {
                throw ApiException.badRequest("Zły kod na liście z kolektora: " + cut(fields[1], 20));
            }
            result.add(new CollectorListLine(id, result.size() + 1, fields[0], fields[1], fields[2], cut(fields[3], 100),
                    cut(fields[4], 100), quantity(fields[5]), quantity(fields[6])));
        }
        if (result.isEmpty()) {
            throw ApiException.badRequest("Lista z kolektora jest pusta");
        }
        return result;
    }

    private static BigDecimal quantity(String value) {
        // Ujemna: kolektor dosyła zmiany listy wysłanej wcześniej, także zmniejszone ilości.
        if (!value.matches("-?\\d{1,9}(\\.\\d{1,3})?")) {
            throw ApiException.badRequest("Zła ilość na liście z kolektora: " + cut(value, 20));
        }
        BigDecimal quantity = new BigDecimal(value);
        if (quantity.abs().compareTo(MAX_QUANTITY) > 0) {
            throw ApiException.badRequest("Za duża ilość na liście z kolektora: " + value);
        }
        return quantity;
    }

    private static LocalDateTime started(String value) {
        try {
            return value == null ? null : LocalDateTime.parse(value, STARTED);
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    private static Object money(BigDecimal value) {
        return value == null ? null : XlsxWriter.Cell.money(value);
    }

    private static String itm8(String value) {
        return value.replaceFirst("^0+", "");
    }

    private static String cut(String value, int max) {
        String text = value.strip();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
