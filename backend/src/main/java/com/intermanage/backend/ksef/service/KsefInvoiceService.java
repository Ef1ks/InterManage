package com.intermanage.backend.ksef.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LatinText;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.component.DeliveryInvoiceMatch;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentKsefInvoice;
import com.intermanage.backend.document.repository.DocumentKsefInvoiceRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.ksef.component.DeliveryAddress;
import com.intermanage.backend.ksef.component.KsefClient;
import com.intermanage.backend.ksef.component.KsefInvoicePdf;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.component.KsefRateLimiter;
import com.intermanage.backend.ksef.dto.KsefInvoicePage;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.entity.KsefBaseSupplierCode;
import com.intermanage.backend.ksef.repository.KsefBaseSupplierCodeRepository;
import com.intermanage.backend.ksef.dto.KsefOverview;
import com.intermanage.backend.ksef.entity.KsefConnection;
import com.intermanage.backend.ksef.entity.KsefInternalId;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.entity.KsefInvoiceEntry;
import com.intermanage.backend.ksef.entity.KsefInvoiceXml;
import com.intermanage.backend.ksef.entity.KsefSkippedSupplier;
import com.intermanage.backend.ksef.entity.KsefSyncState;
import com.intermanage.backend.ksef.mapper.KsefMapper;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;
import com.intermanage.backend.ksef.repository.KsefInternalIdRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceEntryRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceSearch;
import com.intermanage.backend.ksef.repository.KsefInvoiceXmlRepository;
import com.intermanage.backend.ksef.repository.KsefSkippedSupplierRepository;
import com.intermanage.backend.ksef.repository.KsefSyncStateRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Lista faktur KSeF sklepu: z faktur firmy (NIP połączenia sklepu, wspólnych dla jej sklepów) tylko te z IDWew sklepu
 * i bez IDWew, filtry i sumy liczone w bazie ({@link KsefInvoiceSearch}), stronami po {@value #PAGE_SIZE}.
 * "Wprowadzona" wynika z przyjęć PZ sklepu albo z ręcznego oznaczenia w sklepie, które da się cofnąć.
 */
@Service
public class KsefInvoiceService {

    public static final int PAGE_SIZE = 100;

    /**
     * Sumy listy (liczba, netto, brutto) liczą się w osobnym wątku i osobnej transakcji, równolegle ze stroną faktur:
     * oba zapytania przechodzą wszystkie faktury firmy z filtrami, więc lista czekała na nie po kolei (z „Moje” albo
     * wyszukiwaniem 2 × ok. 0,5 s). Najwyżej 4 naraz, żeby nie zająć puli połączeń; gdy wszystkie są zajęte, sumy liczy
     * wątek żądania jak dawniej (CallerRunsPolicy, w transakcji żądania).
     */
    private static final ExecutorService TOTALS = new ThreadPoolExecutor(0, 4, 60, TimeUnit.SECONDS,
            new SynchronousQueue<>(), runnable -> {
                Thread thread = new Thread(runnable, "ksef-list-totals");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.CallerRunsPolicy());

    private final KsefInvoiceRepository invoices;
    private final KsefConnectionRepository connections;
    private final KsefInternalIdRepository internalIds;
    private final KsefSkippedSupplierRepository skippedSuppliers;
    private final DocumentRepository documents;
    private final AppUserRepository users;
    private final KsefSessionService sessions;
    private final KsefClient client;
    private final KsefMapper mapper;
    private final KsefInvoicePdf invoicePdf;
    private final KsefInvoiceXmlRepository xmlFiles;
    private final KsefRateLimiter limiter;
    private final KsefSyncService syncService;
    private final KsefSyncStateRepository syncStates;
    private final KsefInvoiceEntryRepository entries;
    private final DocumentKsefInvoiceRepository documentLinks;
    private final StoreRepository stores;
    private final KsefInvoiceReader reader;
    private final KsefCorrectedInvoiceService xmlReading;
    private final KsefBaseSupplierCodeRepository baseSupplierCodes;
    private final DeliveryInvoiceMatch numberMatch;
    private final TransactionTemplate transaction;

    public KsefInvoiceService(KsefInvoiceRepository invoices, KsefConnectionRepository connections,
            KsefInternalIdRepository internalIds, KsefSkippedSupplierRepository skippedSuppliers,
            DocumentRepository documents, AppUserRepository users, KsefSessionService sessions, KsefClient client,
            KsefMapper mapper, KsefInvoicePdf invoicePdf, KsefInvoiceXmlRepository xmlFiles,
            KsefRateLimiter limiter, KsefSyncService syncService, KsefSyncStateRepository syncStates,
            KsefInvoiceEntryRepository entries, DocumentKsefInvoiceRepository documentLinks, StoreRepository stores,
            KsefInvoiceReader reader, KsefCorrectedInvoiceService xmlReading,
            KsefBaseSupplierCodeRepository baseSupplierCodes, DeliveryInvoiceMatch numberMatch,
            PlatformTransactionManager transactionManager) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setReadOnly(true);
        this.reader = reader;
        this.numberMatch = numberMatch;
        this.baseSupplierCodes = baseSupplierCodes;
        this.xmlReading = xmlReading;
        this.documentLinks = documentLinks;
        this.stores = stores;
        this.invoices = invoices;
        this.connections = connections;
        this.internalIds = internalIds;
        this.skippedSuppliers = skippedSuppliers;
        this.documents = documents;
        this.users = users;
        this.sessions = sessions;
        this.client = client;
        this.mapper = mapper;
        this.invoicePdf = invoicePdf;
        this.xmlFiles = xmlFiles;
        this.limiter = limiter;
        this.syncService = syncService;
        this.syncStates = syncStates;
        this.entries = entries;
    }

    public record ExportFile(String fileName, String contentType, byte[] content) {
    }

    @Transactional(readOnly = true)
    public KsefOverview overview(UUID storeId) {
        KsefConnection connection = connections.findById(storeId).orElse(null);
        String nip = connection != null ? connection.getNip() : null;
        // Najpierw postęp, potem wynik: pobieranie zapisuje wynik, zanim zniknie z trwających. W odwrotnej kolejności
        // nagłówek mógł pokazać koniec pobierania ze starym wynikiem (wynik odczytany przed zapisem).
        KsefSyncService.Progress progress = nip != null ? syncService.progress(nip) : null;
        KsefSyncState state = nip != null ? syncStates.findById(nip).orElse(null) : null;
        return new KsefOverview(connection != null, nip,
                state != null ? state.getSyncedAt() : null,
                state != null ? state.getSyncOk() : null,
                state != null ? state.getSyncMessage() : null,
                progress != null, progress != null ? progress.startedAt() : null,
                progress != null ? progress.created() : 0,
                nip != null ? invoices.countByNip(nip) : 0,
                internalIds.findActive(storeId).stream().map(mapper::toResponse).toList());
    }

    @Transactional(readOnly = true)
    public KsefInvoicePage list(UUID storeId, int page, KsefInvoiceSearch.Filter filter, String sort,
            String direction) {
        return list(storeId, page, filter, null, sort, direction);
    }

    /**
     * Lista z dodatkowym warunkiem innego modułu ({@code extra}, np. okno wczytywania faktur we wprowadzaniu danych:
     * bez wczytanych i bez dostawców pomijanych tam).
     */
    @Transactional(readOnly = true)
    public KsefInvoicePage list(UUID storeId, int page, KsefInvoiceSearch.Filter filter,
            Specification<KsefInvoice> extra, String sort, String direction) {
        String nip = connections.findById(storeId).map(KsefConnection::getNip).orElse(null);
        if (nip == null) {
            return new KsefInvoicePage(List.of(), 0, false, 0, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        Specification<KsefInvoice> matching = KsefInvoiceSearch.matching(scope(storeId, nip), filter);
        if (extra != null) {
            matching = matching.and(extra);
        }
        invoices.disableJit();
        // Slice zamiast Page: strona bez osobnego count (liczbę i tak podają sumy), a sumy tylko przy pierwszej
        // stronie, bo lista bierze je z niej. Każde z tych zapytań przechodzi wszystkie faktury firmy z filtrami,
        // dlatego sumy idą równolegle ze stroną (TOTALS).
        // Sortowanie w PageRequest, nie w sortBy: slice(pageable) bierze tylko sortowanie z pageable i sortBy pomija.
        PageRequest request = PageRequest.of(Math.max(page, 0), PAGE_SIZE, KsefInvoiceSearch.sort(sort, direction));
        Specification<KsefInvoice> filtered = matching;
        CompletableFuture<KsefInvoiceRepository.Totals> totals = request.getPageNumber() == 0
                ? CompletableFuture.supplyAsync(() -> totals(filtered), TOTALS)
                : CompletableFuture.completedFuture(
                        new KsefInvoiceRepository.Totals(0, BigDecimal.ZERO, BigDecimal.ZERO));
        Slice<KsefInvoice> found = invoices.findBy(matching, query -> query.slice(request));
        List<KsefInvoiceSummary> items = summaries(storeId, found.getContent());
        KsefInvoiceRepository.Totals sums = join(totals);
        return new KsefInvoicePage(items, found.getNumber(), found.hasNext(), sums.count(), sums.netAmount(),
                sums.grossAmount());
    }

    /**
     * Sumy listy we własnej transakcji tylko do odczytu (w wątku {@link #TOTALS}; gdy policzy je wątek żądania, ta
     * transakcja dołącza do jego).
     */
    private KsefInvoiceRepository.Totals totals(Specification<KsefInvoice> matching) {
        return transaction.execute(status -> {
            invoices.disableJit();
            return invoices.totals(matching);
        });
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    /** Id faktur pasujących do filtrów i warunku innego modułu (najnowsze najpierw, najwyżej {@code limit}). */
    @Transactional(readOnly = true)
    public List<UUID> ids(UUID storeId, KsefInvoiceSearch.Filter filter, Specification<KsefInvoice> extra, int limit) {
        String nip = connections.findById(storeId).map(KsefConnection::getNip).orElse(null);
        if (nip == null) {
            return List.of();
        }
        Specification<KsefInvoice> matching = KsefInvoiceSearch.matching(scope(storeId, nip), filter);
        if (extra != null) {
            matching = matching.and(extra);
        }
        invoices.disableJit();
        return invoices.findAll(matching, PageRequest.of(0, limit, KsefInvoiceSearch.sort("issueDate", "desc")))
                .map(KsefInvoice::getId).getContent();
    }

    /** Ręczne oznaczenie "wprowadzona" w sklepie (np. numer w PZ zapisany inaczej) albo jego cofnięcie. */
    @Transactional
    public KsefInvoiceSummary setEntered(UUID storeId, UUID id, boolean entered, UUID userId) {
        KsefInvoice invoice = visible(storeId, id);
        KsefInvoiceEntry.Key key = new KsefInvoiceEntry.Key(storeId, invoice.getId());
        boolean marked = entries.existsById(key);
        if (entered && !marked) {
            AppUser user = userId != null ? users.getReferenceById(userId) : null;
            entries.save(new KsefInvoiceEntry(storeId, invoice.getId(), user));
        } else if (!entered && marked) {
            entries.deleteById(key);
        }
        entries.flush();
        return summaries(storeId, List.of(invoice)).getFirst();
    }

    /** Oryginał faktury w XML (z pozycjami), z KSeF przy pierwszym pobraniu, potem z bazy. */
    @Transactional
    public ExportFile xml(UUID storeId, UUID id) {
        KsefInvoice invoice = visible(storeId, id);
        return new ExportFile(invoice.getKsefNumber() + ".xml", "application/xml", download(storeId, invoice));
    }

    /**
     * Faktura do czytania i wydruku: PDF zrobiony z XML. Pobrany XML zostaje zapisany także wtedy, gdy PDF się nie
     * uda (błąd odczytu to {@link ApiException}).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public ExportFile pdf(UUID storeId, UUID id) {
        return pdf(storeId, id, KsefInvoicePdf.Variant.FULL);
    }

    /** PDF w wariancie: pełny albo podstawowy do wprowadzania (pozycje, opis, dokumenty WZ). */
    @Transactional(noRollbackFor = ApiException.class)
    public ExportFile pdf(UUID storeId, UUID id, KsefInvoicePdf.Variant variant) {
        KsefInvoice invoice = visible(storeId, id);
        byte[] content;
        try {
            content = invoicePdf.pdf(download(storeId, invoice), invoice.getKsefNumber(), invoice.getSellerNip(),
                    invoice.getInvoicingDate(), variant);
        } catch (KsefInvoiceReader.InvalidInvoiceException e) {
            throw ApiException.badRequest("Nie udało się odczytać faktury z KSeF: " + e.getMessage());
        }
        return new ExportFile(fileName(invoice) + ".pdf", "application/pdf", content);
    }

    /**
     * XML faktury: z bazy, a za pierwszym razem z KSeF (w granicach limitu pobrań, {@link KsefRateLimiter}) i od razu
     * zapisany - faktura w KSeF się nie zmienia. Przy okazji zapisuje sumę kaucji z pozycji (także plikom zapisanym
     * przed jej liczeniem), z której korzysta zgodność kwot przyjęć.
     */
    private byte[] download(UUID storeId, KsefInvoice invoice) {
        return xmlFiles.findById(invoice.getId()).map(stored -> {
            if (stored.getDepositNet() == null) {
                stored.setDepositNet(depositNet(stored.getContent()));
            }
            return stored.getContent();
        }).orElseGet(() -> {
            KsefConnection connection = connections.findById(storeId)
                    .orElseThrow(() -> ApiException.notFound("Sklep nie ma połączenia z KSeF"));
            byte[] content;
            try {
                String token = sessions.accessToken(connection);
                content = limiter.call(connection.getNip(), KsefRateLimiter.Operation.INVOICE,
                        () -> client.invoiceXml(token, invoice.getKsefNumber()));
            } catch (KsefClient.KsefException e) {
                throw e.rateLimited() ? new ApiException(HttpStatus.TOO_MANY_REQUESTS, e.getMessage())
                        : ApiException.badRequest("KSeF: " + e.getMessage());
            }
            xmlFiles.save(new KsefInvoiceXml(invoice.getId(), content, depositNet(content)));
            xmlReading.readXml(invoice, content);
            return content;
        });
    }

    /** Suma netto kaucji z pozycji faktury; {@code null}, gdy pliku nie da się odczytać. */
    private BigDecimal depositNet(byte[] xml) {
        try {
            return KsefInvoiceReader.depositNet(reader.read(xml).lines());
        } catch (KsefInvoiceReader.InvalidInvoiceException e) {
            return null;
        }
    }

    /** "Faktura FV_12_2026 MLECZARNIA" - znaki niedozwolone w nazwach plików zamienione na _. */
    private static String fileName(KsefInvoice invoice) {
        String name = "Faktura " + invoice.getInvoiceNumber()
                + (invoice.getSellerName() != null ? " " + invoice.getSellerName() : "");
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").strip();
        return name.length() > 120 ? name.substring(0, 120).strip() : name;
    }

    private KsefInvoice visible(UUID storeId, UUID id) {
        String nip = connections.findById(storeId).map(KsefConnection::getNip)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono faktury"));
        KsefInvoice invoice = invoices.findByIdAndNip(id, nip)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono faktury"));
        if (!KsefInvoiceSearch.visibleInStore(invoice, ownInternalIds(storeId))) {
            throw ApiException.notFound("Nie znaleziono faktury");
        }
        return invoice;
    }

    private List<KsefInvoiceSummary> summaries(UUID storeId, List<KsefInvoice> page) {
        if (page.isEmpty()) {
            return List.of();
        }
        // Faktury są wspólne dla firmy: dokumenty i oznaczenia z każdego jej sklepu (najpierw z bieżącego).
        List<UUID> companyStores = companyStores(storeId);
        List<UUID> ids = page.stream().map(KsefInvoice::getId).toList();
        Map<String, List<Document>> deliveries = documents.findCompanyDeliveriesBySupplierDocument(companyStores,
                        page.stream().map(invoice -> normalized(invoice.getInvoiceNumber())).distinct().toList())
                .stream().collect(Collectors.groupingBy(document -> normalized(document.getSupplierDocumentNumber())));
        Set<String> skipped = skippedSuppliers.findActive(storeId).stream().map(KsefSkippedSupplier::getNip)
                .collect(Collectors.toSet());
        Map<UUID, KsefInvoiceEntry> marked = new HashMap<>();
        for (KsefInvoiceEntry entry : entries.findInStores(companyStores, ids)) {
            marked.merge(entry.getId().invoiceId(), entry,
                    (first, second) -> second.getId().storeId().equals(storeId) ? second : first);
        }
        Map<UUID, List<Document>> linked = documentLinks.findActiveByInvoiceIdsInStores(companyStores, ids)
                .stream().collect(Collectors.groupingBy(link -> link.getInvoice().getId(),
                        Collectors.mapping(DocumentKsefInvoice::getDocument, Collectors.toList())));
        Map<UUID, String> storeNames = new HashMap<>();
        stores.findAllById(companyStores).forEach(store -> storeNames.put(store.getId(), storeLabel(store)));
        DeliveryInvoiceMatch.Checker sameSupplier = numberMatch.forStores(companyStores);
        Map<String, String> baseNames = new HashMap<>();
        page.stream().filter(invoice -> invoice.getBaseSupplierCode() != null).map(KsefInvoice::getNip).distinct()
                .forEach(nip -> baseSupplierCodes.findByNipAndDeletedAtIsNull(nip).forEach(
                        code -> baseNames.put(nip + ":" + code.getCode(), code.getName())));
        return page.stream()
                .map(invoice -> {
                    KsefInvoiceEntry entry = marked.get(invoice.getId());
                    return mapper.toSummary(invoice, entry,
                            documentsOf(storeId, deliveries.getOrDefault(normalized(invoice.getInvoiceNumber()),
                                    List.of()).stream()
                                    .filter(document -> sameSupplier.matches(document, invoice.getSellerNip()))
                                    .toList(), linked.getOrDefault(invoice.getId(), List.of())),
                            skipped.contains(invoice.getSellerNip()),
                            entry != null ? storeNames.get(entry.getId().storeId()) : null,
                            invoice.getBaseSupplierCode() == null ? null : baseNames.get(invoice.getNip() + ":"
                                    + KsefBaseSupplierCode.normalize(invoice.getBaseSupplierCode())));
                })
                .toList();
    }

    /** Sklepy firmy (z połączeniem z tym samym NIP-em), zawsze z bieżącym. */
    private List<UUID> companyStores(UUID storeId) {
        List<UUID> result = new ArrayList<>(List.of(storeId));
        connections.findById(storeId).ifPresent(connection -> connections.findStoreIdsByNip(connection.getNip())
                .stream().filter(id -> !id.equals(storeId)).forEach(result::add));
        return result;
    }

    private static String storeLabel(Store store) {
        return store.getNumber() + " · " + store.getName();
    }

    /**
     * Przyjęcia z numerem faktury, potem dokumenty przypięte ręcznie (bez powtórzeń); dokumenty bieżącego sklepu przed
     * dokumentami innych sklepów firmy.
     */
    private static List<KsefInvoiceSummary.Delivery> documentsOf(UUID storeId, List<Document> byNumber,
            List<Document> linked) {
        List<KsefInvoiceSummary.Delivery> result = new ArrayList<>();
        for (Document document : byNumber) {
            result.add(delivery(document, false));
        }
        for (Document document : linked) {
            if (result.stream().noneMatch(delivery -> delivery.id().equals(document.getId()))) {
                result.add(delivery(document, true));
            }
        }
        result.sort(Comparator.comparing(delivery -> !delivery.storeId().equals(storeId)));
        return result;
    }

    private static KsefInvoiceSummary.Delivery delivery(Document document, boolean linked) {
        return new KsefInvoiceSummary.Delivery(document.getId(), document.getType().name(),
                document.getType().singular(), document.getNumber(), linked, document.getStore().getId(),
                storeLabel(document.getStore()));
    }

    /**
     * Przyjęcie PZ sklepu firmy z tą fakturą (z jej numerem albo przypięte) - do pobrania bonu dostawy z innego sklepu
     * tej samej firmy. Zwraca id sklepu przyjęcia.
     */
    @Transactional(readOnly = true)
    public UUID companyDeliveryStore(UUID storeId, UUID invoiceId, UUID documentId) {
        KsefInvoice invoice = visible(storeId, invoiceId);
        return summaries(storeId, List.of(invoice)).getFirst().deliveries().stream()
                .filter(delivery -> delivery.id().equals(documentId) && delivery.type().equals("PZ"))
                .map(KsefInvoiceSummary.Delivery::storeId)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przyjęcia tej faktury"));
    }

    /** Faktury o podanych id (z {@link #ids}) jako wiersze listy, w tej samej kolejności. */
    @Transactional(readOnly = true)
    public List<KsefInvoiceSummary> summariesOf(UUID storeId, List<UUID> ids) {
        Map<UUID, KsefInvoice> found = invoices.findAllById(ids).stream()
                .collect(Collectors.toMap(KsefInvoice::getId, Function.identity()));
        return summaries(storeId, ids.stream().map(found::get).filter(Objects::nonNull).toList());
    }

    /** Jedna faktura po zmianie (np. przypięciu dokumentu) - w formie wiersza listy. */
    @Transactional(readOnly = true)
    public KsefInvoiceSummary summary(UUID storeId, UUID id) {
        return summaries(storeId, List.of(visible(storeId, id))).getFirst();
    }

    /**
     * Faktura sprzedawcy o tym numerze (bez względu na wielkość liter) widoczna w sklepie; brak połączenia, faktury
     * albo faktura z cudzym IDWew = pusto.
     */
    @Transactional(readOnly = true)
    public Optional<KsefInvoiceSummary> findVisible(UUID storeId, String sellerNip, String invoiceNumber) {
        String nip = connections.findById(storeId).map(KsefConnection::getNip).orElse(null);
        if (nip == null || sellerNip == null || invoiceNumber == null) {
            return Optional.empty();
        }
        Set<String> own = ownInternalIds(storeId);
        return invoices.findBySellerAndNumber(nip, sellerNip, normalized(LatinText.of(invoiceNumber.strip()))).stream()
                .filter(invoice -> KsefInvoiceSearch.visibleInStore(invoice, own)).findFirst()
                .map(invoice -> summaries(storeId, List.of(invoice)).getFirst());
    }

    /** Zakres listy: IDWew sklepu i ulice z numerem sklepów firmy (do faktur bez IDWew rozpoznawanych po adresie). */
    private KsefInvoiceSearch.Scope scope(UUID storeId, String nip) {
        Map<UUID, String> keys = new HashMap<>();
        for (Store store : stores.findAllById(connections.findStoreIdsByNip(nip))) {
            String key = DeliveryAddress.storeKey(store.getAddress());
            if (key != null) {
                keys.put(store.getId(), key);
            }
        }
        return new KsefInvoiceSearch.Scope(storeId, nip, ownInternalIds(storeId), keys.get(storeId),
                Set.copyOf(keys.values()));
    }

    /**
     * Faktury z listy widoczne w sklepie: bez IDWew albo z IDWew sklepu. Faktura z IDWew innego sklepu firmy (ten sam
     * NIP nabywcy) jest dla tamtego sklepu i tu kończy się „Nie znaleziono faktury”.
     */
    public List<KsefInvoice> visibleInStore(UUID storeId, List<KsefInvoice> found) {
        if (found.isEmpty()) {
            return found;
        }
        Set<String> own = ownInternalIds(storeId);
        return found.stream().filter(invoice -> KsefInvoiceSearch.visibleInStore(invoice, own)).toList();
    }

    /** Sklep firmy, dla którego jest faktura; {@code label} „10023 · nazwa”. */
    public record BuyerStore(UUID id, String label) {
    }

    /**
     * Sklep firmy z adresu dostawy faktury (baza podaje go na refakturach, IDWew nie). Tylko gdy pasuje dokładnie jeden
     * sklep; faktura bez rozpoznanego adresu nie trafia do wyniku. Wynik: id faktury → sklep.
     */
    @Transactional(readOnly = true)
    public Map<UUID, BuyerStore> buyerStores(UUID storeId, List<KsefInvoice> found) {
        Map<UUID, BuyerStore> result = new HashMap<>();
        if (found.stream().allMatch(invoice -> invoice.getDeliveryAddress() == null)) {
            return result;
        }
        List<Store> company = stores.findAllById(companyStores(storeId));
        for (KsefInvoice invoice : found) {
            List<Store> matching = company.stream().filter(store -> DeliveryAddress.matches(
                    invoice.getDeliveryAddress(), DeliveryAddress.storeKey(store.getAddress()))).toList();
            if (matching.size() == 1) {
                result.put(invoice.getId(),
                        new BuyerStore(matching.getFirst().getId(), storeLabel(matching.getFirst())));
            }
        }
        return result;
    }

    private Set<String> ownInternalIds(UUID storeId) {
        return internalIds.findActive(storeId).stream().map(KsefInternalId::getInternalId)
                .collect(Collectors.toSet());
    }

    private static String normalized(String number) {
        return number.toUpperCase(Locale.ROOT);
    }
}
