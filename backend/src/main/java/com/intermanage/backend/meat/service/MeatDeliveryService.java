package com.intermanage.backend.meat.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.dto.AiUsageSummary;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.DataEntryInvoice;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.meat.component.MeatScanReader;
import com.intermanage.backend.meat.component.MeatScanStore;
import com.intermanage.backend.meat.dto.MeatArticle;
import com.intermanage.backend.meat.dto.MeatDeliveryRequest;
import com.intermanage.backend.meat.dto.MeatEntryDraftRequest;
import com.intermanage.backend.meat.dto.MeatDeliveryResponse;
import com.intermanage.backend.meat.dto.MeatDeliverySummary;
import com.intermanage.backend.meat.dto.MeatScanResult;
import com.intermanage.backend.meat.dto.MeatSupplierNumberResponse;
import com.intermanage.backend.meat.entity.MeatDelivery;
import com.intermanage.backend.meat.entity.MeatDeliveryLine;
import com.intermanage.backend.meat.entity.MeatDeliveryScan;
import com.intermanage.backend.meat.entity.MeatProductLink;
import com.intermanage.backend.meat.entity.MeatSupplierMark;
import com.intermanage.backend.meat.entity.MeatSupplierMarkKind;
import com.intermanage.backend.meat.entity.MeatSupplierNumber;
import com.intermanage.backend.meat.mapper.MeatMapper;
import com.intermanage.backend.meat.repository.MeatCatalogRepository;
import com.intermanage.backend.meat.repository.MeatDeliveryRepository;
import com.intermanage.backend.meat.repository.MeatDeliveryScanRepository;
import com.intermanage.backend.meat.repository.MeatProductLinkRepository;
import com.intermanage.backend.meat.repository.MeatSupplierMarkRepository;
import com.intermanage.backend.meat.repository.MeatSupplierNumberRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Dokumenty WZ dostawców mięsa: odczyt skanu przez model (nic poza skanem nie zapisuje), zapis po sprawdzeniu przez
 * pracownika i nauka z każdego zapisu: znaki dostawcy (numer weterynaryjny, BDO, NIP) i przypisania pozycji z WZ do
 * artykułów, per dostawca. Zapamiętane mają pierwszeństwo przed propozycją modelu.
 */
@Service
public class MeatDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(MeatDeliveryService.class);
    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final int LIST_DAYS = 366;
    /** SCA PR (fakturuje) i odbiorca TRYTOMA: nigdy nie są dostawcą mięsa. */
    private static final Set<String> NOT_SUPPLIERS = Set.of("7821977018", "7812022538");
    private static final int[] NIP_WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};
    private static final DateTimeFormatter BATCH_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final UUID NONE = new UUID(0, 0);

    private final MeatDeliveryRepository deliveries;
    private final MeatDeliveryScanRepository scans;
    private final MeatScanStore scanStore;
    private final MeatSupplierMarkRepository marks;
    private final MeatProductLinkRepository links;
    private final MeatCatalogRepository catalog;
    private final SupplierRepository suppliers;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final MeatScanReader reader;
    private final MeatMapper mapper;
    private final TransactionTemplate transaction;
    private final MeatSupplierNumberRepository numbers;
    private final DataEntryService dataEntry;
    private final KsefInvoiceService ksefInvoices;
    private final ProductRepository products;
    private final DeliveryIntakeService intake;
    private final MeatPurchaseSettingsService notifier;

    public MeatDeliveryService(MeatDeliveryRepository deliveries, MeatDeliveryScanRepository scans,
            MeatScanStore scanStore, MeatSupplierMarkRepository marks, MeatProductLinkRepository links, MeatCatalogRepository catalog,
            SupplierRepository suppliers, StoreRepository stores, AppUserRepository users, MeatScanReader reader,
            MeatMapper mapper, PlatformTransactionManager transactionManager, MeatSupplierNumberRepository numbers,
            DataEntryService dataEntry, KsefInvoiceService ksefInvoices, ProductRepository products,
            DeliveryIntakeService intake, MeatPurchaseSettingsService notifier) {
        this.intake = intake;
        this.notifier = notifier;
        this.numbers = numbers;
        this.dataEntry = dataEntry;
        this.ksefInvoices = ksefInvoices;
        this.products = products;
        this.deliveries = deliveries;
        this.scans = scans;
        this.scanStore = scanStore;
        this.marks = marks;
        this.links = links;
        this.catalog = catalog;
        this.suppliers = suppliers;
        this.stores = stores;
        this.users = users;
        this.reader = reader;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Mięso, przyprawy i dodatki z kartoteki sklepu do wyboru przy pozycji: rejony 24 i 46 i artykuły przypięte do
     * składników receptur rzeźni (przyprawy bywają poza rejonem 24).
     */
    @Transactional(readOnly = true)
    public List<MeatArticle> articles(UUID storeId) {
        return mapper.toArticles(catalog(storeId).articles());
    }

    /** Pozycja szkicu przyjęcia: nazwa i kod z dokumentu, cena netto, artykuł (ITM8) już dopasowany albo pusty. */
    public record DraftLine(String name, String code, BigDecimal unitPrice, String itm8) {
    }

    /**
     * Szkic przyjęcia z faktury KSeF, jak odczyt skanu (nic nie zapisuje): pozycje z ceną netto i artykułami
     * dopasowanymi jak we wprowadzaniu danych (źródło EAN-u, EAN, przypięcia kodów u dostawcy z
     * {@code data_entry_product_links}); przypisanie pozycji z Zakupu mięsa ma pierwszeństwo.
     */
    @Transactional
    public MeatScanResult invoiceDraft(UUID storeId, UUID invoiceId, String source) {
        DataEntryInvoice invoice = dataEntry.invoice(storeId, invoiceId, source);
        List<DraftLine> lines = invoice.lines().stream()
                .filter(line -> line.unitNet() != null && line.unitNet().signum() > 0)
                .map(line -> new DraftLine(lineName(line), code(line), line.unitNet(),
                        line.product() == null ? null : line.product().itm8()))
                .toList();
        return draft(storeId, invoiceId, null, invoice.sellerName(), invoice.sellerNip(), invoice.invoiceNumber(),
                invoice.issueDate(), lines);
    }

    /**
     * Szkic przyjęcia z tabeli wprowadzania danych: artykuły są tam już dopasowane, więc przechodzą od razu; dostawca
     * dokumentu z tabeli, bez niego po NIP-ie sprzedawcy.
     */
    @Transactional
    public MeatScanResult entryDraft(UUID storeId, MeatEntryDraftRequest request) {
        if (request.ksefInvoiceId() != null) {
            ksefInvoices.summary(storeId, request.ksefInvoiceId());
        }
        List<DraftLine> lines = request.lines().stream()
                .map(line -> new DraftLine(trim(line.name(), 300), blankToNull(line.code()), line.unitPrice(),
                        blankToNull(line.itm8())))
                .toList();
        return draft(storeId, request.ksefInvoiceId(), request.supplierId(), request.sellerName(),
                request.sellerNip(), request.documentNumber(), request.documentDate(), lines);
    }

    private MeatScanResult draft(UUID storeId, UUID invoiceId, UUID supplierId, String sellerName, String sellerNip,
            String documentNumber, LocalDate documentDate, List<DraftLine> draftLines) {
        Catalog lists = catalog(storeId);
        String nip = nip(sellerNip);
        Supplier supplier = null;
        String supplierMatch = null;
        if (supplierId != null) {
            supplier = suppliers.findInStore(storeId, supplierId).orElse(null);
            supplierMatch = supplier == null ? null : "MARK";
        }
        if (supplier == null && nip != null) {
            MeatSupplierMark mark = marks.findActive(storeId, MeatSupplierMarkKind.NIP, nip).orElse(null);
            if (mark != null) {
                supplier = mark.getSupplier();
                supplierMatch = "MARK";
            } else {
                List<Supplier> byNip = lists.suppliers().stream().filter(s -> nip.equals(digits(s.getNip()))).toList();
                if (byNip.size() == 1) {
                    supplier = byNip.getFirst();
                    supplierMatch = "NIP";
                }
            }
        }
        Map<String, MeatProductLink> linked = new HashMap<>();
        if (supplier != null && !draftLines.isEmpty()) {
            List<String> keys = draftLines.stream().map(line -> documentKey(line.code(), line.name())).toList();
            links.findActive(storeId, supplier.getId(), keys).forEach(link -> linked.put(link.getDocumentKey(), link));
        }
        List<String> itm8s = draftLines.stream().map(DraftLine::itm8).filter(Objects::nonNull).distinct().toList();
        Map<String, Product> byItm8 = itm8s.isEmpty() ? Map.of()
                : products.findByStoreIdAndItm8In(storeId, itm8s).stream()
                        .collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        List<MeatScanResult.Line> lines = new ArrayList<>();
        for (DraftLine line : draftLines) {
            MeatProductLink link = linked.get(documentKey(line.code(), line.name()));
            MeatArticle article = null;
            String match = "NONE";
            boolean noArticle = false;
            if (link != null) {
                match = "LINK";
                noArticle = link.getProduct() == null;
                article = noArticle ? null : mapper.toArticle(link.getProduct());
            } else if (line.itm8() != null && byItm8.containsKey(line.itm8())) {
                match = "MODEL";
                article = mapper.toArticle(byItm8.get(line.itm8()));
            }
            lines.add(new MeatScanResult.Line(line.name(), line.code(),
                    line.unitPrice().setScale(4, RoundingMode.HALF_UP), false, null, article, match, noArticle));
        }
        LocalDate date = documentDate != null ? documentDate : LocalDate.now(ZONE);
        String number = blankToNull(documentNumber);
        UUID duplicateId = supplier == null || number == null ? null
                : deliveries.findActiveDocument(storeId, supplier.getId(), number, null)
                        .map(MeatDelivery::getId).orElse(null);
        return new MeatScanResult(null, null, List.of(), supplier == null ? null : mapper.toSupplier(supplier), supplierMatch,
                sellerName, nip, null, null, number, date, duplicateId, lines, null, invoiceId);
    }

    private static String trim(String value, int max) {
        String text = value.strip();
        return text.length() > max ? text.substring(0, max) : text;
    }

    private static String lineName(DataEntryLine line) {
        String name = line.invoiceName() == null || line.invoiceName().isBlank() ? "Pozycja " + line.number()
                : line.invoiceName().strip();
        return name.length() > 300 ? name.substring(0, 300) : name;
    }

    /** Kod pozycji faktury na dokumencie: EAN, a bez niego kod zastępczy (indeks dostawcy). */
    private static String code(DataEntryLine line) {
        String code = line.ean() != null && !line.ean().isBlank() ? line.ean() : line.fallbackCode();
        if (code == null || code.isBlank() || code.length() > 50 || code.contains(" ")) {
            return null;
        }
        return code;
    }

    /** Własne numery dostawców surowca w numerze partii. */
    @Transactional(readOnly = true)
    public List<MeatSupplierNumberResponse> supplierNumbers(UUID storeId) {
        return numbers.findActive(storeId).stream()
                .map(number -> new MeatSupplierNumberResponse(number.getSupplier().getId(),
                        number.getSupplier().getCode(), number.getSupplier().getName(), number.getNumber()))
                .toList();
    }

    /** Zmienia numer dostawcy; zapisane już numery partii zostają (są na wydrukowanych kartach). */
    @Transactional
    public List<MeatSupplierNumberResponse> setSupplierNumber(UUID storeId, UUID supplierId, int value, UUID userId) {
        Supplier supplier = suppliers.findInStore(storeId, supplierId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawcy"));
        AppUser user = users.getReferenceById(userId);
        numbers.findActiveNumber(storeId, value).ifPresent(other -> {
            if (!other.getSupplier().getId().equals(supplierId)) {
                throw ApiException.conflict("Numer " + value + " ma już " + other.getSupplier().getName());
            }
        });
        MeatSupplierNumber current = numbers.findActive(storeId, supplierId).orElse(null);
        if (current == null || current.getNumber() != value) {
            if (current != null) {
                current.delete(user);
                numbers.saveAndFlush(current);
            }
            numbers.save(new MeatSupplierNumber(storeId, supplier, value, user));
        }
        return supplierNumbers(storeId);
    }

    /** Numer dostawcy do numeru partii; dostawca bez numeru dostaje kolejny wolny. */
    private int supplierNumber(UUID storeId, Supplier supplier, AppUser user) {
        return numbers.findActive(storeId, supplier.getId()).map(MeatSupplierNumber::getNumber).orElseGet(() -> {
            int next = numbers.maxNumber(storeId) + 1;
            numbers.saveAndFlush(new MeatSupplierNumber(storeId, supplier, next, user));
            return next;
        });
    }

    /**
     * Numer partii surowca z dostawy: data/numer dostawcy, a gdy tego dnia jest już dostawa od tego dostawcy,
     * data/numer dostawcy/numer dostawy (2, 3…).
     */
    private void assignBatch(UUID storeId, MeatDelivery delivery, AppUser user) {
        String base = BATCH_DATE.format(delivery.getDeliveryDate()) + "/"
                + supplierNumber(storeId, delivery.getSupplier(), user);
        Set<String> taken = Set.copyOf(deliveries.findBatchNumbers(storeId, base,
                delivery.getId() == null ? NONE : delivery.getId()));
        String batch = base;
        for (int sequence = 2; taken.contains(batch); sequence++) {
            batch = base + "/" + sequence;
        }
        delivery.assignBatch(batch);
    }

    /**
     * Zapisuje skan (kilka plików = kolejne strony jednego dokumentu), odczytuje go modelem i dopasowuje dostawcę i artykuły. Model działa poza transakcją (kilka
     * sekund); dokument zapisuje dopiero {@link #create}.
     */
    public MeatScanResult scan(UUID storeId, List<MultipartFile> uploaded, UUID userId) {
        List<MeatScanStore.StoredFile> files = MeatScanStore.read(uploaded);
        Catalog lists = transaction.execute(status -> catalog(storeId));
        MeatScanReader.Reading reading;
        AiUsageMeter.Scope usage = AiUsageMeter.scope(storeId, userId);
        try {
            reading = readModel(usage, files, lists);
        } catch (MeatScanReader.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, unavailable(e));
        }
        MeatScanResult result = transaction.execute(status -> {
            MeatDeliveryScan scan = scanStore.save(storeId, files, users.getReferenceById(userId));
            return result(storeId, scan, reading, usage.summary(), lists);
        });
        toIntake(storeId, result, files, reading, userId);
        notifier.scanned(storeId, userId, result);
        return result;
    }

    static String unavailable(MeatScanReader.Unavailable e) {
        return "Nie udało się odczytać dokumentu: " + e.getMessage() + ". Spróbuj ponownie za chwilę.";
    }

    /**
     * Odczyt zapisanego już skanu (kolejka w tle, {@link MeatScanQueueService}): to samo co {@link #scan}, bez
     * zapisu pliku. {@link MeatScanReader.Unavailable} przechodzi dalej.
     */
    MeatScanResult readStored(UUID scanId) {
        MeatDeliveryScan scan = scans.findById(scanId).orElseThrow();
        UUID storeId = scan.getStoreId();
        UUID userId = transaction.execute(status -> {
            MeatDeliveryScan fresh = scans.findById(scanId).orElseThrow();
            return fresh.getCreatedBy() == null ? null : fresh.getCreatedBy().getId();
        });
        List<MeatScanStore.StoredFile> files = scanStore.files(scan);
        Catalog lists = transaction.execute(status -> catalog(storeId));
        AiUsageMeter.Scope usage = AiUsageMeter.scope(storeId, userId);
        MeatScanReader.Reading reading = readModel(usage, files, lists);
        MeatScanResult result = transaction.execute(status -> result(storeId, scan, reading, usage.summary(), lists));
        toIntake(storeId, result, files, reading, userId);
        return result;
    }

    private MeatScanReader.Reading readModel(AiUsageMeter.Scope usage, List<MeatScanStore.StoredFile> files,
            Catalog lists) {
        List<MeatScanReader.Page> pages = files.stream()
                .map(file -> new MeatScanReader.Page(file.content(), file.contentType())).toList();
        try {
            return AiUsageMeter.call(usage,
                    () -> reader.read(pages, lists.articleLabels(), lists.supplierLabels()));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Wynik odczytu sprzed chwili z aktualnym duplikatem: między odczytem w tle a otwarciem ktoś mógł już wprowadzić
     * ten dokument.
     */
    @Transactional(readOnly = true)
    public MeatScanResult refreshDuplicate(UUID storeId, MeatScanResult result) {
        if (result.supplier() == null || result.documentNumber() == null) {
            return result;
        }
        UUID duplicateId = deliveries.findActiveDocument(storeId, result.supplier().id(), result.documentNumber(), null)
                .map(MeatDelivery::getId).orElse(null);
        return result.withDuplicate(duplicateId);
    }

    /**
     * Zeskanowany WZ trafia też do Przyjęcia dostaw jako dostawa do potwierdzenia (sklep w trybie testowym). Dokument
     * już wprowadzony w Zakupie mięsa nie. Błąd tu nie psuje odczytu skanu.
     */
    private void toIntake(UUID storeId, MeatScanResult result, List<MeatScanStore.StoredFile> files,
            MeatScanReader.Reading reading, UUID userId) {
        if (result.duplicateId() != null) {
            return;
        }
        LocalDate date = reading.shipDate() != null ? reading.shipDate() : reading.issueDate();
        try {
            intake.fromScannedDocument(new DeliveryIntakeService.ScannedDocument(result.scanId(), storeId,
                    files.stream().map(file -> new DeliveryIntakeService.ScannedFile(file.contentType(),
                            file.content())).toList(), result.supplier() == null ? null : result.supplier().id(),
                    result.readSupplierName(), result.readNip(), result.documentNumber(), date, userId));
        } catch (RuntimeException e) {
            log.warn("Nie udało się dodać WZ mięsa {} do przyjęcia dostaw", result.scanId(), e);
        }
    }

    @Transactional(readOnly = true)
    public DocumentService.ExportFile scanFile(UUID storeId, UUID scanId, int page) {
        MeatDeliveryScan scan = scans.findByIdAndStoreId(scanId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono skanu"));
        MeatScanStore.StoredFile file = scanStore.file(scan, page);
        return new DocumentService.ExportFile(file.fileName(), file.contentType(), file.content());
    }

    private MeatDeliveryResponse response(MeatDelivery delivery) {
        return mapper.toResponse(delivery, scanStore.pageTypes(delivery.getScan()));
    }

    /** Dokumenty sklepu z okresu (data dostawy), od najnowszego. */
    @Transactional(readOnly = true)
    public List<MeatDeliverySummary> list(UUID storeId, LocalDate from, LocalDate to) {
        if (from.isAfter(to) || from.plusDays(LIST_DAYS).isBefore(to)) {
            throw ApiException.badRequest("Wybierz okres do roku");
        }
        return deliveries.findInPeriod(storeId, from, to).stream()
                .map(delivery -> mapper.toSummary(delivery, deliveries.countLines(delivery.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public MeatDeliveryResponse get(UUID storeId, UUID id) {
        return response(find(storeId, id));
    }

    @Transactional
    public MeatDeliveryResponse create(UUID storeId, MeatDeliveryRequest request, UUID userId) {
        AppUser user = users.getReferenceById(userId);
        MeatDeliveryScan scan = request.scanId() == null ? null : scans.findByIdAndStoreId(request.scanId(), storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono skanu"));
        UUID ksefInvoiceId = scan == null ? request.ksefInvoiceId() : null;
        if (ksefInvoiceId != null) {
            ksefInvoices.summary(storeId, ksefInvoiceId);
        }
        MeatDelivery delivery = new MeatDelivery(storeId, scan, ksefInvoiceId, user);
        apply(storeId, delivery, request, user);
        return response(deliveries.save(delivery));
    }

    @Transactional
    public MeatDeliveryResponse update(UUID storeId, UUID id, MeatDeliveryRequest request, UUID userId) {
        MeatDelivery delivery = find(storeId, id);
        if (delivery.isDeleted()) {
            throw ApiException.conflict("Dokument jest usunięty. Przywróć go, żeby go zmienić.");
        }
        apply(storeId, delivery, request, users.getReferenceById(userId));
        return response(deliveries.saveAndFlush(delivery));
    }

    /** Usunięcie to znacznik; „Przywróć” to {@link #restore}. */
    @Transactional
    public void delete(UUID storeId, UUID id, UUID userId) {
        MeatDelivery delivery = find(storeId, id);
        if (!delivery.isDeleted()) {
            delivery.delete(users.getReferenceById(userId));
        }
    }

    @Transactional
    public MeatDeliveryResponse restore(UUID storeId, UUID id) {
        MeatDelivery delivery = find(storeId, id);
        if (delivery.isDeleted()) {
            deliveries.findActiveDocument(storeId, delivery.getSupplier().getId(), delivery.getDocumentNumber(),
                    delivery.getId()).ifPresent(other -> {
                        throw ApiException.conflict("Ten dokument dostawcy jest już wprowadzony ponownie");
                    });
            delivery.restore();
        }
        return response(delivery);
    }

    private MeatDelivery find(UUID storeId, UUID id) {
        return deliveries.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
    }

    private void apply(UUID storeId, MeatDelivery delivery, MeatDeliveryRequest request, AppUser user) {
        Supplier supplier = suppliers.findInStore(storeId, request.supplierId())
                .orElseThrow(() -> ApiException.badRequest("Wybierz dostawcę z listy dostawców sklepu"));
        String number = request.documentNumber().strip();
        deliveries.findActiveDocument(storeId, supplier.getId(), number, delivery.getId()).ifPresent(other -> {
            throw ApiException.conflict("Dokument " + other.getDocumentNumber() + " od " + supplier.getName()
                    + " jest już wprowadzony").withProperty("duplicateId", other.getId());
        });
        List<UUID> productIds = request.lines().stream().map(MeatDeliveryRequest.Line::productId)
                .filter(Objects::nonNull).distinct().toList();
        Map<UUID, Product> products = productIds.isEmpty() ? Map.of()
                : catalog.findInStore(storeId, productIds).stream()
                        .collect(Collectors.toMap(Product::getId, Function.identity()));
        if (products.size() != productIds.size()) {
            throw ApiException.badRequest("Nie znaleziono artykułu w kartotece sklepu");
        }
        List<MeatDeliveryLine> lines = new ArrayList<>();
        for (MeatDeliveryRequest.Line line : request.lines()) {
            lines.add(new MeatDeliveryLine(line.documentName().strip(), blankToNull(line.documentCode()),
                    line.unitPrice(), line.productId() == null ? null : products.get(line.productId()),
                    line.corrected(), blankToNull(line.note())));
        }
        boolean batchChanges = delivery.getBatchNumber() == null || delivery.getSupplier() == null
                || !delivery.getSupplier().getId().equals(supplier.getId())
                || !request.deliveryDate().equals(delivery.getDeliveryDate());
        delivery.update(supplier, number, request.deliveryDate(), lines, user);
        if (batchChanges) {
            assignBatch(storeId, delivery, user);
        }
        rememberMarks(storeId, supplier, request, user);
        rememberLinks(storeId, supplier, request.lines(), products, user);
    }

    /** Znaki dostawcy z dokumentu: kolejny WZ z tym numerem weterynaryjnym, BDO albo NIP-em rozpozna się sam. */
    private void rememberMarks(UUID storeId, Supplier supplier, MeatDeliveryRequest request, AppUser user) {
        Map<MeatSupplierMarkKind, String> values = new LinkedHashMap<>();
        values.put(MeatSupplierMarkKind.VET, vetNumber(request.vetNumber()));
        values.put(MeatSupplierMarkKind.BDO, bdo(request.bdo()));
        values.put(MeatSupplierMarkKind.NIP, nip(request.nip()));
        values.forEach((kind, value) -> {
            if (value == null) {
                return;
            }
            MeatSupplierMark mark = marks.findActive(storeId, kind, value).orElse(null);
            if (mark != null && mark.getSupplier().getId().equals(supplier.getId())) {
                return;
            }
            if (mark != null) {
                mark.delete(user);
                marks.saveAndFlush(mark);
            }
            marks.save(new MeatSupplierMark(storeId, kind, value, supplier, user));
        });
    }

    /** Przypisania pozycji z WZ u tego dostawcy (także „bez artykułu”); zmiana to znacznik na poprzednim. */
    private void rememberLinks(UUID storeId, Supplier supplier, List<MeatDeliveryRequest.Line> lines,
            Map<UUID, Product> products, AppUser user) {
        Map<String, UUID> wanted = new LinkedHashMap<>();
        for (MeatDeliveryRequest.Line line : lines) {
            wanted.put(documentKey(line.documentCode(), line.documentName()), line.productId());
        }
        Map<String, MeatProductLink> current = links.findActive(storeId, supplier.getId(), wanted.keySet()).stream()
                .collect(Collectors.toMap(MeatProductLink::getDocumentKey, Function.identity()));
        wanted.forEach((key, productId) -> {
            MeatProductLink link = current.get(key);
            UUID linked = link == null || link.getProduct() == null ? null : link.getProduct().getId();
            if (link != null && Objects.equals(linked, productId)) {
                return;
            }
            if (link != null) {
                link.delete(user);
                links.saveAndFlush(link);
            }
            links.save(new MeatProductLink(storeId, supplier.getId(), key,
                    productId == null ? null : products.get(productId), user));
        });
    }

    private record Catalog(List<Product> articles, List<Supplier> suppliers) {

        List<String> articleLabels() {
            return articles.stream().map(p -> p.getName() + " | " + Objects.toString(p.getBrand(), "")).toList();
        }

        List<String> supplierLabels() {
            return suppliers.stream().map(s -> s.getName() + " | " + Objects.toString(s.getNip(), "")).toList();
        }
    }

    private Catalog catalog(UUID storeId) {
        String storeNip = stores.findById(storeId).map(store -> digits(store.getNip())).orElse("");
        List<Supplier> candidates = suppliers.findByStore(storeId).stream()
                .filter(supplier -> !NOT_SUPPLIERS.contains(digits(supplier.getNip()))
                        && !(storeNip.length() == 10 && storeNip.equals(digits(supplier.getNip()))))
                .toList();
        List<Product> articles = new ArrayList<>(catalog.findMeat(storeId));
        Set<UUID> known = articles.stream().map(Product::getId).collect(Collectors.toSet());
        catalog.findRecipeIngredients(storeId).stream().filter(product -> known.add(product.getId()))
                .forEach(articles::add);
        return new Catalog(articles, candidates);
    }

    private MeatScanResult result(UUID storeId, MeatDeliveryScan scan, MeatScanReader.Reading reading,
            AiUsageSummary usage, Catalog lists) {
        SupplierMatch supplierMatch = supplier(storeId, reading, lists.suppliers());
        Supplier supplier = supplierMatch == null ? null : supplierMatch.supplier();

        Map<String, MeatProductLink> linked = new HashMap<>();
        if (supplier != null && !reading.lines().isEmpty()) {
            List<String> keys = reading.lines().stream().map(line -> documentKey(line.code(), line.name())).toList();
            links.findActive(storeId, supplier.getId(), keys)
                    .forEach(link -> linked.put(link.getDocumentKey(), link));
        }
        List<MeatScanResult.Line> lines = new ArrayList<>();
        for (MeatScanReader.Line line : reading.lines()) {
            MeatProductLink link = linked.get(documentKey(line.code(), line.name()));
            MeatArticle article = null;
            String match = "NONE";
            boolean noArticle = false;
            if (link != null) {
                match = "LINK";
                noArticle = link.getProduct() == null;
                article = noArticle ? null : mapper.toArticle(link.getProduct());
            } else if (line.articleNo() >= 1 && line.articleNo() <= lists.articles().size()) {
                match = "MODEL";
                article = mapper.toArticle(lists.articles().get(line.articleNo() - 1));
            }
            lines.add(new MeatScanResult.Line(line.name(), line.code(), line.unitNetPrice(),
                    line.handwrittenCorrection(), line.note(), article, match, noArticle));
        }

        LocalDate date = reading.shipDate() != null ? reading.shipDate()
                : reading.issueDate() != null ? reading.issueDate() : LocalDate.now(ZONE);
        UUID duplicateId = supplier == null || reading.documentNumber() == null ? null
                : deliveries.findActiveDocument(storeId, supplier.getId(), reading.documentNumber(), null)
                        .map(MeatDelivery::getId).orElse(null);
        return new MeatScanResult(scan.getId(), scan.getContentType(), scanStore.pageTypes(scan),
                supplier == null ? null : mapper.toSupplier(supplier),
                supplierMatch == null ? null : supplierMatch.how(), reading.supplierName(), nip(reading.supplierNip()),
                bdo(reading.supplierBdo()), vetNumber(reading.supplierVetNumber()), reading.documentNumber(), date,
                duplicateId, lines, usage, null);
    }

    private record SupplierMatch(Supplier supplier, String how) {
    }

    /**
     * Dostawca z dokumentu: najpierw zapamiętane znaki (numer weterynaryjny, BDO, NIP), potem NIP z dokumentu
     * z poprawną sumą kontrolną, na końcu wybór modelu z listy.
     */
    private SupplierMatch supplier(UUID storeId, MeatScanReader.Reading reading, List<Supplier> candidates) {
        Map<MeatSupplierMarkKind, String> values = new LinkedHashMap<>();
        values.put(MeatSupplierMarkKind.VET, vetNumber(reading.supplierVetNumber()));
        values.put(MeatSupplierMarkKind.BDO, bdo(reading.supplierBdo()));
        values.put(MeatSupplierMarkKind.NIP, nip(reading.supplierNip()));
        for (Map.Entry<MeatSupplierMarkKind, String> value : values.entrySet()) {
            if (value.getValue() != null) {
                MeatSupplierMark mark = marks.findActive(storeId, value.getKey(), value.getValue()).orElse(null);
                if (mark != null) {
                    return new SupplierMatch(mark.getSupplier(), "MARK");
                }
            }
        }
        String nip = values.get(MeatSupplierMarkKind.NIP);
        if (nip != null) {
            List<Supplier> byNip = candidates.stream().filter(s -> nip.equals(digits(s.getNip()))).toList();
            if (byNip.size() == 1) {
                return new SupplierMatch(byNip.getFirst(), "NIP");
            }
        }
        int no = reading.supplierNo();
        return no >= 1 && no <= candidates.size() ? new SupplierMatch(candidates.get(no - 1), "MODEL") : null;
    }

    /** Klucz pozycji z WZ: kod z dokumentu, a bez niego nazwa (wielkie litery bez polskich znaków). */
    static String documentKey(String code, String name) {
        String normalizedCode = DataEntryLinkService.code(code);
        if (!normalizedCode.isEmpty() && !normalizedCode.matches("0+")) {
            return "KOD " + normalizedCode;
        }
        return DataEntryLinkService.code(name);
    }

    /** Numer weterynaryjny bez spacji, np. {@code PL08624302}; {@code null}, gdy nie ma cyfr. */
    static String vetNumber(String raw) {
        String value = raw == null ? "" : raw.toUpperCase().replaceAll("[^A-Z0-9]", "");
        return value.matches(".*\\d{6,}.*") && value.length() <= 50 ? value : null;
    }

    /** BDO jako liczba bez zer wiodących (dokumenty piszą je z różną liczbą zer). */
    static String bdo(String raw) {
        String value = digits(raw).replaceFirst("^0+", "");
        return value.length() >= 4 && value.length() <= 12 ? value : null;
    }

    /** NIP z poprawną cyfrą kontrolną, bez SCA PR i TRYTOMY; inaczej {@code null} (pieczątka zasłania cyfry). */
    static String nip(String raw) {
        String value = digits(raw);
        if (!value.matches("\\d{10}") || NOT_SUPPLIERS.contains(value)) {
            return null;
        }
        int sum = 0;
        for (int i = 0; i < NIP_WEIGHTS.length; i++) {
            sum += NIP_WEIGHTS[i] * (value.charAt(i) - '0');
        }
        return sum % 11 == value.charAt(9) - '0' ? value : null;
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
