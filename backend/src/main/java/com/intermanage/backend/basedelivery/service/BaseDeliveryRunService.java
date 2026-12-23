package com.intermanage.backend.basedelivery.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.component.ProductFileMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.basedelivery.component.BaseDifferences;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryRunResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliverySummary;
import com.intermanage.backend.basedelivery.dto.BaseReceivingResponse;
import com.intermanage.backend.basedelivery.dto.TemporaryNoteResponse;
import com.intermanage.backend.basedelivery.entity.BaseDeliveryRun;
import com.intermanage.backend.basedelivery.entity.BasePortalFetch;
import com.intermanage.backend.basedelivery.mapper.BaseDeliveryMapper;
import com.intermanage.backend.basedelivery.repository.BaseDeliveryRunRepository;
import com.intermanage.backend.basedelivery.repository.BasePortalFetchRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.produce.service.ProduceService;
import com.intermanage.backend.salefix.component.SaleFixMacro;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * „Wprowadź całą dostawę” z bazy bez człowieka. Start: mięso pakowane (rejon {@value #MEAT_REGION}) dostaje ceny
 * z dokumentu (Cena BL, C_Publi) plikiem zmiany cen, który wczytuje makro zmian cen, a artykuły w trwającej promocji
 * makrem ceny zwykłej; warzywa (rejon 14) trafiają do Kontroli cen zakupów świeżych. Potem po kolei: CADBEZP nowych
 * artykułów (spożywka na dostawcę {@value #BASE_SUPPLIER}, alkohol na 88110) wczytany makrem, kaucje i Przejście na
 * kasy na kartach artykułów ({@link BaseCardService}, gdy jest co poprawić), zbierz brakujące
 * ITM8 (bez bonu w Obsłudze BL bazy: plik dostawy dla programu sklepu i zbieranie jeszcze raz), uzupełnij ITM8 (gdy
 * były kody), integracja bonów z zapisem bonów Excel; serwer liczy różnice ({@link BaseDifferences}) i bez nich od razu
 * zakańcza dostawy. Różnice, braki bonów albo błąd makra zatrzymują przebieg z opisem: dalej decyduje człowiek w oknie
 * „Wprowadź dostawę” („Wznów” powtarza makro etapu, na którym przebieg stanął).
 * <p>
 * Automat ({@link AgentFeature#BASE_DELIVERY_MACRO}): bon pobrany w tle czeka w kolejce sklepu i startuje sam, gdy
 * w sklepie nie trwa żaden przebieg i pracuje jakiś komputer z agentem (bon z nocy rusza rano, po włączeniu komputera,
 * z cenami i kartoteką z tej chwili); kolejny bon rusza po końcu poprzedniego (także zatrzymanego na różnicach).
 */
@Service
public class BaseDeliveryRunService {

    static final String MEAT_REGION = "26";
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    private static final String BASE_SUPPLIER = "538";
    private static final String PRODUCT_FILE_LABEL = "Nowe artykuły";
    /** Łączna wartość różnic (zł netto), poniżej której automat kończy dostawę bez zatrzymania. */
    static final BigDecimal SMALL_DIFFERENCES_LIMIT = BigDecimal.ONE;
    private static final String SMALL_DIFFERENCES = "Drobne różnice poniżej 1 zł (";
    static final String NOTE_FILE_FOLDER = "base-delivery-note-file";
    private static final String NOTE_FILE_LABEL = "Plik dostawy dla programu sklepu";
    /** Początek błędu „Zbierz brakujące ITM8”, gdy w Obsłudze BL bazy nie ma żadnego pliku bonu ({@code Itm8Macro}). */
    static final String NO_BL_FILE = "W Obsłudze BL bazy nie ma pliku bonu";
    private static final String AUTO_LOGIN = "automat";

    private static final Logger log = LoggerFactory.getLogger(BaseDeliveryRunService.class);

    private final BaseDeliveryRunRepository runs;
    private final BaseDeliveryService deliveries;
    private final BaseReceivingService receiving;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final ProduceService produce;
    private final DataEntryPriceControlService priceControl;
    private final StoreFileQueueService fileQueue;
    private final AppUserRepository users;
    private final SupplierRepository suppliers;
    private final BaseDeliveryMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final BasePortalFetchRepository fetches;
    private final StoreAgentFeatureService features;
    private final DataEntryProductFileService productFiles;
    private final StoreFileQueueRepository fileQueueItems;
    private final DocumentRepository documents;
    private final TransactionTemplate separate;
    private final BaseCardService cards;
    private final Map<UUID, Object> starting = new java.util.concurrent.ConcurrentHashMap<>();

    public BaseDeliveryRunService(BaseDeliveryRunRepository runs, BaseDeliveryService deliveries,
            BaseReceivingService receiving, AgentMacroService macros, AgentMacroJobRepository jobs,
            ProduceService produce, DataEntryPriceControlService priceControl, StoreFileQueueService fileQueue,
            AppUserRepository users, SupplierRepository suppliers, BaseDeliveryMapper mapper, JsonMapper json,
            TransactionTemplate transaction, BasePortalFetchRepository fetches, StoreAgentFeatureService features,
            DataEntryProductFileService productFiles, StoreFileQueueRepository fileQueueItems,
            DocumentRepository documents, BaseCardService cards) {
        this.runs = runs;
        this.deliveries = deliveries;
        this.receiving = receiving;
        this.macros = macros;
        this.jobs = jobs;
        this.produce = produce;
        this.priceControl = priceControl;
        this.fileQueue = fileQueue;
        this.users = users;
        this.suppliers = suppliers;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
        this.fetches = fetches;
        this.features = features;
        this.productFiles = productFiles;
        this.fileQueueItems = fileQueueItems;
        this.documents = documents;
        this.cards = cards;
        this.separate = new TransactionTemplate(transaction.getTransactionManager());
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Ostatni przebieg dostawy albo {@code null}. */
    public BaseDeliveryRunResponse get(UUID storeId, UUID deliveryId) {
        return transaction.execute(status -> runs.findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(storeId,
                deliveryId).map(this::response).orElse(null));
    }

    /**
     * Start (albo wznowienie przebiegu, który stanął) przez osobę. Pierwszy przebieg dostawy zmienia ceny mięsa,
     * dodaje warzywa i wczytuje nowe artykuły; wznowienie powtarza tylko makra. Bon, którego pliki już weszły do
     * zamówień, zaczyna od integracji (makro powtarza się bez szkody i pobiera bony Excel), bo zbieranie ITM8 nie
     * znalazłoby pliku.
     */
    public BaseDeliveryRunResponse start(UUID storeId, UUID deliveryId, UUID userId) {
        AppUser user = users.findById(userId).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
        return transaction.execute(status -> response(begin(storeId, deliveryId, user)));
    }

    /** Ręczne „Oznacz jako zakończoną”; w trakcie przebiegu nie, bo jego makra dalej zmieniałyby dostawę. */
    public BaseDeliverySummary complete(UUID storeId, UUID deliveryId, UUID userId) {
        return transaction.execute(status -> {
            if (runs.findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(storeId, deliveryId)
                    .filter(run -> run.getStatus() == BaseDeliveryRun.Status.RUNNING).isPresent()) {
                throw ApiException.conflict("Dostawa jest teraz wprowadzana na komputerze sklepu. Poczekaj na koniec "
                        + "albo anuluj makro");
            }
            return deliveries.complete(storeId, deliveryId, userId);
        });
    }

    private BaseDeliveryRun begin(UUID storeId, UUID deliveryId, AppUser user) {
        BaseDeliveryResponse delivery = deliveries.get(storeId, deliveryId);
        requireOpen(delivery);
        BaseDeliveryRun last = runs.findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(storeId, deliveryId)
                .orElse(null);
        if (last != null && last.getStatus() == BaseDeliveryRun.Status.RUNNING) {
            throw ApiException.conflict("Dostawa jest już wprowadzana na komputerze sklepu");
        }
        BaseReceivingResponse state = receiving.get(storeId, deliveryId);
        List<BaseReceivingResponse.Supplier> withOrder = state.suppliers().stream()
                .filter(supplier -> supplier.order() != null).toList();
        if (!withOrder.isEmpty() && withOrder.stream().allMatch(supplier -> supplier.order().closedAt() != null)) {
            throw ApiException.conflict("Dostawa " + delivery.number() + " jest już zakończona w Mercalys");
        }
        UUID userId = user == null ? null : user.getId();
        boolean first = last == null;
        BaseDeliveryRun run = last != null && last.getStatus() != BaseDeliveryRun.Status.DONE ? last
                : runs.save(new BaseDeliveryRun(storeId, deliveryId, delivery.number(), user, user == null));
        // Uzupełnianie ITM8 po błędzie też zaczyna od zbierania: kody bierze się z Mercalys od nowa.
        BaseDeliveryRun.Stage stage = withOrder.isEmpty() ? BaseDeliveryRun.Stage.COLLECT
                : BaseDeliveryRun.Stage.RECEIVE;
        List<ProductFileRequest> articles = stage == BaseDeliveryRun.Stage.COLLECT
                ? newArticles(storeId, delivery) : List.of();
        if (articles.isEmpty()) {
            if (stage == BaseDeliveryRun.Stage.COLLECT) {
                stage = stageAfterArticles(storeId, delivery);
            }
            // Najpierw makro: przy wyłączonych makrach z przeglądarki nic się nie zmienia (ceny też nie).
            AgentMacroApi.Job job = job(storeId, deliveryId, stage, List.of(), userId);
            run.running(stage, job.id(), null);
        } else {
            requireArticleMacro(storeId);
            List<UUID> files = new ArrayList<>();
            int count = 0;
            for (ProductFileRequest request : articles) {
                DataEntryService.ExportFile file = productFiles.file(storeId, request);
                files.add(fileQueue.add(storeId, DefaultFolders.PRODUCT_FILE, PRODUCT_FILE_LABEL,
                        "dostawa-z-bazy:" + deliveryId, "Nowe artykuły · bon " + delivery.number(), file.fileName(),
                        file.content(), userId).id());
                count += request.rows().size();
            }
            run.waiting(BaseDeliveryRun.Stage.ARTICLES, files, "Nowe artykuły: " + count);
        }
        if (first) {
            int[] meat = meatPrices(storeId, delivery, userId);
            int vegetables = produce.addFromBase(storeId, delivery, userId);
            run.prices(meat[0], meat[1], vegetables);
        }
        return runs.saveAndFlush(run);
    }

    /** Dostawy oznaczonej jako zakończona makra nie ruszają, dopóki ktoś nie cofnie oznaczenia. */
    private static void requireOpen(BaseDeliveryResponse delivery) {
        if (delivery.completedAt() != null) {
            throw ApiException.conflict("Dostawa " + delivery.number() + " jest już zakończona");
        }
    }

    // ---------- automat

    /** Bon pobrany w tle przy włączonym automacie: do kolejki sklepu ({@link BaseDeliveryPortalService}). */
    public record AutoQueued(UUID storeId) {
    }

    @EventListener
    public void onAutoQueued(AutoQueued event) {
        startNextLater(event.storeId());
    }

    /** Komputer sklepu się włączył albo zwolnił: bony pobrane, gdy żaden nie pracował, mogą ruszyć. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onComputerFree(AgentMacroService.ComputerFree event) {
        startNextLater(event.storeId());
    }

    private void startNextLater(UUID storeId) {
        Thread.ofVirtual().name("base-run-next-" + storeId).start(() -> {
            try {
                startNext(storeId);
            } catch (RuntimeException e) {
                log.warn("Kolejka dostaw z bazy sklepu {}", storeId, e);
            }
        });
    }

    /**
     * Następny bon z kolejki automatu, gdy w sklepie nie trwa żaden przebieg i pracuje jakiś komputer (bez niego bon
     * czeka w kolejce do {@link AgentMacroService.ComputerFree}). Bon, którego nie da się zacząć (np. już
     * zakończony w Mercalys), wypada z kolejki z opisem, a automat bierze kolejny. Zwraca, czy coś ruszyło.
     */
    public boolean startNext(UUID storeId) {
        // Jeden start naraz w sklepie: dwa zdarzenia w tej samej chwili zaczęłyby dwie dostawy.
        synchronized (starting.computeIfAbsent(storeId, id -> new Object())) {
            while (true) {
                BasePortalFetch next = transaction.execute(status -> features.isOn(storeId,
                        AgentFeature.BASE_DELIVERY_MACRO) && macros.anyComputerOn(storeId)
                        && !runs.existsByStoreIdAndStatus(storeId, BaseDeliveryRun.Status.RUNNING)
                                ? fetches.findNextAutoRun(storeId).orElse(null) : null);
                if (next == null) {
                    return false;
                }
                try {
                    // Osobna transakcja: nieudany start nie zostawia przebiegu ani plików.
                    transaction.executeWithoutResult(status -> begin(storeId, next.getDeliveryId(), null));
                    log.info("Dostawa z bazy {} sklepu {}: automat zaczął wprowadzanie", next.getNumber(), storeId);
                    return true;
                } catch (ApiException e) {
                    transaction.executeWithoutResult(status -> fetches.findById(next.getId())
                            .ifPresent(fetch -> fetch.autoSkipped(e.getMessage())));
                    log.info("Dostawa z bazy {} sklepu {}: automat pominął: {}", next.getNumber(), storeId,
                            e.getMessage());
                }
            }
        }
    }

    /** Makro etapu w imieniu osoby, która zaczęła przebieg. */
    private AgentMacroApi.Job job(UUID storeId, UUID deliveryId, BaseDeliveryRun.Stage stage, List<String> codes,
            UUID userId) {
        return switch (stage) {
            case CARDS -> {
                BaseDeliveryResponse delivery = deliveries.get(storeId, deliveryId);
                BaseCardService.Cards items = cards.cards(storeId, delivery);
                if (items.isEmpty()) {
                    throw ApiException.conflict("Karty artykułów bonu " + delivery.number() + " nie wymagają zmian");
                }
                yield macros.baseCards(storeId, delivery.number(), items.macro(), items.size(), userId);
            }
            case COLLECT -> macros.itm8Collect(storeId, new AgentMacroApi.Itm8CollectRequest(deliveryId, null), userId);
            case APPLY -> macros.itm8Apply(storeId, new AgentMacroApi.Itm8ApplyRequest(deliveryId, codes, null),
                    userId);
            case RECEIVE -> macros.baseReceive(storeId, new AgentMacroApi.BaseDeliveryRequest(deliveryId, null), userId);
            case CLOSE -> macros.baseClose(storeId, new AgentMacroApi.BaseDeliveryRequest(deliveryId, null), userId);
            case ARTICLES, NOTE_FILE, DONE -> throw new IllegalStateException("Etap bez makra: " + stage);
        };
    }

    // ---------- mięso

    /**
     * Mięso pakowane dostawy (artykuły z kartoteki, które przyjechały) z ceną sprzedaży inną niż Cena BL: bez promocji
     * plik zmiany cen (z cenówkami), w trwającej promocji makro ceny zwykłej. Zwraca {plikiem, makrem}.
     */
    private int[] meatPrices(UUID storeId, BaseDeliveryResponse delivery, UUID userId) {
        record Meat(String ean, String itm8, BigDecimal price, BigDecimal vat, boolean promo) {
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<String, Meat> items = new LinkedHashMap<>();
        for (BaseDeliveryLineResponse line : delivery.lines()) {
            CatalogProduct product = line.product();
            if (product == null || product.draft() || product.itm8() == null || items.containsKey(product.itm8())
                    || !ProduceService.inRegion(MEAT_REGION, line.regionCode(), product.subfamilyCode())
                    || line.quantity() == null || line.quantity().signum() == 0
                    || line.retailPrice() == null || line.retailPrice().signum() <= 0) {
                continue;
            }
            boolean promo = product.promoPrice() != null && product.promoTo() != null
                    && !product.promoTo().isBefore(today);
            if (!promo && product.salePrice() != null && product.salePrice().compareTo(line.retailPrice()) == 0) {
                continue;
            }
            String ean = product.catalogEan() != null ? product.catalogEan() : line.ean();
            if (ean == null || ean.isBlank()) {
                continue;
            }
            items.put(product.itm8(), new Meat(ean, product.itm8(), line.retailPrice(),
                    product.catalogVat() != null ? product.catalogVat() : line.vatRate(), promo));
        }
        List<Meat> byFile = items.values().stream().filter(item -> !item.promo()).toList();
        List<Meat> byMacro = items.values().stream().filter(Meat::promo).toList();
        if (!byMacro.isEmpty()) {
            macros.regularPrices(storeId, "Ceny zwykłe w promocji · mięso z bazy, bon " + delivery.number() + " ("
                    + byMacro.size() + ")", RegularPriceMacro.build(byMacro.stream()
                            .map(item -> new RegularPriceMacro.Item(item.ean(), item.itm8(), item.price(),
                                    RegularPriceMacro.vatCode(item.vat())))
                            .toList(), today), byMacro.size(), userId);
        }
        if (!byFile.isEmpty()) {
            UUID supplierId = supplier(storeId, BASE_SUPPLIER).map(Supplier::getId).orElse(null);
            DataEntryPriceControlFile file = priceControl.generate(storeId, new PriceControlRequest(supplierId, null,
                    delivery.number(), byFile.stream().map(item -> new PriceControlRequest.Row(item.ean(),
                            item.price())).toList()), userId, login(userId));
            fileQueue.add(storeId, DefaultFolders.PROTO, PROTO_LABEL, "dostawa-z-bazy:" + delivery.id(),
                    "Mięso z bazy · bon " + delivery.number(), file.getFileName(), file.getContent(), userId);
        }
        return new int[] { byFile.size(), byMacro.size() };
    }

    private String login(UUID userId) {
        return userId == null ? AUTO_LOGIN : users.findById(userId).map(AppUser::getUsername).orElse(AUTO_LOGIN);
    }

    private Optional<Supplier> supplier(UUID storeId, String code) {
        return suppliers.findImported(storeId).stream()
                .filter(supplier -> supplier.getCode() != null
                        && code.equals(supplier.getCode().strip().replaceFirst("^0+(?=.)", "")))
                .findFirst();
    }

    // ---------- nowe artykuły

    /**
     * Nowe artykuły całego dokumentu (bez artykułu w kartotece i bez szkicu), po jednym na ITM8, jak „Dodaj nowe
     * artykuły” w dostawie z bazy ({@code newArticlesBySupplier} we froncie): osobny CADBEZP na dostawcę, spożywka na
     * {@value #BASE_SUPPLIER}, alkohol na 88110. Kod wewnętrzny (EAN-13 od 2) i linia bez EAN-u nie są nowe, poza
     * towarem na wagę, którego kodu sklep nie ma ({@code newScaleEan}, od 22.12.2026: 298861 kurczak na płasko).
     */
    private List<ProductFileRequest> newArticles(UUID storeId, BaseDeliveryResponse delivery) {
        Map<String, List<ProductFileRequest.Row>> bySupplier = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (BaseDeliveryLineResponse line : delivery.lines()) {
            if (line.product() != null || line.newScaleEan() == null && !newArticle(line.ean())
                    || !seen.add(line.itm8()) || line.newScaleEan() != null && !seen.add(line.newScaleEan())) {
                continue;
            }
            String supplier = line.supplierCode() == null ? BASE_SUPPLIER
                    : line.supplierCode().strip().replaceFirst("^0+(?=.)", "");
            bySupplier.computeIfAbsent(supplier, key -> new ArrayList<>()).add(articleRow(line));
        }
        List<ProductFileRequest> requests = new ArrayList<>();
        bySupplier.forEach((code, rows) -> {
            Supplier supplier = supplier(storeId, code).orElseThrow(() -> ApiException.conflict("Nowe artykuły "
                    + "z bonu " + delivery.number() + " idą na dostawcę " + code + ", a nie ma go na liście dostawców "
                    + "sklepu. Wgraj listę dostawców albo dodaj nowe artykuły ręcznie"));
            requests.add(new ProductFileRequest(supplier.getId(), null, supplier.getName(), delivery.number(), rows));
        });
        return requests;
    }

    static boolean newArticle(String ean) {
        String digits = ean == null ? "" : ean.replaceAll("\\D", "");
        return !digits.replaceFirst("^0+", "").isEmpty() && !(digits.length() == 13 && digits.startsWith("2"));
    }

    /** Wiersz CADBEZP z linii dokumentu, jak {@code rowFromBaseLine} + {@code productFileRow} we froncie. */
    private static ProductFileRequest.Row articleRow(BaseDeliveryLineResponse line) {
        String unit = switch (line.saleUnit() == null ? "" : line.saleUnit().strip()) {
            case "K" -> "kg";
            case "L" -> "L";
            default -> "szt.";
        };
        // Towar na wagę ma cenę za kg: zawartość 1, a nie waga kartonu z bonu (8 kg).
        BigDecimal content = "szt.".equals(unit) || line.newScaleEan() != null || line.saleContent() == null ? BigDecimal.ONE : line.saleContent();
        String subfamily = line.regionCode() != null && line.familyCode() != null && line.subfamilyCode() != null
                ? line.regionCode() + line.familyCode() + line.subfamilyCode() : null;
        return new ProductFileRequest.Row(line.newScaleEan() != null ? line.newScaleEan() : line.ean(), cut(line.name(), 500), cut(line.brand(), 100), unit, content,
                line.purchasePrice(), line.vatRate(), line.retailPrice(), subfamily, cut(line.itm8(), 50),
                cut(line.cn(), 20), line.pack());
    }

    private static String cut(String text, int max) {
        return text == null || text.isBlank() ? null : text.length() > max ? text.substring(0, max) : text;
    }

    /** CADBEZP wczytuje makro po zapisie przez agenta: bez tego przebieg czekałby bez końca. */
    private void requireArticleMacro(UUID storeId) {
        if (!features.isOn(storeId, AgentFeature.FILE_SAVING)
                || !features.isOn(storeId, AgentFeature.PRODUCT_FILE_MACRO)
                || !macros.anyPlayer(storeId, ProductFileMacro.PLAYER_MINOR)) {
            throw ApiException.conflict("Dostawa ma nowe artykuły, a komputer sklepu ich sam nie wczyta (włącz "
                    + "zapis plików i wczytywanie nowych artykułów w Ustawieniach sklepu → Agent sklepu albo dodaj "
                    + "je ręcznie przyciskiem „Dodaj nowe artykuły”)");
        }
    }

    /** Koniec makra nowych artykułów: przebiegi, których pliki wczytało, idą do zbierania ITM8. */
    private void afterArticles(AgentMacroService.MacroEnded event) {
        transaction.executeWithoutResult(status -> {
            Set<UUID> loaded = new HashSet<>();
            fileQueueItems.findMacroFiles(event.jobId()).forEach(file -> loaded.add(file.getId()));
            for (BaseDeliveryRun run : runs.findByStoreIdAndStatusAndStage(event.storeId(),
                    BaseDeliveryRun.Status.RUNNING, BaseDeliveryRun.Stage.ARTICLES)) {
                List<UUID> mine = run.getWaitingFiles().stream().filter(loaded::contains).toList();
                if (mine.isEmpty()) {
                    continue;
                }
                if (event.status() != AgentMacroStatus.DONE) {
                    String reason = jobs.findById(event.jobId()).map(AgentMacroJob::getResultMessage)
                            .filter(text -> !text.isBlank()).map(String::strip).orElse(statusText(event.status()));
                    run.failed(stageName(BaseDeliveryRun.Stage.ARTICLES) + ": " + reason);
                    continue;
                }
                boolean more = false;
                for (UUID file : mine) {
                    more = run.fileReady(file);
                }
                if (!more) {
                    toStage(run, stageAfterArticles(run.getStoreId(), deliveries.get(run.getStoreId(),
                            run.getDeliveryId())), List.of(), "Nowe artykuły wczytane");
                }
            }
        });
    }

    // ---------- karty artykułów

    /**
     * Etap po nowych artykułach: kaucje i Przejście na kasy, gdy jakaś karta tego wymaga, inaczej od razu zbieranie
     * ITM8. Karty przed integracją, bo kaucja z karty liczy się w przyjęciu.
     */
    private BaseDeliveryRun.Stage stageAfterArticles(UUID storeId, BaseDeliveryResponse delivery) {
        return cards.cards(storeId, delivery).isEmpty() ? BaseDeliveryRun.Stage.COLLECT : BaseDeliveryRun.Stage.CARDS;
    }

    /**
     * Opis po makrze kart: kaucje przechodzą całe albo makro staje, a przejście na kasy zostawia przy każdym artykule
     * „Ustawiono”, „Bez zmian” albo „Pominięto” (te do poprawy ręcznie, lista w wyniku makra).
     */
    private static String cardsMessage(AgentMacroJob job) {
        String deposits = job.getMacro() == null ? "" : job.getMacro().lines()
                .filter(line -> line.startsWith("# Kaucje: ")).findFirst()
                .map(line -> "kaucje " + line.substring("# Kaucje: ".length()).strip() + ", ").orElse("");
        Map<String, SaleFixMacro.Outcome> outcomes = SaleFixMacro.outcomes(job.getResultMessage());
        long set = outcomes.values().stream().filter(outcome -> !outcome.changes().isEmpty()).count();
        long skipped = outcomes.values().stream().filter(outcome -> !outcome.problems().isEmpty()).count();
        return "Karty artykułów: " + deposits + "odblokowane na kasie " + set + (skipped == 0 ? ""
                : ", do poprawy ręcznie " + skipped + " (lista w wyniku makra kaucji i przejścia na kasy)");
    }

    // ---------- plik dostawy

    /**
     * „Zbierz brakujące ITM8” nie znalazło w Obsłudze BL bazy żadnego pliku bonu: plik dostawy (jak przycisk „Plik
     * dostawy”) dla każdego dostawcy dokumentu, a po zapisie przez agenta zbieranie jeszcze raz. Raz na przebieg; bon,
     * który już jest w programie sklepu (przyjęcie PZ z tym numerem), staje, bo plik dałby drugą dostawę.
     */
    private boolean noteFiles(BaseDeliveryRun run, String reason) {
        if (run.isNoteFilesSent() || reason == null || !reason.contains(NO_BL_FILE)) {
            return false;
        }
        String number = run.getBonNumber();
        List<String> numbers = List.of(number.toUpperCase(), number.replaceFirst("^0+(?=.)", "").toUpperCase());
        if (!documents.findDeliveriesBySupplierDocument(run.getStoreId(), numbers).isEmpty()) {
            run.stopped("W Obsłudze BL bazy nie ma bonu, a raport dokumentów ma już przyjęcie z tym numerem. Sprawdź "
                    + "dostawę w Mercalys", null);
            return true;
        }
        if (!features.isOn(run.getStoreId(), AgentFeature.FILE_SAVING)) {
            run.stopped("W Obsłudze BL bazy nie ma bonu. Zapisz „Plik dostawy” w dostawie z bazy i kliknij „Wznów”",
                    null);
            return true;
        }
        BaseDeliveryResponse delivery = deliveries.get(run.getStoreId(), run.getDeliveryId());
        Set<String> codes = new java.util.LinkedHashSet<>();
        delivery.lines().forEach(line -> codes.add(line.supplierCode() == null ? BASE_SUPPLIER
                : line.supplierCode().strip().replaceFirst("^0+(?=.)", "")));
        UUID userId = run.getStartedBy() == null ? null : run.getStartedBy().getId();
        List<UUID> files = new ArrayList<>();
        for (String code : codes) {
            var file = deliveries.noteFile(run.getStoreId(), run.getDeliveryId(), code);
            files.add(fileQueue.add(run.getStoreId(), NOTE_FILE_FOLDER, NOTE_FILE_LABEL,
                    "dostawa-z-bazy:" + run.getDeliveryId(), "Plik dostawy · bon " + number, file.fileName(),
                    file.content(), userId).id());
        }
        run.waiting(BaseDeliveryRun.Stage.NOTE_FILE, files, "W Obsłudze BL bazy nie było bonu: plik dostawy dla "
                + "programu sklepu, potem zbieranie ITM8 jeszcze raz");
        return true;
    }

    /** Agent zapisał plik, na który czeka przebieg (plik dostawy): po ostatnim zbieranie ITM8 jeszcze raz. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterFileSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (!NOTE_FILE_FOLDER.equals(event.folderKey())) {
            return;
        }
        Thread.ofVirtual().name("base-run-file-" + event.id()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> runs.findByStoreIdAndStatusAndStage(event.storeId(),
                        BaseDeliveryRun.Status.RUNNING, BaseDeliveryRun.Stage.NOTE_FILE).stream()
                        .filter(run -> run.getWaitingFiles().contains(event.id()))
                        .forEach(run -> {
                            if (!run.fileReady(event.id())) {
                                toStage(run, BaseDeliveryRun.Stage.COLLECT, List.of(), "Plik dostawy zapisany");
                            }
                        }));
            } catch (RuntimeException e) {
                log.warn("Wprowadź całą dostawę po zapisie pliku {}", event.id(), e);
            }
        });
    }

    /**
     * Kolejne makro przebiegu; błąd zlecenia zatrzymuje przebieg. Zlecenie we własnej transakcji: odrzucone w trwającej
     * oznaczyłoby ją do wycofania i przebieg zostałby na etapie, który już minął.
     */
    private void toStage(BaseDeliveryRun run, BaseDeliveryRun.Stage stage, List<String> codes, String message) {
        UUID userId = run.getStartedBy() == null ? null : run.getStartedBy().getId();
        try {
            UUID jobId = separate.execute(status -> job(run.getStoreId(), run.getDeliveryId(), stage, codes, userId)
                    .id());
            run.running(stage, jobId, message);
        } catch (ApiException e) {
            run.failed(stageName(stage) + ": " + e.getMessage());
        }
    }

    // ---------- kolejne makra

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.ITM8_COLLECT && event.kind() != AgentMacroKind.ITM8_APPLY
                && event.kind() != AgentMacroKind.BASE_CARDS
                && event.kind() != AgentMacroKind.BASE_RECEIVE && event.kind() != AgentMacroKind.BASE_CLOSE
                && event.kind() != AgentMacroKind.PRODUCT_FILES) {
            return;
        }
        Thread.ofVirtual().name("base-run-" + event.jobId()).start(() -> {
            try {
                if (event.kind() == AgentMacroKind.PRODUCT_FILES) {
                    afterArticles(event);
                } else {
                    ended(event);
                }
            } catch (RuntimeException e) {
                log.warn("Wprowadź całą dostawę po makrze {}", event.jobId(), e);
            }
            // Przebieg, który właśnie się skończył albo stanął, zwalnia kolejkę automatu.
            try {
                startNext(event.storeId());
            } catch (RuntimeException e) {
                log.warn("Kolejka dostaw z bazy sklepu {}", event.storeId(), e);
            }
        });
    }

    void ended(AgentMacroService.MacroEnded event) {
        transaction.executeWithoutResult(status -> {
            AgentMacroJob job = jobs.findById(event.jobId()).orElse(null);
            if (job == null) {
                return;
            }
            BaseDeliveryRun run = runs.findByJobId(event.jobId())
                    .filter(found -> found.getStatus() == BaseDeliveryRun.Status.RUNNING).orElse(null);
            if (run == null) {
                // Zakończenie z okna przez człowieka domyka przebieg, który stanął na różnicach.
                if (event.kind() == AgentMacroKind.BASE_CLOSE && event.status() == AgentMacroStatus.DONE
                        && job.getReference() != null) {
                    runs.findStuck(event.storeId(), job.getReference())
                            .forEach(stuck -> stuck.done("Dostawę zakończono z okna „Wprowadź dostawę”"));
                }
                return;
            }
            advance(run, job, event.status());
        });
    }

    private void advance(BaseDeliveryRun run, AgentMacroJob job, AgentMacroStatus status) {
        UUID storeId = run.getStoreId();
        UUID userId = run.getStartedBy() == null ? null : run.getStartedBy().getId();
        if (status != AgentMacroStatus.DONE) {
            String reason = job.getResultMessage() == null || job.getResultMessage().isBlank()
                    ? statusText(status) : job.getResultMessage().strip();
            if (run.getStage() == BaseDeliveryRun.Stage.COLLECT && status == AgentMacroStatus.FAILED
                    && noteFiles(run, reason)) {
                return;
            }
            run.failed(stageName(run.getStage()) + ": " + reason);
            return;
        }
        try {
            switch (run.getStage()) {
                case CARDS -> next(run, BaseDeliveryRun.Stage.COLLECT, List.of(), userId, cardsMessage(job));
                case COLLECT -> {
                    List<String> codes = job.getResultCodes() == null ? List.of() : job.getResultCodes();
                    if (codes.isEmpty()) {
                        next(run, BaseDeliveryRun.Stage.RECEIVE, List.of(), userId, "Bez brakujących ITM8");
                    } else {
                        next(run, BaseDeliveryRun.Stage.APPLY, codes, userId, "Brakujące ITM8: " + codes.size());
                    }
                }
                case APPLY -> next(run, BaseDeliveryRun.Stage.RECEIVE, List.of(), userId, null);
                case RECEIVE -> check(run, userId);
                // Zaakceptowane drobne różnice zostają w opisie zakończonego przebiegu.
                case CLOSE -> run.done(run.getMessage() != null && run.getMessage().startsWith(SMALL_DIFFERENCES)
                        ? run.getMessage().replace(", zakończenie dostaw", "") : null);
                case ARTICLES, NOTE_FILE, DONE -> {
                }
            }
        } catch (ApiException e) {
            run.failed(stageName(run.getStage()) + ": " + e.getMessage());
        }
    }

    private void next(BaseDeliveryRun run, BaseDeliveryRun.Stage stage, List<String> codes, UUID userId,
            String message) {
        if (stage == BaseDeliveryRun.Stage.APPLY) {
            try {
                run.running(stage, job(run.getStoreId(), run.getDeliveryId(), stage, codes, userId).id(), message);
                return;
            } catch (ApiException e) {
                // Kody bez linii z EAN-em w dokumencie: integracja pokaże je jako różnice.
                stage = BaseDeliveryRun.Stage.RECEIVE;
                message = (message == null ? "" : message + ". ") + e.getMessage();
            }
        }
        run.running(stage, job(run.getStoreId(), run.getDeliveryId(), stage, codes, userId).id(), message);
    }

    /**
     * Po integracji: bony Excel każdego zamówienia są, z tego zamówienia, a różnic względem dokumentu nie ma, więc
     * od razu zakończenie dostaw. Inaczej przebieg staje z opisem i listą różnic.
     */
    private void check(BaseDeliveryRun run, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(run.getStoreId(), run.getDeliveryId());
        BaseReceivingResponse state = receiving.get(run.getStoreId(), run.getDeliveryId());
        List<BaseReceivingResponse.Supplier> open = state.suppliers().stream()
                .filter(supplier -> supplier.order() != null && supplier.order().closedAt() == null).toList();
        if (open.isEmpty()) {
            run.stopped("Makro nie odczytało numeru zamówienia. Sprawdź dostawę w Mercalys i wpisz numer w oknie",
                    null);
            return;
        }
        List<String> problems = new ArrayList<>();
        List<TemporaryNoteResponse> notes = new ArrayList<>();
        for (BaseReceivingResponse.Supplier supplier : open) {
            BaseReceivingResponse.Note note = supplier.note();
            if (note == null || note.content() == null) {
                problems.add("brak bonu dostawy od dostawcy " + supplier.code()
                        + (note != null && note.error() != null ? " (" + note.error() + ")" : ""));
            } else if (note.content().number() != null && !note.content().number().replaceFirst("^0+", "")
                    .equals(supplier.order().orderNumber().replaceFirst("^0+", ""))) {
                problems.add("bon dostawcy " + supplier.code() + " jest z innego zamówienia");
            } else {
                notes.add(note.content());
            }
        }
        List<BaseDifferences.Difference> differences = BaseDifferences.find(delivery.lines(), notes);
        // Różnice o łącznej wartości poniżej 1 zł to drobne resztki (zaokrąglenia, grosze na cenie), których nie
        // trzeba poprawiać: dostawa kończy się jak bez różnic, a opis zostaje w przebiegu.
        BigDecimal value = differences.isEmpty() ? null : BaseDifferences.value(differences);
        if (problems.isEmpty() && value != null && value.compareTo(SMALL_DIFFERENCES_LIMIT) < 0) {
            run.running(BaseDeliveryRun.Stage.CLOSE,
                    job(run.getStoreId(), run.getDeliveryId(), BaseDeliveryRun.Stage.CLOSE, List.of(), userId).id(),
                    SMALL_DIFFERENCES + differences.size() + ", razem " + value.toPlainString().replace('.', ',')
                            + " zł): zaakceptowane, zakończenie dostaw");
            return;
        }
        if (!problems.isEmpty() || !differences.isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (!differences.isEmpty()) {
                parts.add("Różnice względem dokumentu: " + differences.size());
            }
            parts.addAll(problems);
            String text = String.join("; ", parts);
            run.stopped(Character.toUpperCase(text.charAt(0)) + text.substring(1)
                    + ". Sprawdź je i zakończ dostawę w oknie", json.writeValueAsString(differences));
            return;
        }
        run.running(BaseDeliveryRun.Stage.CLOSE,
                job(run.getStoreId(), run.getDeliveryId(), BaseDeliveryRun.Stage.CLOSE, List.of(), userId).id(),
                "Bez różnic: zakończenie dostaw");
    }

    private BaseDeliveryRunResponse response(BaseDeliveryRun run) {
        List<BaseDifferences.Difference> differences = run.getDifferences() == null ? List.of()
                : json.readValue(run.getDifferences(), new TypeReference<List<BaseDifferences.Difference>>() {
                });
        return mapper.toRun(run, differences);
    }

    private static String stageName(BaseDeliveryRun.Stage stage) {
        return switch (stage) {
            case ARTICLES -> "Nowe artykuły";
            case CARDS -> "Kaucje i przejście na kasy";
            case NOTE_FILE -> "Plik dostawy";
            case COLLECT -> "Zbieranie brakujących ITM8";
            case APPLY -> "Uzupełnianie ITM8";
            case RECEIVE -> "Integracja bonów";
            case CLOSE -> "Zakończenie dostaw";
            case DONE -> "Koniec";
        };
    }

    private static String statusText(AgentMacroStatus status) {
        return switch (status) {
            case CANCELLED -> "makro anulowane";
            case NO_COMPUTER -> "żaden komputer sklepu nie był wolny";
            default -> "makro skończyło się błędem";
        };
    }
}
