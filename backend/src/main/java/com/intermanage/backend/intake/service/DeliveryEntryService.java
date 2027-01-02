package com.intermanage.backend.intake.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.PriceControlMacroService;
import com.intermanage.backend.agent.service.InvoiceCloseMacroService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.ScaleCode;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.LooseGoods;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.component.ProductCodeSources;
import com.intermanage.backend.dataentry.component.InvoiceCloseReport;
import com.intermanage.backend.dataentry.dto.CatalogListItem;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.dataentry.dto.ExportRequest;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;
import com.intermanage.backend.dataentry.dto.ProductLinkRequest;
import com.intermanage.backend.dataentry.dto.SuggestionRequest;
import com.intermanage.backend.dataentry.dto.SuggestionResponse;
import com.intermanage.backend.dataentry.dto.SupplierMarginResponse;
import com.intermanage.backend.dataentry.dto.SupplierSalePriceResponse;
import com.intermanage.backend.dataentry.entity.DataEntryInvoiceClosing;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.entity.PriceRoundingRule;
import com.intermanage.backend.dataentry.entity.SuggestionStatus;
import com.intermanage.backend.dataentry.repository.DataEntryInvoiceClosingRepository;
import com.intermanage.backend.dataentry.repository.DataEntryPriceControlFileRepository;
import com.intermanage.backend.dataentry.service.DataEntryInvoiceService;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.dataentry.service.DataEntrySuggestionService;
import com.intermanage.backend.dataentry.service.DataEntryXmlService;
import com.intermanage.backend.dataentry.service.PriceRoundingService;
import com.intermanage.backend.dataentry.service.SupplierMarginService;
import com.intermanage.backend.dataentry.service.SupplierSalePriceService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.intake.component.DeliveryEntryAssistant;
import com.intermanage.backend.intake.component.DepositCheck;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.intake.component.PackCount;
import com.intermanage.backend.intake.component.SameArticle;
import com.intermanage.backend.intake.component.KitchenArticles;
import com.intermanage.backend.intake.component.PurchaseHistory;
import com.intermanage.backend.intake.component.SubfamilyResolver;
import com.intermanage.backend.intake.component.WeighedGoods;
import com.intermanage.backend.intake.component.WeightInvoiced;
import com.intermanage.backend.intake.dto.EntryAcceptRequest;
import com.intermanage.backend.intake.dto.EntryPriceResponse;
import com.intermanage.backend.intake.dto.EntryProposal;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.entity.IntakeStoreSettings;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeStoreSettingsRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.produce.service.ProduceService;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.entity.NomenclatureLevel;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.nomenclature.service.NomenclatureMarginService;
import com.intermanage.backend.plucard.service.ScaleCodeService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.DepositKindRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Krok 3 przyjęcia dostaw: „Wprowadź” w Nowych dostawach. Serwer wczytuje fakturę KSeF jak tabela wprowadzania danych,
 * dzieli ceny opakowań (kartoteka, nazwa, AI), poprawia EAN z literówką kodem z innego pola, łączy pozycje bez EAN-u
 * z kartoteką (AI), rozpoznaje nowy EAN artykułu z kartoteki (AI), uzupełnia nowe artykuły (AI jak „Uzupełnij z AI”,
 * bez odpowiedzi nazwa z faktury, za długa skrócona), sprawdza kaucję z faktury z kartami artykułów, liczy cenę
 * sugerowaną jak autouzupełnienie i oznacza pozycje do sprawdzenia. Po akceptacji podglądu robi to, co człowiek przy
 * tabeli: plik XML do agenta, zmiana cen (CTRLPRIX, z niej cenówki), plik nowych artykułów (CADBEZP), kaucje na kartach
 * artykułów makrem i zamknięcie dostawy z wydrukiem makrem. Kolejne kroki ruszają same po zapisie pliku i końcu makra.
 */
@Service
public class DeliveryEntryService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryEntryService.class);
    static final String XML_FOLDER = "data-entry-xml";
    private static final String XML_LABEL = "Plik XML faktury";
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    /** Warzywa (rejon 14) zostają w starej cenie: ustala ją pracownik w Kontroli cen zakupów świeżych po wprowadzeniu. */
    private static final String VEGETABLE_SOURCE = "Bez zmiany: cenę ustalisz w Kontroli cen zakupów świeżych";
    private static final String PRODUCT_FILE_LABEL = "Nowe i zmienione artykuły";
    /** Cena zakupu wyższa o tyle procent od poprzedniej też jest do sprawdzenia. */
    private static final BigDecimal PRICE_RISE_PERCENT = new BigDecimal("50");
    private static final BigDecimal LINE_TOLERANCE = new BigDecimal("0.05");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int LINK_CANDIDATES = 8;
    /** Artykuły z asortymentu dostawcy wśród kandydatów dla pozycji bez EAN-u. */
    private static final int SUPPLIER_CANDIDATES = 12;
    /** Najmniej podobnych artykułów z ceną zakupu, żeby mediana była odniesieniem przy wyprzedaży. */
    private static final int CLEARANCE_MIN_SIMILAR = 3;
    /** Najdłuższa nazwa artykułu w programie sklepu (jak w tabeli wprowadzania danych). */
    static final int NAME_LIMIT = 30;
    private static final Set<String> PIECE_OR_KG = Set.of("", "szt", "sztuka", "sztuki", "sztuk", "h87", "c62",
            "pcs", "pc", "pce", "st", "kg", "kgm", "kilogram");

    private final DeliveryRepository deliveries;
    private final IntakeStoreSettingsRepository storeSettings;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final DataEntryService dataEntry;
    private final DataEntryXmlService xml;
    private final DataEntryLinkService links;
    private final DataEntrySuggestionService suggestions;
    private final DataEntryPriceControlService priceControl;
    private final DataEntryProductFileService productFiles;
    private final DataEntryInvoiceClosingRepository closings;
    private final SupplierMarginService supplierMargins;
    private final SupplierSalePriceService supplierPrices;
    private final NomenclatureMarginService nomenclatureMargins;
    private final PriceRoundingService rounding;
    private final KsefInvoiceService ksefInvoices;
    private final DeliveryProgressService progress;
    private final DeliveryInvoiceService invoiceService;
    private final StoreFileQueueService fileQueue;
    private final StoreFileQueueRepository fileQueueItems;
    private final StoreAgentService agents;
    private final InvoiceCloseMacroService closeMacro;
    private final ProductRepository products;
    private final ScaleCodeService scaleCodes;
    private final ProductCodeLinkService codeLinks;
    private final AppUserRepository users;
    private final PushService push;
    private final DeliveryEntryAssistant assistant;
    private final AgentMacroService macros;
    private final DepositKindRepository depositKinds;
    private final NomenclatureRepository nomenclatures;
    private final JsonMapper json;
    private final TransactionTemplate transaction;
    private final DataEntryInvoiceService invoiceMarks;
    private final DataEntryPriceControlFileRepository priceFiles;
    private final PurchaseHistory purchaseHistory;
    private final SubfamilyResolver subfamilyResolver;
    private final SupplierRepository suppliers;
    private final KitchenArticles kitchen;
    private final AgentMacroJobRepository macroJobs;

    public DeliveryEntryService(DeliveryRepository deliveries, IntakeStoreSettingsRepository storeSettings,
            IntakeSupplierSettingsRepository supplierSettings,
            DataEntryService dataEntry, DataEntryXmlService xml, DataEntryLinkService links,
            DataEntrySuggestionService suggestions, DataEntryPriceControlService priceControl,
            DataEntryInvoiceService invoiceMarks, DataEntryPriceControlFileRepository priceFiles,
            DataEntryProductFileService productFiles, DataEntryInvoiceClosingRepository closings,
            SupplierMarginService supplierMargins, SupplierSalePriceService supplierPrices,
            NomenclatureMarginService nomenclatureMargins, PriceRoundingService rounding,
            KsefInvoiceService ksefInvoices, DeliveryProgressService progress, DeliveryInvoiceService invoiceService,
            StoreFileQueueService fileQueue, StoreFileQueueRepository fileQueueItems, StoreAgentService agents,
            InvoiceCloseMacroService closeMacro,
            ProductRepository products, AppUserRepository users, PushService push, DeliveryEntryAssistant assistant,
            AgentMacroService macros, DepositKindRepository depositKinds, NomenclatureRepository nomenclatures,
            PurchaseHistory purchaseHistory, SubfamilyResolver subfamilyResolver, ScaleCodeService scaleCodes,
            ProductCodeLinkService codeLinks,
            SupplierRepository suppliers, KitchenArticles kitchen, AgentMacroJobRepository macroJobs, JsonMapper json,
            TransactionTemplate transaction) {
        this.kitchen = kitchen;
        this.macroJobs = macroJobs;
        this.suppliers = suppliers;
        this.scaleCodes = scaleCodes;
        this.codeLinks = codeLinks;
        this.deliveries = deliveries;
        this.storeSettings = storeSettings;
        this.supplierSettings = supplierSettings;
        this.dataEntry = dataEntry;
        this.xml = xml;
        this.links = links;
        this.suggestions = suggestions;
        this.invoiceMarks = invoiceMarks;
        this.priceFiles = priceFiles;
        this.priceControl = priceControl;
        this.productFiles = productFiles;
        this.closings = closings;
        this.supplierMargins = supplierMargins;
        this.supplierPrices = supplierPrices;
        this.nomenclatureMargins = nomenclatureMargins;
        this.rounding = rounding;
        this.ksefInvoices = ksefInvoices;
        this.progress = progress;
        this.invoiceService = invoiceService;
        this.fileQueue = fileQueue;
        this.fileQueueItems = fileQueueItems;
        this.agents = agents;
        this.closeMacro = closeMacro;
        this.products = products;
        this.users = users;
        this.push = push;
        this.assistant = assistant;
        this.macros = macros;
        this.depositKinds = depositKinds;
        this.nomenclatures = nomenclatures;
        this.json = json;
        this.transaction = transaction;
        this.purchaseHistory = purchaseHistory;
        this.subfamilyResolver = subfamilyResolver;
    }

    // ---------- podgląd

    /** Dane dostawy potrzebne do podglądu, zebrane w krótkiej transakcji (AI idzie poza nią). */
    private record Start(UUID invoiceId, UUID supplierId, String supplierCode, BigDecimal priceDropPercent,
            String correctionNumber) {
    }

    /** Podgląd zmian; zwraca stan po nim (PREVIEW albo MANUAL). Ponowny podgląd zastępuje poprzedni. */
    public EntryState propose(UUID storeId, UUID deliveryId, UUID userId) {
        Start start = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (!delivery.isForEntry()) {
                throw ApiException.conflict("Ta dostawa nie jest do wprowadzenia. Przenieś ją najpierw do zwykłych");
            }
            String stage = DeliveryProgressService.stage(delivery, delivery.getKsefInvoiceId() != null
                    && !progress.entered(storeId, List.of(delivery.getKsefInvoiceId())).isEmpty());
            switch (stage) {
                case "READY", "PREVIEW", "FAILED", "MANUAL" -> {
                }
                case "NEW" -> throw ApiException.conflict("Najpierw potwierdź dostawę");
                case "WAITING_INVOICE" -> throw ApiException.conflict("Dostawa nie ma jeszcze faktury z KSeF");
                case "WAITING_CORRECTION" -> throw ApiException.conflict("Dostawa czeka na korektę faktury");
                case "ALREADY_ENTERED" -> throw ApiException.conflict(
                        "Ta faktura jest już wprowadzona w sklepie. Drugi raz jej nie wprowadzamy");
                default -> throw ApiException.conflict("Dostawa jest już wprowadzana");
            }
            BigDecimal drop = storeSettings.findById(storeId).map(IntakeStoreSettings::getPriceDropPercent)
                    .orElse(IntakeStoreSettings.DEFAULT_PRICE_DROP);
            String correction = delivery.getCorrectionInvoiceId() == null ? null
                    : ksefInvoices.summary(storeId, delivery.getCorrectionInvoiceId()).invoiceNumber();
            return new Start(delivery.getKsefInvoiceId(),
                    delivery.getSupplier() == null ? null : delivery.getSupplier().getId(),
                    delivery.getSupplier() == null ? null : delivery.getSupplier().getCode(), drop, correction);
        });
        EntryProposal proposal;
        String manual = null;
        try {
            proposal = build(storeId, start, userId);
            manual = manualError(proposal.lines());
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Podgląd dostawy {}", deliveryId, e);
            throw ApiException.conflict("Nie udało się przygotować podglądu: " + e.getMessage());
        }
        EntryState state = manual == null ? EntryState.PREVIEW : EntryState.MANUAL;
        String content = json.writeValueAsString(proposal);
        String error = manual;
        transaction.executeWithoutResult(status -> {
            Delivery delivery = load(storeId, deliveryId);
            EntryState current = delivery.getEntryState();
            if (current == EntryState.SAVING || current == EntryState.CLOSING || current == EntryState.ENTERED) {
                throw ApiException.conflict("Dostawa jest już wprowadzana");
            }
            delivery.proposal(state, content, error, userId);
        });
        return state;
    }

    /** Ceny i progi dostawcy do ceny sugerowanej (kolejność jak w autouzupełnieniu tabeli). */
    private record Pricing(BigDecimal fixedPrice, BigDecimal supplierDefault, Map<String, BigDecimal> supplierRules,
            Map<String, BigDecimal> nomenclature, List<PriceRoundingRule> rules, boolean kitchen) {

        /** Nowy artykuł na kuchnię: stała marża, bez cen i marż dostawcy. */
        Pricing forKitchen() {
            return new Pricing(null, null, Map.of(KitchenArticles.SUBFAMILY, KitchenArticles.MARGIN), nomenclature,
                    rules, true);
        }
    }

    /**
     * Pozycja w trakcie budowy podglądu: EAN, artykuł i przypięcie zmieniają się po poprawkach automatu (EAN z innego
     * pola, przypięcie przez AI, ten sam towar pod nowym kodem). {@code flags} zatrzymują automat, {@code notes} mówią,
     * co poprawił sam.
     */
    private static final class Draft {
        final int no;
        final DataEntryService.InvoiceLine line;
        /** Po połączeniu pozycji z tym samym artykułem ({@link #mergeSame}): suma ilości i średnia cena. */
        DataEntryLine row;
        /** Wartość netto z faktury (po połączeniu suma). */
        BigDecimal net;
        final List<String> otherEans;
        String ean;
        CatalogProduct product;
        String linkCode;
        String badEan;
        String extraEan;
        /** Wzór kodu wagi producenta z faktury, którego nie ma żaden artykuł (7 cyfr i zera, {@link ScaleCode}). */
        String scaleTemplate;
        Integer pack;
        String packSource;
        List<CatalogListItem> candidates = List.of();
        /** Rejon lady tradycyjnej towaru na wagę ({@link WeighedGoods}); pozycja dostała wolny kod 24. */
        String scaleRegion;
        /** Anomalia ({@link #anomalies}): opis artykułu, na który wskazał kod z faktury, a który jest innym towarem. */
        String anomaly;
        /** Kod z faktury, który wskazał zły artykuł: kod przypięcia właściwego. */
        String wrongCode;
        /** ITM8 złego artykułu: nie wraca jako kandydat do przypięcia. */
        String wrongItm8;
        /** Nowy artykuł na kuchnię ({@link KitchenArticles}): skąd to wiadomo. */
        String kitchen;
        final List<String> flags = new ArrayList<>();
        final List<String> notes = new ArrayList<>();

        Draft(int no, DataEntryService.InvoiceLine line, List<String> otherEans) {
            this.no = no;
            this.line = line;
            this.row = line.row();
            this.net = line.source() == null ? null : line.source().net();
            this.otherEans = otherEans;
            this.ean = blank(row.ean()) ? null : row.ean();
            this.product = row.product();
        }

        boolean isNew() {
            return product == null && ean != null;
        }

        /** Cena zakupu sztuki po opakowaniu zbiorczym (bez opakowania: cena z faktury). */
        BigDecimal pieceNet() {
            return perPiece(row.unitNet(), pack);
        }
    }

    private EntryProposal build(UUID storeId, Start start, UUID userId) {
        KsefInvoiceSummary invoice = ksefInvoices.summary(storeId, start.invoiceId());
        DataEntryService.EntryInvoice content = dataEntry.entryInvoice(storeId, start.invoiceId());
        Pricing pricing = pricing(storeId, start.supplierId());
        // Dostawca „z faktur” (piekarnia): artykuły z kartoteki zostają w obecnej cenie, ustala ją Kontrola cen świeżych.
        boolean fresh = start.supplierId() != null
                && supplierSettings.isInvoiceDeliveries(storeId, start.supplierId());
        List<DepositCheck.Kind> kinds = depositKinds.findAllByStore(storeId).stream()
                .map(kind -> new DepositCheck.Kind(kind.getCode(), kind.getName(), kind.getValue())).toList();
        List<String> flags = new ArrayList<>();
        if (start.correctionNumber() != null) {
            flags.add("Dostawca wystawił korektę " + start.correctionNumber()
                    + ": po zamknięciu dostawy wprowadź ją w Korektach");
        }

        // Pozycje do wprowadzenia; kaucje (program sklepu dolicza je sam z kart artykułów) liczą się do kaucji z faktury.
        List<Draft> drafts = new ArrayList<>();
        int deposits = 0;
        BigDecimal linesNet = BigDecimal.ZERO;
        BigDecimal invoiceDeposit = content.depositCharges();
        for (int i = 0; i < content.lines().size(); i++) {
            DataEntryService.InvoiceLine line = content.lines().get(i);
            if (line.source() != null && line.source().net() != null) {
                linesNet = linesNet.add(line.source().net());
            }
            if (depositLine(line, kinds)) {
                deposits++;
                if (line.source().net() != null) {
                    invoiceDeposit = invoiceDeposit.add(line.source().signedNet());
                }
            } else {
                drafts.add(new Draft(drafts.size() + 1, line, content.otherEans().get(i)));
            }
        }
        if (invoice.netAmount() != null && linesNet.subtract(invoice.netAmount()).abs().compareTo(LINE_TOLERANCE) > 0) {
            flags.add("Suma pozycji " + money(linesNet) + " zł nie zgadza się z wartością netto faktury "
                    + money(invoice.netAmount()) + " zł");
        }

        fixEans(storeId, drafts);
        anomalies(storeId, invoice, drafts);
        producerScaleCodes(storeId, drafts);
        linkWithoutEan(storeId, start, invoice, drafts);
        drafts.stream().filter(Draft::isNew).forEach(draft -> draft.candidates = links.suggestions(storeId,
                draft.row.invoiceName(), invoice.sellerNip()).stream().limit(LINK_CANDIDATES).toList());
        weightInvoiced(storeId, drafts);
        packs(storeId, drafts);
        sameProducts(storeId, drafts);
        weighed(storeId, drafts);
        mergeSame(drafts);
        Map<String, SuggestionResponse.Suggestion> suggested = newArticles(storeId, start, invoice, drafts, userId,
                flags);
        Map<String, Boolean> kitchenChoices = kitchen.remembered(storeId, invoice.sellerNip(),
                drafts.stream().map(DeliveryEntryService::kitchenEan).toList());
        Map<String, String> kitchenArticles = kitchen.ofSupplier(storeId, start.supplierCode());
        newForKitchen(invoice, drafts, suggested, kitchenChoices, kitchenArticles);
        // Kilka podrodzin bez pewnej: drugie zapytanie z pełnym kontekstem; wybór i tak do sprawdzenia.
        Map<Integer, DeliveryEntryAssistant.SubfamilyChoice> resolved = subfamilyResolver.resolve(storeId,
                invoice.sellerName(), invoice.sellerNip(), drafts.stream()
                        .filter(draft -> draft.isNew() && draft.scaleRegion == null && draft.kitchen == null)
                        .map(draft -> {
                            SuggestionResponse.Suggestion suggestion = suggested.get(String.valueOf(draft.no));
                            return suggestion == null || !blank(suggestion.subfamilyCode()) ? null
                                    : new SubfamilyResolver.Item(draft.no, draft.row.invoiceName(), draft.ean,
                                            draft.row.invoiceUnit(), draft.pieceNet(), suggestion.name(),
                                            suggestion.brand(), suggestion.proposals());
                        })
                        .filter(java.util.Objects::nonNull).toList());

        Map<String, Short> catalogDeposits = new HashMap<>();
        List<String> itm8s = drafts.stream().map(draft -> draft.product).filter(java.util.Objects::nonNull)
                .map(CatalogProduct::itm8).filter(java.util.Objects::nonNull).distinct().toList();
        if (!itm8s.isEmpty()) {
            products.findByStoreIdAndItm8In(storeId, itm8s).forEach(product -> {
                if (product.getDepositCode() != null) {
                    catalogDeposits.put(product.getItm8(), product.getDepositCode());
                }
            });
        }

        Map<String, List<EntryProposal.RecentPurchase>> history = purchaseHistory.recent(storeId, itm8s);

        BigDecimal drop = start.priceDropPercent();
        List<EntryProposal.Line> result = new ArrayList<>();
        List<DepositCheck.Item> depositItems = new ArrayList<>();
        for (Draft draft : drafts) {
            int no = draft.no;
            DataEntryLine row = draft.row;
            CatalogProduct product = draft.product;
            List<String> lineFlags = new ArrayList<>(draft.flags);
            List<String> notes = new ArrayList<>(draft.notes);
            boolean known = product != null;
            boolean manual = !known && draft.ean == null;
            SuggestionResponse.Suggestion suggestion = known ? null : suggested.get(String.valueOf(no));

            Integer pack = pieceOrKg(row.invoiceUnit()) ? Integer.valueOf(1) : draft.pack;
            if (pack == null) {
                lineFlags.add("Jednostka „" + row.invoiceUnit() + "”: sprawdź, ile sztuk jest w opakowaniu");
            }
            int divisor = pack == null ? 1 : pack;
            BigDecimal quantity = row.quantity() == null ? null : row.quantity().multiply(BigDecimal.valueOf(divisor));
            BigDecimal unitNet = perPiece(row.unitNet(), divisor);
            BigDecimal vat = row.vatPercent() != null ? row.vatPercent() : known ? product.catalogVat() : null;
            BigDecimal catalogVat = known ? product.catalogVat() : null;
            List<EntryProposal.RecentPurchase> recent = known && product.itm8() != null
                    ? history.getOrDefault(product.itm8(), List.of()) : List.of();
            BigDecimal previous = known ? previous(recent, product.purchasePrice()) : null;
            BigDecimal current = known ? product.salePrice() : null;
            BigDecimal net = draft.net;

            if (row.quantity() != null && row.unitNet() != null && net != null) {
                BigDecimal computed = row.quantity().multiply(row.unitNet()).setScale(2, RoundingMode.HALF_UP);
                BigDecimal tolerance = net.abs().multiply(new BigDecimal("0.01")).max(LINE_TOLERANCE);
                if (computed.subtract(net).abs().compareTo(tolerance) > 0) {
                    lineFlags.add("Ilość × cena (" + money(computed) + " zł) ≠ wartość pozycji (" + money(net)
                            + " zł)");
                }
            }
            catalogFlags(previous, !recent.isEmpty(), unitNet, vat, catalogVat, drop, lineFlags);

            String subfamily = known ? product.subfamilyCode() : suggestion == null ? null : suggestion.subfamilyCode();
            List<String> proposals = suggestion == null ? List.of()
                    : suggestion.proposals().stream().map(SuggestionResponse.Proposal::code).toList();
            boolean scale = !known && draft.scaleRegion != null;
            if (scale) {
                subfamily = weighedSubfamily(draft.scaleRegion, subfamily, proposals, draft.candidates);
            }
            DeliveryEntryAssistant.SubfamilyChoice choice = known ? null : resolved.get(no);
            if (choice != null && blank(subfamily)) {
                subfamily = choice.code();
                lineFlags.add(resolvedSubfamilyFlag(choice, proposals.size()));
            }
            boolean newForKitchen = !known && draft.kitchen != null;
            Pricing linePricing = newForKitchen ? pricing.forKitchen() : pricing;
            if (newForKitchen) {
                // Podrodzina od AI zostaje wśród propozycji: przyda się po zdjęciu oznaczenia.
                if (!blank(subfamily) && !proposals.contains(subfamily)) {
                    proposals = new ArrayList<>(proposals);
                    proposals.addFirst(subfamily);
                }
                subfamily = KitchenArticles.SUBFAMILY;
            }
            if (!known && !manual && blank(subfamily)) {
                lineFlags.add("Nowy artykuł: wybierz podrodzinę");
            }
            if (!known && !manual && !scale && suggestion != null && suggestion.unitMismatch()) {
                lineFlags.add("Nowy artykuł: model podał inną miarę niż faktura");
            }
            Clearance clearance = known || newForKitchen ? null : clearance(unitNet, subfamily, similar(storeId,
                    invoice.sellerNip(), start.supplierCode(), row.invoiceName(), draft.candidates));
            if (clearance != null) {
                lineFlags.add(clearance.flag());
            }

            // Nazwa nowego artykułu: od modelu, bez niej z faktury; zawsze najwyżej 30 znaków.
            String name = known ? product.name() : suggestion != null ? suggestion.name() : null;
            String unit = scale ? "kg" : known ? product.unit() : suggestion != null ? suggestion.unit() : row.unit();
            BigDecimal netContent = scale ? BigDecimal.ONE : known ? product.netContent()
                    : suggestion != null ? suggestion.netContent() : row.netContent();
            // Towar na luz: nazwa bez gramatury, a z faktury w kg sprzedaje się kilogram.
            boolean loose = !known && !manual
                    && (scale || LooseGoods.matches(subfamily, row.invoiceUnit(), name, row.invoiceName()));
            if (loose && LooseGoods.invoicedPerKg(row.invoiceUnit())) {
                unit = Measure.KG;
                netContent = BigDecimal.ONE;
            }
            if (!known && !manual) {
                Measure measure = Measure.of(unit, netContent);
                if (blank(name)) {
                    name = ArticleName.clean(row.invoiceName(), null, measure != null ? measure : Measure.piece());
                    notes.add("Nazwa z faktury: AI nie podało nazwy");
                }
                name = ArticleName.withoutDots(loose ? LooseGoods.withoutMeasure(name) : name);
                if (name.length() > NAME_LIMIT) {
                    name = ArticleName.fit(name, measure, NAME_LIMIT);
                    notes.add("Nazwa skrócona do " + NAME_LIMIT + " znaków");
                }
            } else if (!known) {
                name = ArticleName.withoutDots(row.invoiceName());
            }

            BigDecimal cadencier = known ? product.cadencierPrice() : null;
            EntryProposal.Kitchen forKitchen = known
                    ? KitchenArticles.mark(kitchenChoices.get(KitchenArticles.key(kitchenEan(draft))),
                            KitchenArticles.known(kitchenArticles, product.itm8(), recent))
                    : newForKitchen ? new EntryProposal.Kitchen(true, draft.kitchen) : null;
            boolean vegetable = known && (fresh || vegetable(subfamily));
            Price price = vegetable ? new Price(null, current, VEGETABLE_SOURCE)
                    : banderole(normalPrice(price(known, cadencier, unitNet, vat, subfamily, current, linePricing),
                            clearance, vat, subfamily, linePricing), row.invoiceName(), unitNet, vat);
            if (price.salePrice() == null && !manual && !vegetable) {
                lineFlags.add("Brak ceny sprzedaży: wpisz ją");
            }
            BigDecimal margin = price.salePrice() != null && unitNet != null && vat != null
                    ? Margin.percent(price.salePrice(), vat, unitNet, 2) : null;
            if (margin != null && margin.signum() < 0 && !vegetable) {
                lineFlags.add("Cena sprzedaży poniżej ceny zakupu");
            }
            // Za wysoka marża zatrzymuje automat, chyba że artykuł jest teraz w promocji (cena z kasy, TRACEART).
            boolean promotion = known && product.promoPrice() != null && product.promoTo() != null
                    && !product.promoTo().isBefore(LocalDate.now(StoreTime.ZONE));
            // Przy wyprzedaży marża jest wysoka celowo (cena jak podobnych), a automat zatrzymuje już tamta uwaga.
            String high = vegetable || clearance != null
                    || price.source() != null && price.source().startsWith("Cena z banderoli") ? null
                    : highMargin(margin, forKitchen != null ? KitchenArticles.MARGIN
                            : requiredMargin(subfamily, linePricing), promotion);
            if (high != null) {
                lineFlags.add(high);
            }

            Short catalogDeposit = known && product.itm8() != null ? catalogDeposits.get(product.itm8()) : null;
            if (!manual) {
                boolean hinted = !known && (ArticleName.mentionsDeposit(row.invoiceName())
                        || suggestion != null && suggestion.deposit());
                depositItems.add(new DepositCheck.Item(no, known, catalogDeposit, quantity,
                        row.invoiceName() + " " + (name == null ? "" : name), hinted));
            }

            result.add(new EntryProposal.Line(no, row.invoiceName(), row.invoiceUnit(),
                    known ? (blank(product.ean()) ? draft.ean : product.ean()) : draft.ean,
                    known ? product.itm8() : null, name,
                    known ? product.brand() : suggestion != null ? suggestion.brand() : null,
                    known, draft.linkCode, row.quantity(), row.unitNet(), pack,
                    pack == null ? null : divisor == 1 ? null : draft.packSource, quantity, unitNet,
                    net, vat, catalogVat, previous, current, cadencier, price.suggested(), price.salePrice(),
                    price.source(), margin, subfamily, proposals, unit, netContent,
                    suggestion == null || suggestion.status() == null ? null : suggestion.status().name(),
                    suggestion == null ? null : suggestion.id(), row.supplierCode(), row.cn(), lineFlags, manual,
                    catalogDeposit, null, draft.extraEan, notes, false, recent,
                    forKitchen));
        }

        DepositCheck.Result deposit = DepositCheck.check(depositItems, kinds, invoiceDeposit);
        if (deposit.problem() != null) {
            flags.add(deposit.problem());
        }
        List<EntryProposal.Line> lines = result.stream().map(line -> deposit.toSet().containsKey(line.no())
                ? withDeposit(line, deposit.toSet().get(line.no())) : line).toList();
        return new EntryProposal(start.invoiceId(), invoice.invoiceNumber(), invoice.issueDate(),
                invoice.sellerName(), invoice.sellerNip(), start.supplierId(), start.supplierCode(), fresh,
                invoice.netAmount(), linesNet, flags, lines, deposits, null, Instant.now(), deposit.invoiceDeposit(),
                deposit.expected());
    }

    /** Kod pozycji w pamięci „Na kuchnię”: EAN artykułu z kartoteki, a nowego z faktury. */
    private static String kitchenEan(Draft draft) {
        return draft.product != null && !blank(draft.product.ean()) ? draft.product.ean() : draft.ean;
    }

    /** Nowe artykuły na kuchnię: wybór człowieka z wcześniejszej dostawy, a bez niego AI (do sprawdzenia). */
    private void newForKitchen(KsefInvoiceSummary invoice, List<Draft> drafts,
            Map<String, SuggestionResponse.Suggestion> suggested, Map<String, Boolean> choices,
            Map<String, String> ofSupplier) {
        List<Draft> asked = new ArrayList<>();
        for (Draft draft : drafts) {
            if (!draft.isNew() || draft.scaleRegion != null) {
                continue;
            }
            Boolean choice = choices.get(KitchenArticles.key(draft.ean));
            if (choice == null) {
                asked.add(draft);
            } else if (choice) {
                draft.kitchen = KitchenArticles.mark(true, false).reason();
            }
        }
        Map<Integer, String> found = kitchen.newArticles(ofSupplier, invoice.sellerName(),
                asked.stream().map(draft -> {
                    SuggestionResponse.Suggestion suggestion = suggested.get(String.valueOf(draft.no));
                    return new DeliveryEntryAssistant.KitchenQuestion(draft.no, draft.row.invoiceName(),
                            suggestion == null ? null : suggestion.name(), draft.row.invoiceUnit(), draft.pieceNet());
                }).toList());
        for (Draft draft : asked) {
            String reason = found.get(draft.no);
            if (reason != null) {
                draft.kitchen = blank(reason) ? "Rozpoznane przez AI" : "AI: " + reason;
                draft.flags.add(KITCHEN_FLAG);
            }
        }
    }

    /** Uwaga przy nowym artykule, który AI uznało za produkt na kuchnię (front chowa ją po zdjęciu oznaczenia). */
    static final String KITCHEN_FLAG = "Nowy artykuł: AI uznało go za produkt na kuchnię: sprawdź";

    /**
     * Pozycja kaucji: jak we wprowadzaniu danych (nazwa z „kaucj” i 50 gr), a do tego pozycja „kaucj…” bez artykułu i
     * bez EAN-u z ceną sztuki równą kwocie któregoś rodzaju z listy opakowań zwrotnych (np. butelka szklana 1 zł).
     */
    private static boolean depositLine(DataEntryService.InvoiceLine line, List<DepositCheck.Kind> kinds) {
        if (line.source() == null) {
            return false;
        }
        if (line.source().deposit()) {
            return true;
        }
        DataEntryLine row = line.row();
        String name = row.invoiceName() == null ? "" : Measure.plain(row.invoiceName());
        if (row.product() != null || !blank(row.ean()) || !KsefInvoiceReader.depositName(name) || row.unitNet() == null) {
            return false;
        }
        return kinds.stream().anyMatch(kind -> kind.value() != null && kind.value().signum() > 0
                && row.unitNet().abs().subtract(kind.value()).abs().compareTo(new BigDecimal("0.005")) <= 0);
    }

    /**
     * Towar paczkowany zafakturowany na kilogramy ({@link WeightInvoiced}): pozycja przechodzi na sztuki, zanim policzą
     * się opakowania, ceny i uwagi. Towar na wagę (kod wagi, waga 1 kg w kartotece) zostaje w kilogramach.
     */
    private void weightInvoiced(UUID storeId, List<Draft> drafts) {
        List<Draft> found = drafts.stream().filter(draft -> LooseGoods.invoicedPerKg(draft.row.invoiceUnit())
                && packWeight(draft.product, draft.ean, draft.row.invoiceName()) != null).toList();
        if (found.isEmpty()) {
            return;
        }
        Map<String, List<EntryProposal.RecentPurchase>> history = purchaseHistory.recent(storeId, found.stream()
                .map(draft -> draft.product).filter(java.util.Objects::nonNull).map(CatalogProduct::itm8)
                .filter(java.util.Objects::nonNull).distinct().toList());
        for (Draft draft : found) {
            DataEntryLine row = draft.row;
            BigDecimal content = packWeight(draft.product, draft.ean, row.invoiceName());
            WeightInvoiced.Pieces pieces = WeightInvoiced.pieces(row.quantity(), row.unitNet(), draft.net, content,
                    draft.product == null ? null
                            : previous(recent(history, draft.product), draft.product.purchasePrice()));
            if (pieces == null) {
                continue;
            }
            draft.row = new DataEntryLine(row.number(), row.ean(), row.eanSource(), row.fallbackCode(),
                    row.fallbackSource(), pieces.quantity(), pieces.unitNet(), row.invoiceName(), "szt",
                    row.vatPercent(), row.product(), row.unit(), row.netContent(), row.linkId(), row.linkedCode(),
                    row.supplierCode(), row.cn(), row.beforeQuantity(), row.beforeUnitNet());
            (pieces.confirmed() ? draft.notes : draft.flags)
                    .add(weightText(row.quantity(), row.unitNet(), content, pieces));
        }
    }

    /**
     * Waga paczki w kg: z kartoteki, a dla nowego artykułu z prawdziwym EAN-em z nazwy na fakturze (poniżej 1 kg);
     * {@code null} = towar na wagę albo nie wiadomo.
     */
    private static BigDecimal packWeight(CatalogProduct product, String ean, String invoiceName) {
        String code = product != null && !blank(product.ean()) ? product.ean() : ean;
        if (blank(code) || eanKey(code).matches("2\\d{11,12}")) {
            return null;
        }
        if (product != null) {
            return Measure.KG.equalsIgnoreCase(product.unit()) && product.netContent() != null
                    && product.netContent().signum() > 0 && product.netContent().compareTo(BigDecimal.ONE) != 0
                            ? product.netContent() : null;
        }
        Measure measure = invoiceName == null ? null : Measure.parse(invoiceName);
        return measure != null && Measure.KG.equalsIgnoreCase(measure.unit()) && measure.packCount() == 1
                && measure.netContent().compareTo(BigDecimal.ONE) < 0 ? measure.netContent() : null;
    }

    private static String weightText(BigDecimal kilograms, BigDecimal pricePerKg, BigDecimal content,
            WeightInvoiced.Pieces pieces) {
        return WEIGHT_INVOICED + kilograms.stripTrailingZeros().toPlainString().replace('.', ',') + " kg po "
                + money(pricePerKg) + " zł/kg to " + pieces.quantity().toPlainString() + " szt. po "
                + content.multiply(new BigDecimal("1000")).stripTrailingZeros().toPlainString() + " g"
                + (pieces.confirmed() ? "" : ": sprawdź ilość");
    }

    /** Początek uwagi i notatki o przeliczeniu kilogramów na sztuki. */
    private static final String WEIGHT_INVOICED = "Faktura w kg: ";

    /** Cena zakupu sztuki: cena z faktury, a przy opakowaniu zbiorczym podzielona do 4 miejsc. */
    private static BigDecimal perPiece(BigDecimal unitNet, Integer pack) {
        return unitNet == null || pack == null || pack <= 1 ? unitNet
                : unitNet.divide(BigDecimal.valueOf(pack), 4, RoundingMode.HALF_UP);
    }

    /**
     * Ten sam artykuł w kilku pozycjach faktury (np. część w cenie 0,01 zł) to jedna pozycja: suma ilości i cena
     * średnia ważona, od której liczą się uwagi i cena sprzedaży. Łączy tylko pozycje z tym samym EAN-em, stawką VAT i
     * kodem przypięcia: pozycja połączona przez AI zostaje osobno, żeby dało się jej zmienić artykuł (te łączy dopiero
     * {@link #mergeLines} przy zatwierdzeniu).
     */
    private static void mergeSame(List<Draft> drafts) {
        Map<List<String>, List<Draft>> groups = new LinkedHashMap<>();
        for (Draft draft : drafts) {
            String ean = draft.product != null && !blank(draft.product.ean()) ? draft.product.ean() : draft.ean;
            if (!blank(ean)) {
                // Arrays.asList, bo kod przypięcia i nowy EAN bywają puste.
                groups.computeIfAbsent(java.util.Arrays.asList(eanKey(ean), vatKey(draft.row.vatPercent()),
                        String.valueOf(LooseGoods.invoicedPerKg(draft.row.invoiceUnit())), draft.linkCode,
                        draft.extraEan), key -> new ArrayList<>()).add(draft);
            }
        }
        groups.values().stream().filter(group -> group.size() > 1).forEach(group -> mergeGroup(group, drafts));
    }

    private static void mergeGroup(List<Draft> group, List<Draft> drafts) {
        Draft first = group.getFirst();
        // Różne jednostki (sztuki i kartony): łączymy w sztukach, o ile każde opakowanie ma znaną liczbę.
        boolean pieces = !group.stream().allMatch(draft -> unitKey(draft).equals(unitKey(first)));
        if (pieces && group.stream().anyMatch(draft -> draft.pack == null && !pieceOrKg(draft.row.invoiceUnit()))) {
            return;
        }
        List<SameArticle.Part> parts = group.stream().map(draft -> new SameArticle.Part(
                pieces && draft.pack != null && draft.row.quantity() != null
                        ? draft.row.quantity().multiply(BigDecimal.valueOf(draft.pack)) : draft.row.quantity(),
                pieces ? draft.pieceNet() : draft.row.unitNet())).toList();
        SameArticle.Part merged = SameArticle.merge(parts);
        if (merged == null) {
            return;
        }
        // Z ceny 0,01 zł nie wyjdzie liczba sztuk w kartonie, więc bierzemy ją z pozycji o najwyższej cenie.
        Draft packed = pieces ? null : group.stream().filter(draft -> draft.pack != null)
                .max(Comparator.comparing(draft -> draft.row.unitNet())).orElse(null);
        DataEntryLine row = first.row;
        first.row = new DataEntryLine(row.number(), row.ean(), row.eanSource(), row.fallbackCode(),
                row.fallbackSource(), merged.quantity(), merged.unitNet(), row.invoiceName(),
                pieces ? "szt" : row.invoiceUnit(), row.vatPercent(), row.product(), row.unit(), row.netContent(),
                row.linkId(), row.linkedCode(), row.supplierCode(), row.cn(), row.beforeQuantity(),
                row.beforeUnitNet());
        first.net = group.stream().anyMatch(draft -> draft.net == null) ? null
                : group.stream().map(draft -> draft.net).reduce(BigDecimal.ZERO, BigDecimal::add);
        first.pack = packed == null ? null : packed.pack;
        first.packSource = packed == null ? null : packed.packSource;
        for (Draft other : group.subList(1, group.size())) {
            other.flags.stream().filter(flag -> !first.flags.contains(flag)).forEach(first.flags::add);
            other.notes.stream().filter(note -> !first.notes.contains(note)).forEach(first.notes::add);
            drafts.remove(other);
        }
        first.notes.add(SameArticle.note(parts));
    }

    private static String unitKey(Draft draft) {
        String unit = draft.row.invoiceUnit();
        return pieceOrKg(unit) ? "" : unit.strip().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
    }

    private static String eanKey(String ean) {
        return ean.strip().replaceFirst("^0+", "");
    }

    private static String vatKey(BigDecimal vat) {
        return vat == null ? "" : vat.stripTrailingZeros().toPlainString();
    }

    /**
     * Przy zatwierdzeniu: pozycje, które po decyzjach w podglądzie mają ten sam artykuł (np. przypisana ręcznie i druga
     * z EAN-em), idą do programu sklepu jako jedna, z sumą ilości i średnią ceną zakupu. Cena sprzedaży i dane artykułu
     * są z pozycji o największej wartości.
     */
    private static List<EntryProposal.Line> mergeLines(List<EntryProposal.Line> lines) {
        Map<List<String>, List<EntryProposal.Line>> groups = new LinkedHashMap<>();
        for (EntryProposal.Line line : lines) {
            groups.computeIfAbsent(blank(line.ean()) ? List.of("#" + line.no())
                    : List.of(eanKey(line.ean()), vatKey(line.vatPercent()),
                            String.valueOf(LooseGoods.invoicedPerKg(line.invoiceUnit()))),
                    key -> new ArrayList<>()).add(line);
        }
        List<EntryProposal.Line> result = new ArrayList<>();
        for (List<EntryProposal.Line> group : groups.values()) {
            List<SameArticle.Part> parts = group.stream()
                    .map(line -> new SameArticle.Part(line.quantity(), line.unitNet())).toList();
            SameArticle.Part merged = group.size() < 2 ? null : SameArticle.merge(parts);
            if (merged == null) {
                result.addAll(group);
            } else {
                result.add(mergedLine(group, parts, merged));
            }
        }
        return result;
    }

    private static EntryProposal.Line mergedLine(List<EntryProposal.Line> group, List<SameArticle.Part> parts,
            SameArticle.Part merged) {
        EntryProposal.Line main = group.stream()
                .max(Comparator.comparing(line -> line.quantity().multiply(line.unitNet()))).orElseThrow();
        List<String> notes = new ArrayList<>(main.notes() == null ? List.of() : main.notes());
        notes.add(SameArticle.note(parts));
        BigDecimal net = group.stream().anyMatch(line -> line.lineNet() == null) ? null
                : group.stream().map(EntryProposal.Line::lineNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        Short deposit = group.stream().map(EntryProposal.Line::depositCode).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        BigDecimal margin = main.salePrice() != null && main.vatPercent() != null
                ? Margin.percent(main.salePrice(), main.vatPercent(), merged.unitNet(), 2) : main.margin();
        // Ilość i cena są już w sztukach, więc połączona pozycja nie ma opakowania zbiorczego.
        boolean packed = main.packSize() != null && main.packSize() > 1;
        return new EntryProposal.Line(main.no(), main.invoiceName(), packed ? "szt" : main.invoiceUnit(), main.ean(),
                main.itm8(), main.name(), main.brand(), main.known(), main.linkCode(), merged.quantity(),
                merged.unitNet(), 1, null, merged.quantity(), merged.unitNet(), net, main.vatPercent(),
                main.catalogVat(), main.previousPurchase(), main.currentSalePrice(), main.cadencierPrice(),
                main.suggestedPrice(), main.salePrice(), main.priceSource(), margin, main.subfamilyCode(),
                main.subfamilyProposals(), main.unit(), main.netContent(), main.suggestionStatus(),
                main.suggestionId(), main.supplierCode(), main.cn(), main.flags(), main.manual(),
                main.catalogDepositCode(), deposit, main.extraEan(), notes, main.picked(), main.recentPurchases(),
                main.kitchen());
    }

    /** Nowy artykuł może mieć tylko EAN z poprawną cyfrą kontrolną albo kod z etykiety wagi (2 + cyfra 1-9). */
    static boolean validNewEan(String ean) {
        if (ean == null || !ean.matches("\\d+")) {
            return false;
        }
        String plain = ean.replaceFirst("^0+", "");
        return ProductCodeSources.validGtin(ean) || plain.matches("2[1-9]\\d{10,11}");
    }

    /**
     * EAN spoza kartoteki z błędną cyfrą kontrolną (literówka dostawcy w GTIN-ie): artykuł po poprawnym EAN-ie z innego
     * pola pozycji, bez niego nowy artykuł z tym EAN-em, a bez żadnego pozycja idzie jak bez EAN-u (przypięcie).
     */
    private void fixEans(UUID storeId, List<Draft> drafts) {
        for (Draft draft : drafts) {
            if (!draft.isNew() || validNewEan(draft.ean)) {
                continue;
            }
            String wrong = draft.ean;
            CatalogProduct found = draft.otherEans.isEmpty() ? null
                    : dataEntry.lookup(storeId, draft.otherEans).stream().findFirst().orElse(null);
            if (found != null) {
                draft.product = found;
                draft.ean = blank(found.catalogEan()) ? found.ean() : found.catalogEan();
                draft.notes.add("EAN z faktury " + wrong + " jest błędny: artykuł po kodzie " + found.ean()
                        + " z innego pola pozycji");
            } else if (!draft.otherEans.isEmpty()) {
                draft.ean = draft.otherEans.getFirst();
                draft.notes.add("EAN z faktury " + wrong + " jest błędny: nowy artykuł z kodem " + draft.ean
                        + " z innego pola pozycji");
            } else {
                draft.badEan = wrong;
                draft.ean = null;
            }
        }
    }

    /**
     * Kod pozycji bez EAN-u, pod którym zapisuje się przypięcie: błędny EAN, kod, który wskazał inny towar (anomalia),
     * inny kod z faktury albo nazwa.
     */
    private static String linkCode(Draft draft) {
        if (draft.scaleTemplate != null) {
            return stableCode(draft.row.supplierCode(), draft.row.invoiceName());
        }
        return DataEntryLinkService.code(draft.badEan != null ? draft.badEan
                : draft.wrongCode != null ? draft.wrongCode
                : draft.row.fallbackCode() != null ? draft.row.fallbackCode() : draft.row.invoiceName());
    }

    /**
     * Stały kod przypięcia pozycji z kodem wagi producenta: indeks dostawcy albo nazwa z faktury. Sam kod ma w środku
     * wagę paczki, więc w następnej dostawie jest inny.
     */
    private static String stableCode(String supplierCode, String invoiceName) {
        return DataEntryLinkService.code(blank(supplierCode) ? invoiceName : supplierCode);
    }

    /**
     * Kod wagi producenta bez artykułu (ustalenie z 18.12.2026, twaróg OSM Śrem: kartoteka 2962526, faktura 2962528):
     * producent zmienia ostatnią cyfrę wzoru, więc jedyny artykuł z kodem o tych samych 6 cyfrach i podobnej cenie
     * zakupu to ten sam towar. Przy kilku artykułach, innej cenie albo nowym kodzie pozycja idzie jak bez EAN-u: model
     * wybiera po nazwie ({@link #linkWithoutEan}).
     */
    private void producerScaleCodes(UUID storeId, List<Draft> drafts) {
        for (Draft draft : drafts) {
            // Sam wzór z zerami na fakturze ma złą cyfrę kontrolną, więc bywa już odłożony jako błędny EAN.
            String template = draft.product == null && draft.anomaly == null
                    ? ScaleCode.producerTemplate(draft.ean != null ? draft.ean : draft.badEan) : null;
            if (template == null) {
                continue;
            }
            draft.scaleTemplate = template;
            List<ProductCodeLinkService.ScaleMatch> family = scaleCodes.family(storeId, template);
            if (family.size() != 1) {
                continue;
            }
            ProductCodeLinkService.ScaleMatch match = family.getFirst();
            CatalogProduct product = dataEntry.lookup(storeId, match.codes()).stream()
                    .filter(found -> match.itm8().equals(found.itm8())).findFirst().orElse(null);
            if (product == null || product.purchasePrice() != null && product.purchasePrice().signum() > 0
                    && !withinRatio(draft.pieceNet(), product.purchasePrice(), new BigDecimal("1.5"))) {
                continue;
            }
            draft.product = product;
            draft.linkCode = linkCode(draft);
            draft.notes.add("Artykuł po początku kodu wagi producenta " + ScaleCode.family(template)
                    + " (kartoteka: " + String.join(", ", match.codes()) + ")");
        }
    }

    /** Pozycja z kodem wagi producenta znalazła artykuł: jego EAN do pliku, a wzór kodu jako nowy kod artykułu. */
    private static void producerCodeOf(Draft draft) {
        draft.extraEan = draft.scaleTemplate;
        draft.ean = blank(draft.product.catalogEan()) ? draft.product.ean() : draft.product.catalogEan();
        draft.notes.replaceAll(note -> note.replaceFirst("^Bez EAN-u: ", "Kod wagi producenta bez artykułu: "));
        draft.flags.add(producerCodeFlag(draft.scaleTemplate, draft.product));
    }

    private static String producerCodeFlag(String template, CatalogProduct product) {
        return "Nowy EAN " + template + " (kod wagi producenta) to artykuł " + product.name() + " (ITM8 "
                + product.itm8() + "): sprawdź, po zatwierdzeniu makro dopnie ten kod w Mercalys";
    }

    /**
     * Uwaga o nowym EAN-ie artykułu z kartoteki: po zatwierdzeniu dopisze go makro, a gdy nie może, uwaga mówi dlaczego.
     * Artykuł czekający na raport kartoteki nie ma ITM8, więc dopina się po jego EAN-ie.
     */
    private String newEanFlag(UUID storeId, String newEan, CatalogProduct product, String articleEan, String source) {
        String itm8 = product.itm8();
        String obstacle = codeLinks.obstacle(storeId, itm8 != null ? itm8 : articleEan, newEan);
        return "Nowy EAN " + newEan + " to " + source + "artykuł " + product.name()
                + (itm8 == null ? "" : " (ITM8 " + itm8 + ")") + (obstacle == null
                        ? ": po zatwierdzeniu makro dopisze ten kod w Mercalys"
                        : ". Makro nie dopisze tego kodu: " + obstacle);
    }

    /** Wzór kodu wagi producenta, z którym pozycja przyszła na fakturze, albo {@code null}. */
    private static String producerTemplate(EntryProposal.Line line) {
        String template = ScaleCode.producerTemplate(line.extraEan());
        if (template == null) {
            template = ScaleCode.producerTemplate(line.linkCode());
        }
        return template != null || line.known() ? template : ScaleCode.producerTemplate(line.ean());
    }

    /**
     * Anomalie (ustalenie z 14.12.2026): kod z faktury (EAN, kod wagi 2… z nazwy, przypięty kod dostawcy) wskazał
     * w kartotece wyraźnie inny towar, np. „OGONY WP 2465470000000” od dostawcy mięsa → „PANIX PIWOSZKI RYBNE”, bo kody
     * wagi dostawcy to w sklepie inne artykuły. Model porównuje nazwę z faktury z artykułem (nazwa, marka, podrodzina)
     * i dostawcą; przy innym rodzaju towaru pozycja traci ten artykuł i idzie jak bez EAN-u: automat szuka właściwego
     * ({@link #linkWithoutEan}, bez złego kandydata), a pozycja zawsze dostaje uwagę „Anomalia”, która zatrzymuje
     * automat. Bez modelu nic się nie zmienia.
     */
    private void anomalies(UUID storeId, KsefInvoiceSummary invoice, List<Draft> drafts) {
        List<Draft> known = drafts.stream().filter(draft -> draft.product != null && !blank(draft.product.name()))
                .toList();
        if (known.isEmpty() || !assistant.available()) {
            return;
        }
        Map<String, String> groups = new HashMap<>();
        List<String> codes = known.stream().map(draft -> draft.product.subfamilyCode()).filter(code -> !blank(code))
                .distinct().toList();
        if (!codes.isEmpty()) {
            nomenclatures.findByStoreIdAndCodeIn(storeId, codes)
                    .forEach(item -> groups.putIfAbsent(item.getCode(), item.getName()));
        }
        Map<Integer, Draft> byNo = new HashMap<>();
        List<DeliveryEntryAssistant.CheckQuestion> questions = new ArrayList<>();
        for (Draft draft : known) {
            byNo.put(draft.no, draft);
            questions.add(new DeliveryEntryAssistant.CheckQuestion(draft.no, draft.row.invoiceName(),
                    invoiceCode(draft), draft.product.name(), draft.product.brand(),
                    groups.get(draft.product.subfamilyCode())));
        }
        Map<Integer, String> found;
        try {
            found = assistant.mismatches(invoice.sellerName(), questions);
        } catch (RuntimeException e) {
            log.warn("AI: anomalie pozycji faktury", e);
            return;
        }
        found.forEach((no, reason) -> {
            Draft draft = byNo.get(no);
            if (draft == null) {
                return;
            }
            CatalogProduct wrong = draft.product;
            String code = invoiceCode(draft);
            draft.anomaly = "Anomalia: " + (code == null ? "kod z faktury" : "kod " + code + " z faktury")
                    + " wskazuje w kartotece „" + wrong.name() + "”" + (wrong.itm8() == null ? ""
                            : " (ITM8 " + wrong.itm8() + ")")
                    + (blank(reason) ? ", a to inny towar" : ": " + reason);
            draft.wrongCode = code;
            draft.wrongItm8 = wrong.itm8();
            draft.product = null;
            draft.ean = null;
        });
    }

    /** Kod z faktury, po którym pozycja dostała artykuł: przypięty kod dostawcy albo EAN (też kod wagi z nazwy). */
    private static String invoiceCode(Draft draft) {
        return !blank(draft.row.linkedCode()) ? draft.row.linkedCode() : !blank(draft.row.ean()) ? draft.row.ean()
                : draft.ean;
    }

    /**
     * Pozycje bez EAN-u (też z błędnym EAN-em bez zamiennika), zanim trafią do człowieka: najpierw ten sam kod tego
     * dostawcy przypięty w innym sklepie firmy (bez modelu), potem model wybiera z kandydatów: podobnych nazw
     * z kartoteki i asortymentu dostawcy (kartoteka, jego przypięte kody, przyjęcia PZ z roku). Wybór modelu przechodzi
     * tylko przy podobnej cenie zakupu. Bez trafienia pozycja czeka w podglądzie na wybór artykułu przez człowieka.
     */
    private void linkWithoutEan(UUID storeId, Start start, KsefInvoiceSummary invoice, List<Draft> drafts) {
        Map<Integer, Map<String, CatalogListItem>> candidatesOf = new HashMap<>();
        Map<Integer, Map<String, String>> sourcesOf = new HashMap<>();
        List<DeliveryEntryAssistant.LinkQuestion> questions = new ArrayList<>();
        Map<Integer, Draft> byNo = new HashMap<>();
        for (Draft draft : drafts) {
            byNo.put(draft.no, draft);
            if (draft.product != null || draft.ean != null && draft.scaleTemplate == null) {
                continue;
            }
            String code = linkCode(draft);
            if (linkedElsewhere(storeId, invoice.sellerNip(), code, draft)) {
                continue;
            }
            Map<String, CatalogListItem> pool = new LinkedHashMap<>();
            Map<String, String> sources = new HashMap<>();
            draft.candidates.forEach(item -> {
                pool.putIfAbsent(item.itm8(), item);
                sources.put(item.itm8(), "supplier");
            });
            try {
                links.supplierArticles(storeId, draft.row.invoiceName(), invoice.sellerNip(), start.supplierCode(),
                        SUPPLIER_CANDIDATES).stream()
                        .filter(item -> !java.util.Objects.equals(item.itm8(), draft.wrongItm8))
                        .forEach(item -> {
                            pool.putIfAbsent(item.itm8(), item);
                            sources.put(item.itm8(), "supplier");
                        });
            } catch (RuntimeException e) {
                log.warn("Asortyment dostawcy dla pozycji bez EAN-u", e);
            }
            links.suggestions(storeId, draft.row.invoiceName(), invoice.sellerNip()).stream()
                    .filter(item -> !java.util.Objects.equals(item.itm8(), draft.wrongItm8)).limit(LINK_CANDIDATES)
                    .forEach(item -> {
                        pool.putIfAbsent(item.itm8(), item);
                        sources.putIfAbsent(item.itm8(), "name");
                    });
            if (pool.isEmpty()) {
                continue;
            }
            candidatesOf.put(draft.no, pool);
            sourcesOf.put(draft.no, sources);
            questions.add(new DeliveryEntryAssistant.LinkQuestion(draft.no, draft.row.invoiceName(),
                    draft.badEan != null ? draft.badEan : draft.wrongCode != null ? draft.wrongCode
                            : draft.row.fallbackCode(), draft.pieceNet(), null,
                    pool.values().stream().map(item -> new DeliveryEntryAssistant.Candidate(item.itm8(), item.name(),
                            item.brand(), item.purchasePrice(), sources.get(item.itm8()))).toList()));
        }
        if (!questions.isEmpty() && assistant.available()) {
            try {
                assistant.pickProducts(questions).forEach((no, itm8) -> {
                    Draft draft = byNo.get(no);
                    CatalogListItem item = candidatesOf.getOrDefault(no, Map.of()).get(itm8);
                    String code = linkCode(draft);
                    if (draft == null || item == null || blank(item.ean()) || code.isEmpty()) {
                        return;
                    }
                    // Cena zakupu daleka od kartoteki (inna gramatura, wielopak) to raczej pomyłka modelu. Towar na
                    // przecenie bywa dużo tańszy (2026-12-21, Szeszycki: napoje po 0,30 zł, w kartotece 1,49-2,29 zł),
                    // więc przy nim tylko górna granica; uwaga o niższej cenie i tak zatrzymuje automat.
                    if (pieceOrKg(draft.row.invoiceUnit()) && item.purchasePrice() != null
                            && item.purchasePrice().signum() > 0 && draft.pieceNet() != null
                            && (DataEntryLinkService.markdown(draft.row.invoiceName())
                                    ? draft.pieceNet().compareTo(item.purchasePrice().multiply(new BigDecimal("2"))) > 0
                                    : !withinRatio(draft.pieceNet(), item.purchasePrice(), new BigDecimal("2")))) {
                        return;
                    }
                    dataEntry.lookup(storeId, List.of(item.ean())).stream()
                            .filter(product -> itm8.equals(product.itm8())).findFirst().ifPresent(product -> {
                                draft.product = product;
                                draft.linkCode = code;
                                draft.notes.add("Bez EAN-u: AI wybrało artykuł "
                                        + ("supplier".equals(sourcesOf.get(no).get(itm8))
                                                ? "z asortymentu dostawcy" : "o podobnej nazwie")
                                        + "; przypięcie kodu zapisze się po zatwierdzeniu");
                            });
                });
            } catch (RuntimeException e) {
                log.warn("AI: artykuły dla pozycji bez EAN-u", e);
            }
        }
        weighedByName(storeId, drafts, candidatesOf, sourcesOf);
        drafts.stream().filter(draft -> draft.scaleTemplate != null && draft.product != null)
                .forEach(DeliveryEntryService::producerCodeOf);
        for (Draft draft : drafts) {
            if (draft.anomaly != null && draft.product != null) {
                draft.flags.add(draft.anomaly + ". Automat przypisał zamiast niego „" + draft.product.name()
                        + "” (ITM8 " + draft.product.itm8() + "): sprawdź");
            }
            if (draft.product != null || draft.ean != null) {
                continue;
            }
            // Kod do przypięcia, gdy artykuł wybierze człowiek w podglądzie.
            draft.linkCode = linkCode(draft).isEmpty() ? null : linkCode(draft);
            draft.flags.add(draft.anomaly != null ? draft.anomaly + ". AI nie znalazło właściwego artykułu w kartotece: "
                    + "przypisz go"
                    : draft.badEan != null
                    ? "EAN z faktury " + draft.badEan + " jest błędny (zła cyfra kontrolna), a AI nie znalazło "
                            + "artykułu w kartotece: przypisz go"
                    : "AI nie znalazło artykułu w kartotece: przypisz go");
        }
    }

    /**
     * Towar na wagę z lady, którego model nie przypisał, a asortyment dostawcy ma dokładnie jeden artykuł, którego nazwa
     * z kartoteki w całości jest w nazwie z faktury (2026-12-14, Bruno Tassi: „PP.KS.SALCESON WŁOSKI POLSKIE
     * PRZYSMAKI STANDARD” z nowym kodem dostawcy to w sklepie „SALCESON WLOSKI” z lady; model odrzucił go przez inną
     * linię producenta, a automat zakładał nowy artykuł z wolnym kodem 24). Cena zakupu kilograma musi być podobna.
     */
    private void weighedByName(UUID storeId, List<Draft> drafts, Map<Integer, Map<String, CatalogListItem>> candidatesOf,
            Map<Integer, Map<String, String>> sourcesOf) {
        for (Draft draft : drafts) {
            if (draft.product != null || draft.ean != null && draft.scaleTemplate == null || draft.anomaly != null
                    || !WeighedGoods.fractional(draft.row.quantity())
                    || WeighedGoods.region(draft.row.invoiceName()) == null || linkCode(draft).isEmpty()) {
                continue;
            }
            Map<String, String> sources = sourcesOf.getOrDefault(draft.no, Map.of());
            List<CatalogListItem> named = candidatesOf.getOrDefault(draft.no, Map.of()).values().stream()
                    .filter(item -> "supplier".equals(sources.get(item.itm8())) && !blank(item.ean()))
                    .filter(item -> WeighedGoods.nameContains(draft.row.invoiceName(), item.name())).toList();
            if (named.size() != 1) {
                continue;
            }
            CatalogListItem item = named.getFirst();
            if (item.purchasePrice() == null || item.purchasePrice().signum() <= 0 || draft.pieceNet() == null
                    || !withinRatio(draft.pieceNet(), item.purchasePrice(), new BigDecimal("1.5"))) {
                continue;
            }
            String code = linkCode(draft);
            dataEntry.lookup(storeId, List.of(item.ean())).stream()
                    .filter(product -> item.itm8().equals(product.itm8())).findFirst().ifPresent(product -> {
                        draft.product = product;
                        draft.linkCode = code;
                        draft.notes.add("Bez EAN-u: towar na wagę z asortymentu dostawcy o nazwie „" + item.name()
                                + "” zawartej w nazwie z faktury; przypięcie kodu zapisze się po zatwierdzeniu");
                    });
        }
    }

    /** Ten sam kod tego dostawcy przypięty w innym sklepie firmy: artykuł z tym EAN-em w tym sklepie. */
    private boolean linkedElsewhere(UUID storeId, String sellerNip, String code, Draft draft) {
        if (code.isEmpty()) {
            return false;
        }
        try {
            List<String> eans = links.eansLinkedElsewhere(storeId, sellerNip, code);
            for (String ean : eans) {
                CatalogProduct found = dataEntry.lookup(storeId, List.of(ean)).stream().findFirst().orElse(null);
                if (found != null && (found.itm8() == null || !found.itm8().equals(draft.wrongItm8))) {
                    draft.product = found;
                    draft.linkCode = code;
                    draft.notes.add("Bez EAN-u: ten kod dostawcy jest przypięty do tego artykułu w innym sklepie firmy");
                    return true;
                }
            }
        } catch (RuntimeException e) {
            log.warn("Przypięcia w innych sklepach", e);
        }
        return false;
    }

    /**
     * Sztuk w opakowaniu zbiorczym: z opisu kartonu w nazwie („/10/”), potem z ceny zakupu w kartotece, potem z reszty
     * nazwy (wielopak), a dopiero bez nich od modelu.
     * Liczba od modelu dla nowego artykułu jest pewna tylko, gdy cena sztuki wychodzi podobna do cen zakupu podobnych
     * artykułów z kartoteki; inaczej pozycja jest do sprawdzenia.
     */
    private void packs(UUID storeId, List<Draft> drafts) {
        List<DeliveryEntryAssistant.PackQuestion> questions = new ArrayList<>();
        Map<Integer, Draft> byNo = new HashMap<>();
        Map<String, List<EntryProposal.RecentPurchase>> history = purchaseHistory.recent(storeId, drafts.stream()
                .filter(draft -> !pieceOrKg(draft.row.invoiceUnit()) && draft.product != null)
                .map(draft -> draft.product.itm8()).filter(java.util.Objects::nonNull).distinct().toList());
        for (Draft draft : drafts) {
            byNo.put(draft.no, draft);
            DataEntryLine row = draft.row;
            if (pieceOrKg(row.invoiceUnit()) || row.unitNet() == null) {
                continue;
            }
            Pack known = retailPack(row.invoiceName(), row.invoiceUnit(), row.quantity());
            if (known == null) {
                known = knownPack(row.unitNet(), draft.product, recent(history, draft.product), row.invoiceName());
            }
            if (known != null) {
                draft.pack = known.size();
                draft.packSource = known.source();
                if (known.flag() != null) {
                    draft.flags.add(known.flag());
                }
            } else {
                questions.add(new DeliveryEntryAssistant.PackQuestion(draft.no, row.invoiceName(),
                        row.invoiceUnit(), row.quantity(), row.unitNet(), draft.product == null ? null : draft.product.name(),
                        draft.product == null ? null : draft.product.purchasePrice()));
            }
        }
        if (questions.isEmpty() || !assistant.available()) {
            return;
        }
        try {
            assistant.packSizes(questions).forEach((no, pack) -> {
                Draft draft = byNo.get(no);
                draft.pack = pack;
                draft.packSource = "AI";
                if (draft.product == null) {
                    BigDecimal similar = median(draft.candidates.stream().map(CatalogListItem::purchasePrice)
                            .filter(price -> price != null && price.signum() > 0).toList());
                    if (similar != null && withinRatio(draft.pieceNet(), similar, new BigDecimal("2"))) {
                        draft.packSource = "AI, cena sztuki jak podobnych artykułów";
                    } else {
                        draft.flags.add("Sztuk w opakowaniu (" + pack + ") podało tylko AI: sprawdź");
                    }
                }
            });
        } catch (RuntimeException e) {
            log.warn("AI: opakowania zbiorcze", e);
        }
    }

    /**
     * Towar na wagę z lady tradycyjnej (ustalenie z 11.12.2026): pozycja bez artykułu z kartoteki (nowy EAN albo bez
     * EAN-u, po przypięciach i nowych EAN-ach istniejących artykułów) z ilością z ułamkiem i nazwą wędliny albo sera
     * dostaje wolny kod 24 zamiast kodu z faktury, rejon 33 albo 32 i jednostkę kg. Kod z faktury zostaje kodem
     * przypięcia. PLU zakłada potem automat PLU na kodach priorytetowych (rejony 32/33), gdy artykuł przyjdzie
     * w raporcie kartoteki.
     */
    private void weighed(UUID storeId, List<Draft> drafts) {
        // Anomalii nie zamieniamy na nowy artykuł: kod wskazał inny towar, więc artykuł wybiera człowiek.
        List<Draft> found = drafts.stream().filter(draft -> draft.product == null && draft.anomaly == null
                && WeighedGoods.fractional(draft.row.quantity()) && WeighedGoods.region(draft.row.invoiceName()) != null)
                .toList();
        if (found.isEmpty()) {
            return;
        }
        java.util.Iterator<String> free = dataEntry.freeScaleCodes(storeId).iterator();
        for (Draft draft : found) {
            if (!free.hasNext()) {
                draft.flags.add("Towar na wagę: nie ma wolnych kodów 24 (240001-242999), wpisz kod ręcznie");
                return;
            }
            String original = draft.ean;
            draft.linkCode = original != null && draft.scaleTemplate == null ? DataEntryLinkService.code(original)
                    : linkCode(draft);
            draft.ean = free.next();
            draft.scaleRegion = WeighedGoods.region(draft.row.invoiceName());
            String piece = WeighedGoods.pieceWarning(draft.row.invoiceName(), draft.scaleRegion);
            if (piece != null) {
                draft.flags.add(piece);
            }
            if (draft.candidates.isEmpty()) {
                draft.candidates = links.suggestions(storeId, draft.row.invoiceName(), null).stream()
                        .limit(LINK_CANDIDATES).toList();
            }
            draft.notes.add("Towar na wagę (ilość z ułamkiem, " + (WeighedGoods.COLD_CUTS.equals(draft.scaleRegion)
                    ? "wędlina" : "ser") + "): wolny kod " + draft.ean.substring(0, 6)
                    + (original != null ? " zamiast EAN-u " + original : "") + ", jednostka kg"
                    + "; PLU założy automat PLU na kodach priorytetowych po raporcie kartoteki");
        }
    }

    /**
     * Podrodzina towaru na wagę: od modelu, gdy jest w rejonie {@code region} lady tradycyjnej, potem pierwsza taka
     * z jego propozycji, potem z najbardziej podobnego artykułu kartoteki z tego rejonu; inaczej {@code null} (do
     * wyboru w podglądzie).
     */
    public static String weighedSubfamily(String region, String suggested, List<String> proposals,
            List<CatalogListItem> similar) {
        if (suggested != null && suggested.startsWith(region)) {
            return suggested;
        }
        return proposals.stream().filter(code -> code != null && code.startsWith(region)).findFirst()
                .orElseGet(() -> similar.stream().map(CatalogListItem::subfamilyCode)
                        .filter(code -> code != null && code.length() == 6 && code.startsWith(region))
                        .findFirst().orElse(null));
    }

    /**
     * Nowy EAN, który jest już w kartotece pod innym kodem: model wybiera z kandydatów ten sam towar, a cena sztuki musi
     * być podobna do ceny zakupu z kartoteki. Pozycja idzie wtedy na ten artykuł (EAN z kartoteki w pliku XML), kod z
     * faktury zostaje przypięty u dostawcy, a do programu sklepu dopisuje go makro po zatwierdzeniu dostawy.
     */
    private void sameProducts(UUID storeId, List<Draft> drafts) {
        List<DeliveryEntryAssistant.LinkQuestion> questions = new ArrayList<>();
        Map<Integer, Draft> byNo = new HashMap<>();
        for (Draft draft : drafts) {
            // Kod wagi producenta model już porównał z asortymentem dostawcy i podobnymi nazwami.
            if (draft.isNew() && draft.scaleTemplate == null && !draft.candidates.isEmpty()) {
                byNo.put(draft.no, draft);
                questions.add(new DeliveryEntryAssistant.LinkQuestion(draft.no, draft.row.invoiceName(), draft.ean,
                        draft.pieceNet(), draft.pack, candidates(draft.candidates)));
            }
        }
        if (questions.isEmpty() || !assistant.available()) {
            return;
        }
        Map<Integer, String> answers;
        try {
            answers = assistant.sameProducts(questions);
        } catch (RuntimeException e) {
            log.warn("AI: nowe EAN-y artykułów z kartoteki", e);
            return;
        }
        answers.forEach((no, itm8) -> {
            Draft draft = byNo.get(no);
            if (draft == null) {
                return;
            }
            CatalogListItem item = draft.candidates.stream().filter(candidate -> itm8.equals(candidate.itm8()))
                    .findFirst().orElse(null);
            if (item == null || blank(item.ean()) || (item.purchasePrice() != null && item.purchasePrice().signum() > 0
                    && !withinRatio(draft.pieceNet(), item.purchasePrice(), new BigDecimal("1.5")))) {
                return;
            }
            CatalogProduct product = dataEntry.lookup(storeId, List.of(item.ean())).stream().findFirst().orElse(null);
            if (product == null) {
                return;
            }
            String newEan = draft.ean;
            draft.product = product;
            draft.extraEan = newEan;
            draft.ean = blank(product.catalogEan()) ? product.ean() : product.catalogEan();
            draft.linkCode = DataEntryLinkService.code(newEan);
            if ("AI".equals(draft.packSource) || draft.pack == null) {
                Pack known = knownPack(draft.row.unitNet(), product, product.itm8() == null ? List.of()
                        : purchaseHistory.recent(storeId, List.of(product.itm8())).getOrDefault(product.itm8(),
                                List.of()), draft.row.invoiceName());
                if (known != null) {
                    draft.pack = known.size();
                    draft.packSource = known.source();
                    draft.flags.removeIf(flag -> flag.startsWith("Sztuk w opakowaniu"));
                    if (known.flag() != null) {
                        draft.flags.add(known.flag());
                    }
                }
            }
            draft.flags.add(draft.pack != null && draft.pack > 1
                    ? "Nowy EAN " + newEan + " to według AI zestaw " + draft.pack + " opakowań artykułu "
                            + product.name() + " (ITM8 " + product.itm8() + "): przyjęty jako " + draft.pack
                            + " sztuk tego artykułu; jeśli zestaw idzie na sprzedaż w całości, dopisz ten kod"
                            + " w Mercalys z opakowaniem " + draft.pack
                    : newEanFlag(storeId, newEan, product, draft.ean, "według AI "));
        });
    }

    /**
     * Propozycje nowych artykułów jak „Uzupełnij z AI”. Gdy model nie odpowie na część pozycji, jeszcze jedno zapytanie
     * o same te pozycje; pozycja bez nazwy dostaje potem nazwę z faktury.
     */
    private Map<String, SuggestionResponse.Suggestion> newArticles(UUID storeId, Start start,
            KsefInvoiceSummary invoice, List<Draft> drafts, UUID userId, List<String> flags) {
        Map<String, SuggestionResponse.Suggestion> suggested = new HashMap<>();
        List<SuggestionRequest.Item> items = new ArrayList<>();
        List<SuggestionRequest.Example> examples = new ArrayList<>();
        for (Draft draft : drafts) {
            DataEntryLine row = draft.row;
            if (draft.isNew() && !blank(row.invoiceName())) {
                items.add(new SuggestionRequest.Item(String.valueOf(draft.no), cut(draft.ean, 14),
                        cut(row.invoiceName(), 500), cut(row.invoiceUnit(), 20), row.quantity(), row.unitNet()));
            } else if (row.product() != null && examples.size() < 20 && !blank(row.invoiceName())
                    && !blank(row.product().name())) {
                examples.add(new SuggestionRequest.Example(cut(row.invoiceName(), 500),
                        cut(row.product().name(), 200), cut(row.product().brand(), 100)));
            }
        }
        if (items.isEmpty()) {
            return suggested;
        }
        if (items.size() > 200) {
            throw ApiException.conflict("Faktura ma ponad 200 nowych artykułów: wprowadź ją ręcznie");
        }
        try {
            SuggestionResponse response = suggestions.suggest(storeId, new SuggestionRequest(start.invoiceId(),
                    invoice.sellerNip(), invoice.sellerName(), examples, items), userId);
            response.items().forEach(item -> suggested.put(item.key(), item));
            List<SuggestionRequest.Item> again = items.stream()
                    .filter(item -> suggested.get(item.key()) == null || blank(suggested.get(item.key()).name()))
                    .toList();
            if (!response.modelUsed() && !again.isEmpty()) {
                suggestions.suggest(storeId, new SuggestionRequest(start.invoiceId(), invoice.sellerNip(),
                        invoice.sellerName(), examples, again), userId).items().stream()
                        .filter(item -> !blank(item.name()))
                        .forEach(item -> suggested.put(item.key(), item));
            }
        } catch (RuntimeException e) {
            log.warn("AI: nowe artykuły", e);
            flags.add("Propozycje nowych artykułów się nie udały: uzupełnij podrodziny");
        }
        return suggested;
    }

    private static List<DeliveryEntryAssistant.Candidate> candidates(List<CatalogListItem> found) {
        return found.stream().map(item -> new DeliveryEntryAssistant.Candidate(item.itm8(), item.name(), item.brand(),
                item.purchasePrice())).toList();
    }

    private static List<EntryProposal.RecentPurchase> recent(Map<String, List<EntryProposal.RecentPurchase>> history,
            CatalogProduct product) {
        return product == null || product.itm8() == null ? List.of() : history.getOrDefault(product.itm8(), List.of());
    }

    /** Cena zakupu do porównania: z ostatnich przyjęć ({@link PurchaseHistory#reference}), bez nich z kartoteki. */
    private static BigDecimal previous(List<EntryProposal.RecentPurchase> recent, BigDecimal catalogPurchase) {
        BigDecimal reference = PurchaseHistory.reference(recent);
        return reference != null ? reference : catalogPurchase;
    }

    /**
     * Uwagi pozycji z artykułem z kartoteki: duża zmiana ceny zakupu i inna stawka VAT. {@code fromDeliveries}: cena
     * odniesienia z ostatnich przyjęć (inaczej z kartoteki); duży spadek względem nich to zwykle cena promocyjna zakupu.
     */
    private static void catalogFlags(BigDecimal previous, boolean fromDeliveries, BigDecimal unitNet, BigDecimal vat,
            BigDecimal catalogVat, BigDecimal drop, List<String> flags) {
        if (previous != null && previous.signum() > 0 && unitNet != null) {
            BigDecimal change = unitNet.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
            String against = fromDeliveries ? "od ostatnich dostaw (" : "od ceny z kartoteki (";
            if (change.negate().compareTo(drop) >= 0) {
                flags.add("Cena zakupu niższa o " + change.negate().toPlainString() + "% " + against
                        + money(previous) + " zł): " + (fromDeliveries
                                ? "może to cena promocyjna zakupu, sprawdź" : "sprawdź"));
            } else if (change.compareTo(PRICE_RISE_PERCENT) >= 0) {
                flags.add("Cena zakupu wyższa o " + change.toPlainString() + "% " + against + money(previous)
                        + " zł)");
            }
        }
        if (vat != null && catalogVat != null && vat.compareTo(catalogVat) != 0) {
            flags.add("Stawka VAT " + vat.stripTrailingZeros().toPlainString() + "% inna niż w kartotece ("
                    + catalogVat.stripTrailingZeros().toPlainString() + "%)");
        }
    }

    /** Opis stanu „ręcznie” z listą pozycji bez artykułu; pusty, gdy każda pozycja ma artykuł. */
    private static String manualError(List<EntryProposal.Line> lines) {
        List<String> missing = lines.stream().filter(EntryProposal.Line::manual)
                .map(line -> line.no() + ". " + line.invoiceName()).toList();
        return missing.isEmpty() ? null : "AI nie znalazło w kartotece artykułów dla pozycji: "
                + String.join("; ", missing) + ". Przypisz je w podglądzie";
    }

    /** Pozycja z kilogramów na sztuki ({@link WeightInvoiced}). */
    private static EntryProposal.Line inPieces(EntryProposal.Line line, WeightInvoiced.Pieces pieces) {
        return new EntryProposal.Line(line.no(), line.invoiceName(), "szt", line.ean(), line.itm8(), line.name(),
                line.brand(), line.known(), line.linkCode(), pieces.quantity(), pieces.unitNet(), 1, null,
                pieces.quantity(), pieces.unitNet(), line.lineNet(), line.vatPercent(), line.catalogVat(),
                line.previousPurchase(), line.currentSalePrice(), line.cadencierPrice(), line.suggestedPrice(),
                line.salePrice(), line.priceSource(), line.margin(), line.subfamilyCode(), line.subfamilyProposals(),
                line.unit(), line.netContent(), line.suggestionStatus(), line.suggestionId(), line.supplierCode(),
                line.cn(), line.flags(), line.manual(), line.catalogDepositCode(), line.depositCode(),
                line.extraEan(), line.notes(), line.picked(), line.recentPurchases(), line.kitchen());
    }

    private static EntryProposal.Line withDeposit(EntryProposal.Line line, Short code) {
        return new EntryProposal.Line(line.no(), line.invoiceName(), line.invoiceUnit(), line.ean(), line.itm8(),
                line.name(), line.brand(), line.known(), line.linkCode(), line.invoiceQuantity(),
                line.invoiceUnitNet(), line.packSize(), line.packSource(), line.quantity(), line.unitNet(),
                line.lineNet(), line.vatPercent(), line.catalogVat(), line.previousPurchase(),
                line.currentSalePrice(), line.cadencierPrice(), line.suggestedPrice(), line.salePrice(),
                line.priceSource(), line.margin(), line.subfamilyCode(), line.subfamilyProposals(), line.unit(),
                line.netContent(), line.suggestionStatus(), line.suggestionId(), line.supplierCode(), line.cn(),
                line.flags(), line.manual(), line.catalogDepositCode(), code, line.extraEan(), line.notes(),
                line.picked(), line.recentPurchases(), line.kitchen());
    }

    /**
     * Artykuły podobne do pozycji bez artykułu z kartoteki: asortyment dostawcy i podobne nazwy ({@code byName}, gdy
     * już znalezione; inaczej szukane tu).
     */
    private List<CatalogListItem> similar(UUID storeId, String sellerNip, String supplierCode, String invoiceName,
            List<CatalogListItem> byName) {
        Map<String, CatalogListItem> pool = new LinkedHashMap<>();
        try {
            links.supplierArticles(storeId, invoiceName, sellerNip, supplierCode, SUPPLIER_CANDIDATES)
                    .forEach(item -> pool.putIfAbsent(item.itm8() != null ? item.itm8() : item.name(), item));
            List<CatalogListItem> named = !byName.isEmpty() || blank(invoiceName) ? byName
                    : links.suggestions(storeId, invoiceName, sellerNip).stream().limit(LINK_CANDIDATES).toList();
            named.forEach(item -> pool.putIfAbsent(item.itm8() != null ? item.itm8() : item.name(), item));
        } catch (RuntimeException e) {
            log.warn("Podobne artykuły do porównania ceny zakupu", e);
        }
        return List.copyOf(pool.values());
    }

    /**
     * Wyprzedaż albo promocja dostawcy przy pozycji bez artykułu z kartoteki (nowy artykuł, pozycja bez EAN-u): cena
     * zakupu sztuki niższa niż połowa mediany cen zakupu podobnych artykułów (asortyment dostawcy i podobne nazwy, przy
     * znanej podrodzinie tylko z tej samej rodziny, co najmniej {@value #CLEARANCE_MIN_SIMILAR}). Bez ostatnich dostaw
     * taka pozycja nie ma ceny odniesienia, a cena sugerowana z marży wychodzi wtedy groszowa (faktura FV/26/5416:
     * piwo 0,5 l po 1,00 zł, podobne po 5-6 zł), więc zastępuje ją {@link #normalPrice}. Uwaga zatrzymuje automat.
     */
    public static Clearance clearance(BigDecimal pieceNet, String subfamily, List<CatalogListItem> similar) {
        if (pieceNet == null || pieceNet.signum() <= 0) {
            return null;
        }
        String family = subfamily == null || subfamily.length() < 4 ? null : subfamily.substring(0, 4);
        List<CatalogListItem> priced = similar.stream()
                .filter(item -> item.purchasePrice() != null && item.purchasePrice().signum() > 0)
                .filter(item -> family == null || item.subfamilyCode() == null
                        || item.subfamilyCode().startsWith(family))
                .toList();
        if (priced.size() < CLEARANCE_MIN_SIMILAR) {
            return null;
        }
        BigDecimal purchase = median(priced.stream().map(CatalogListItem::purchasePrice).toList());
        if (pieceNet.multiply(BigDecimal.TWO).compareTo(purchase) >= 0) {
            return null;
        }
        BigDecimal sale = median(priced.stream().map(CatalogListItem::salePrice)
                .filter(price -> price != null && price.signum() > 0).toList());
        return new Clearance("Cena zakupu " + money(pieceNet) + " zł to mniej niż połowa ceny zakupu podobnych "
                + "artykułów (mediana " + money(purchase) + " zł): może to wyprzedaż, promocja dostawcy albo zła liczba "
                + "sztuk w opakowaniu. Sprawdź cenę sprzedaży"
                + (sale == null ? "" : ", podobne kosztują w sklepie " + money(sale) + " zł"), purchase, sale);
    }

    /** Zakup z wyprzedaży: uwaga do podglądu i mediany cen zakupu i sprzedaży podobnych artykułów (sprzedaż bywa pusta). */
    public record Clearance(String flag, BigDecimal purchase, BigDecimal sale) {
    }

    /**
     * Cena sugerowana przy zakupie z wyprzedaży ({@link #clearance}), jakby zakup był w normalnej cenie: mediana cen
     * sprzedaży podobnych artykułów, a bez niej marża wymagana od mediany ich cen zakupu. Stała cena dostawcy zostaje,
     * cena nigdy nie spada poniżej policzonej z faktury. Bez podrodziny ceny nie ma (podobne to wtedy cały asortyment
     * dostawcy): policzy się po wyborze podrodziny w podglądzie.
     */
    private static Price normalPrice(Price price, Clearance clearance, BigDecimal vat, String subfamily,
            Pricing pricing) {
        if (clearance == null || pricing.fixedPrice() != null) {
            return price;
        }
        if (blank(subfamily)) {
            return new Price(null, null, null);
        }
        BigDecimal normal = clearance.sale() != null ? clearance.sale()
                : price(false, null, clearance.purchase(), vat, subfamily, null, pricing).suggested();
        if (normal == null || price.suggested() != null && normal.compareTo(price.suggested()) <= 0) {
            return price;
        }
        return new Price(normal, normal, clearance.sale() != null ? "Cena sprzedaży podobnych artykułów (zakup okazyjny)"
                : "Marża od ceny zakupu podobnych artykułów (zakup okazyjny)");
    }

    private static BigDecimal median(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<BigDecimal> sorted = values.stream().sorted().toList();
        return sorted.get(sorted.size() / 2);
    }

    /** Czy {@code value} mieści się między {@code base / ratio} a {@code base × ratio}. */
    private static boolean withinRatio(BigDecimal value, BigDecimal base, BigDecimal ratio) {
        if (value == null || base == null || base.signum() <= 0 || value.signum() <= 0) {
            return false;
        }
        BigDecimal quotient = value.divide(base, 4, RoundingMode.HALF_UP);
        return quotient.compareTo(BigDecimal.ONE.divide(ratio, 4, RoundingMode.HALF_UP)) >= 0
                && quotient.compareTo(ratio) <= 0;
    }

    private record Price(BigDecimal suggested, BigDecimal salePrice, String source) {
    }

    /**
     * Cena sugerowana jak autouzupełnienie: stała cena dostawcy, CENA_CAD, marża dostawcy (reguła podrodziny, potem
     * domyślna), marża nomenklatury; zaokrąglenie sklepu. Wyższa obecna cena zostaje.
     */
    private static Price price(boolean known, BigDecimal cadencier, BigDecimal unitNet, BigDecimal vat,
            String subfamily, BigDecimal current, Pricing pricing) {
        BigDecimal suggested = null;
        String source = null;
        if (pricing.fixedPrice() != null) {
            suggested = pricing.fixedPrice();
            source = "Cena stała dostawcy";
        } else if (known && cadencier != null && cadencier.signum() > 0) {
            suggested = cadencier;
            source = "CENA_CAD";
        } else if (unitNet != null && vat != null) {
            BigDecimal required = requiredMargin(subfamily, pricing);
            if (required != null) {
                source = (pricing.kitchen() ? "Marża produktów na kuchnię "
                        : supplierRule(subfamily, pricing) != null ? "Marża dostawcy dla podrodziny "
                        : pricing.supplierDefault() != null ? "Marża dostawcy " : "Marża nomenklatury ")
                        + required.stripTrailingZeros().toPlainString() + "%";
            }
            if (required != null) {
                suggested = PriceRoundingService.round(pricing.rules(),
                        Margin.salePrice(unitNet, vat, required, 2, RoundingMode.CEILING));
            }
        }
        if (suggested == null) {
            return new Price(null, current, current == null ? null : "Bez zmiany: brak ceny sugerowanej");
        }
        if (current != null && current.compareTo(suggested) >= 0) {
            return new Price(suggested, current, "Bez zmiany: obecna cena nie niższa niż sugerowana");
        }
        return new Price(suggested, suggested, source);
    }

    /** Marża dostawcy z reguły najdłuższego pasującego kodu nomenklatury, bez niej {@code null}. */
    private static BigDecimal supplierRule(String subfamily, Pricing pricing) {
        if (subfamily == null) {
            return null;
        }
        return pricing.supplierRules().entrySet().stream().filter(rule -> subfamily.startsWith(rule.getKey()))
                .max(Comparator.comparingInt(rule -> rule.getKey().length())).map(Map.Entry::getValue).orElse(null);
    }

    /** Marża wymagana pozycji: reguła dostawcy, domyślna marża dostawcy, marża nomenklatury; brak = {@code null}. */
    private static BigDecimal requiredMargin(String subfamily, Pricing pricing) {
        BigDecimal rule = supplierRule(subfamily, pricing);
        if (rule != null) {
            return rule;
        }
        if (pricing.supplierDefault() != null) {
            return pricing.supplierDefault();
        }
        return subfamily != null ? pricing.nomenclature().get(subfamily) : null;
    }

    /**
     * Uwaga przy podrodzinie z drugiego zapytania ({@link SubfamilyResolver}): w okresie testów każdy taki wybór
     * sprawdza człowiek, żeby było widać, czy model wybiera dobrze.
     */
    static String resolvedSubfamilyFlag(DeliveryEntryAssistant.SubfamilyChoice choice, int options) {
        return "Nowy artykuł: podrodzinę " + choice.code() + " wybrało AI z " + options + " propozycji"
                + (blank(choice.reason()) ? "" : " (" + choice.reason() + ")") + ": sprawdź";
    }

    /**
     * Uwaga o za wysokiej marży ({@link Margin#isTooHigh}): zwykle zła cena zakupu (sztuka zamiast opakowania) albo
     * zakup z promocji. Artykuł w trwającej promocji z kasy jest w porządku, więc bez uwagi.
     */
    static String highMargin(BigDecimal margin, BigDecimal required, boolean promotion) {
        if (promotion || !Margin.isTooHigh(margin, required)) {
            return null;
        }
        return "Za wysoka marża " + margin.stripTrailingZeros().toPlainString() + "%"
                + (required != null ? " (wymagana " + required.stripTrailingZeros().toPlainString() + "%)" : "")
                + ": sprawdź cenę zakupu i ilość w opakowaniu";
    }

    /**
     * Cena z banderoli z nazwy pozycji („P.L&M Blue Loft Ks Slim /10/ (23.50)”): papierosy sprzedaje się dokładnie po
     * niej, więc zastępuje cenę sugerowaną i obecną. Tylko gdy cena sztuki brutto z zakupu jest niższa od niej, ale nie
     * o więcej niż połowę (inaczej liczba w nawiasie to nie cena tej sztuki albo sztuk w opakowaniu jest źle).
     */
    private static Price banderole(Price price, String invoiceName, BigDecimal unitNet, BigDecimal vat) {
        BigDecimal printed = banderolePrice(invoiceName, unitNet, vat);
        return printed == null ? price : new Price(printed, printed, "Cena z banderoli (z nazwy pozycji)");
    }

    private static final Pattern BANDEROLE = Pattern.compile("\\((\\d{1,3}[.,]\\d{2})\\)");

    public static BigDecimal banderolePrice(String invoiceName, BigDecimal unitNet, BigDecimal vat) {
        if (invoiceName == null || unitNet == null || vat == null || unitNet.signum() <= 0) {
            return null;
        }
        Matcher matcher = BANDEROLE.matcher(invoiceName);
        if (!matcher.find()) {
            return null;
        }
        BigDecimal printed = new BigDecimal(matcher.group(1).replace(',', '.'));
        if (matcher.find()) {
            return null;
        }
        BigDecimal gross = unitNet.multiply(BigDecimal.ONE.add(vat.movePointLeft(2)));
        return gross.compareTo(printed) < 0 && gross.multiply(new BigDecimal("2")).compareTo(printed) >= 0 ? printed
                : null;
    }

    /** Warzywa i mięso z lady (rejony 14, 24, 46): cena zostaje, ustala ją pracownik w Kontroli cen zakupów świeżych. */
    static boolean vegetable(String subfamily) {
        return ProduceService.pricedHere(subfamily);
    }

    /**
     * Cena sugerowana z marży, jak w podglądzie (stała cena dostawcy, CENA_CAD, marża dostawcy, marża nomenklatury,
     * zaokrąglenie), bez porównania z obecną ceną: Kontrola cen zakupów świeżych dla faktur. Brak = {@code null}.
     */
    public BigDecimal suggestedPrice(UUID storeId, UUID supplierId, String subfamily, BigDecimal cadencier,
            BigDecimal unitNet, BigDecimal vat) {
        return price(true, cadencier, unitNet, vat, subfamily, null, pricing(storeId, supplierId)).suggested();
    }

    /**
     * Zakup nowego artykułu z pozycji faktury, policzony jak w podglądzie dostawy: cena za sztukę (waga paczki, karton,
     * wielopak, na końcu AI). {@code unitNet} pusty = nie wiadomo, ile sztuk jest w opakowaniu. {@code checks}: do
     * sprawdzenia przez osobę.
     */
    public record NewArticlePurchase(BigDecimal unitNet, Integer pack, String packSource, List<String> checks) {
    }

    public NewArticlePurchase newArticlePurchase(UUID storeId, String sellerNip, String ean,
            DataEntryService.InvoiceLine line) {
        Draft draft = new Draft(1, line, List.of());
        draft.ean = ean;
        draft.product = null;
        draft.candidates = blank(draft.row.invoiceName()) ? List.of()
                : links.suggestions(storeId, draft.row.invoiceName(), sellerNip).stream().limit(LINK_CANDIDATES)
                        .toList();
        weightInvoiced(storeId, List.of(draft));
        packs(storeId, List.of(draft));
        boolean piece = pieceOrKg(draft.row.invoiceUnit());
        List<String> checks = new ArrayList<>(draft.flags);
        if (!piece && draft.pack == null) {
            checks.add("Jednostka „" + draft.row.invoiceUnit() + "” po " + money(draft.row.unitNet())
                    + " zł: nie wiadomo, ile sztuk jest w opakowaniu, więc wpisz cenę zakupu sztuki");
            return new NewArticlePurchase(null, null, null, checks);
        }
        return new NewArticlePurchase(piece ? draft.row.unitNet() : draft.pieceNet(), piece ? 1 : draft.pack,
                draft.packSource, checks);
    }

    /** Podrodzina nowego artykułu z kilku niepewnych propozycji: drugie zapytanie jak w podglądzie dostawy. */
    public DeliveryEntryAssistant.SubfamilyChoice newArticleSubfamily(UUID storeId, String sellerName,
            String sellerNip, SubfamilyResolver.Item item) {
        return subfamilyResolver.resolve(storeId, sellerName, sellerNip, List.of(item)).get(item.no());
    }

    /** Cena sprzedaży nowego artykułu z podglądu dostawy i uwagi do niej. */
    public record NewArticleSale(BigDecimal price, String source, List<String> checks) {
    }

    /**
     * Cena nowego artykułu jak w podglądzie dostawy: marża albo stała cena dostawcy, marża nomenklatury, a przy zakupie
     * z wyprzedaży cena podobnych artykułów i cena z banderoli. {@code name}: nazwa z faktury albo z opakowania, po niej
     * szukamy podobnych; pusta = sama marża.
     */
    public NewArticleSale newArticleSale(UUID storeId, UUID supplierId, String subfamily, BigDecimal unitNet,
            BigDecimal vat, String name) {
        Supplier supplier = supplierId == null ? null : suppliers.findInStore(storeId, supplierId).orElse(null);
        Pricing pricing = pricing(storeId, supplierId);
        Clearance clearance = blank(name) ? null : clearance(unitNet, subfamily, similar(storeId,
                supplier == null ? null : supplier.getNip(), supplier == null ? null : supplier.getCode(), name,
                List.of()));
        Price price = banderole(normalPrice(price(false, null, unitNet, vat, subfamily, null, pricing), clearance,
                vat, subfamily, pricing), name, unitNet, vat);
        List<String> checks = new ArrayList<>();
        BigDecimal margin = price.salePrice() != null && unitNet != null && vat != null
                ? Margin.percent(price.salePrice(), vat, unitNet, 2) : null;
        if (margin != null && margin.signum() < 0) {
            checks.add("Cena sprzedaży poniżej ceny zakupu");
        }
        if (clearance != null) {
            checks.add(clearance.flag());
        } else if (price.source() == null || !price.source().startsWith("Cena z banderoli")) {
            String high = highMargin(margin, requiredMargin(subfamily, pricing), false);
            if (high != null) {
                checks.add(high);
            }
        }
        return new NewArticleSale(price.salePrice(), price.source(), checks);
    }

    private Pricing pricing(UUID storeId, UUID supplierId) {
        BigDecimal fixed = null;
        BigDecimal supplierDefault = null;
        Map<String, BigDecimal> rules = new HashMap<>();
        if (supplierId != null) {
            fixed = supplierPrices.list(storeId).stream().filter(price -> supplierId.equals(price.supplierId()))
                    .map(SupplierSalePriceResponse::salePrice).findFirst().orElse(null);
            SupplierMarginResponse margin = supplierMargins.list(storeId).stream()
                    .filter(item -> supplierId.equals(item.supplierId())).findFirst().orElse(null);
            if (margin != null) {
                supplierDefault = margin.defaultPercent();
                margin.rules().forEach(rule -> rules.put(rule.code(), rule.marginPercent()));
            }
        }
        return new Pricing(fixed, supplierDefault, rules, nomenclatureMargins.effectiveByCode(storeId),
                rounding.active(storeId), false);
    }

    // ---------- akceptacja

    /**
     * Akceptacja podglądu ({@code auto}: automat bez człowieka). Zapisuje przypięcia AI, plik XML trafia do agenta,
     * zmiana cen do pliku CTRLPRIX (z niej cenówki), a przy warzywach i mięsie pozycje do ustawienia cen.
     */
    public void accept(UUID storeId, UUID deliveryId, EntryAcceptRequest request, UUID userId, boolean auto) {
        Map<String, String> producerCodes = new LinkedHashMap<>();
        Map<String, String> newEans = new LinkedHashMap<>();
        if (!agents.enabled(storeId)) {
            throw ApiException.conflict("Sklep nie ma włączonego agenta, więc serwer nie zapisze pliku na komputerze "
                    + "sklepu. Wprowadź fakturę we Wprowadzaniu danych");
        }
        transaction.executeWithoutResult(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (delivery.getEntryState() != EntryState.PREVIEW) {
                throw ApiException.conflict(delivery.getEntryState() == EntryState.MANUAL
                        ? "Ta dostawa wymaga wprowadzenia ręcznego" : "Podgląd jest nieaktualny. Odśwież stronę");
            }
            if (!progress.entered(storeId, List.of(delivery.getKsefInvoiceId())).isEmpty()) {
                throw ApiException.conflict("Ta faktura jest już wprowadzona w sklepie. Drugi raz jej nie wprowadzamy");
            }
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            Map<Integer, EntryAcceptRequest.LineEdit> edits = request.lines().stream()
                    .collect(Collectors.toMap(EntryAcceptRequest.LineEdit::no, Function.identity(), (a, b) -> b));
            int changed = 0;
            List<EntryProposal.Line> lines = new ArrayList<>();
            for (EntryProposal.Line line : proposal.lines()) {
                EntryAcceptRequest.LineEdit edit = edits.get(line.no());
                EntryProposal.Line next = edit == null ? line : edited(line, edit);
                if (next != line && !same(line, next)) {
                    changed++;
                }
                lines.add(next);
                // Kod opakowania zbiorczego (liczba sztuk z podglądu albo wpisana) nie może trafić na kartę jak sztuka.
                if (line.known() && !blank(line.extraEan()) && !ScaleCode.isProducerTemplate(line.extraEan())
                        && single(line.packSize()) && single(next.packSize())) {
                    newEans.put(line.extraEan(), line.itm8() != null ? line.itm8() : line.ean());
                }
            }
            List<String> errors = new ArrayList<>();
            Set<String> subfamilies = lines.stream().anyMatch(line -> !line.known())
                    ? nomenclatures.findAllByStore(storeId).stream()
                            .filter(item -> item.getLevel() == NomenclatureLevel.SUBFAMILY).map(Nomenclature::getCode)
                            .collect(Collectors.toSet())
                    : Set.of();
            for (EntryProposal.Line line : lines) {
                if (line.manual()) {
                    errors.add(line.no() + ". bez artykułu w kartotece");
                } else if (matchedByAi(line) && (edits.get(line.no()) == null
                        || !Boolean.TRUE.equals(edits.get(line.no()).sameArticle()))) {
                    errors.add(line.no() + ". potwierdź, że to " + line.name() + ", albo dodaj nowy artykuł");
                } else if (line.quantity() == null || line.unitNet() == null) {
                    errors.add(line.no() + ". bez ilości albo ceny");
                } else if (!line.known() && blank(line.subfamilyCode())) {
                    errors.add(line.no() + ". nowy artykuł bez podrodziny");
                } else if (!line.known() && !subfamilies.contains(line.subfamilyCode())) {
                    errors.add(line.no() + ". nie ma podrodziny " + line.subfamilyCode() + " w nomenklaturze sklepu");
                } else if (!line.known() && (blank(line.name()) || line.name().strip().length() > NAME_LIMIT)) {
                    errors.add(line.no() + ". nazwa nowego artykułu musi mieć 1-" + NAME_LIMIT + " znaków");
                } else if (!line.known() && !validNewEan(line.ean())) {
                    errors.add(line.no() + ". błędny EAN nowego artykułu");
                } else if (line.salePrice() == null
                        && !(line.known() && (proposal.fresh() || vegetable(line.subfamilyCode())))) {
                    errors.add(line.no() + ". bez ceny sprzedaży");
                }
            }
            if (!errors.isEmpty()) {
                throw ApiException.badRequest("Uzupełnij pozycje: " + String.join(", ", errors));
            }
            for (EntryProposal.Line line : lines) {
                // Wybór człowieka i każdy nowy artykuł na kuchnię: przy następnej dostawie bez pytania.
                EntryAcceptRequest.LineEdit edit = edits.get(line.no());
                if (edit != null && edit.kitchen() != null || !line.known() && line.forKitchen()) {
                    kitchen.remember(storeId, proposal.sellerNip(), line.ean(), line.forKitchen(), userId);
                }
                if (line.linkCode() != null && line.itm8() != null && proposal.sellerNip() != null) {
                    links.link(storeId, new ProductLinkRequest(proposal.sellerNip(), line.linkCode(), line.itm8()),
                            userId);
                }
                if (line.itm8() != null && ScaleCode.isProducerTemplate(line.extraEan())) {
                    producerCodes.put(line.extraEan(), line.itm8());
                }
            }
            lines = mergeLines(lines);
            String group = "dostawa:" + deliveryId;
            String groupLabel = "Dostawa " + (proposal.sellerName() == null ? "" : proposal.sellerName() + " ")
                    + proposal.invoiceNumber();
            // Nowe artykuły najpierw: program sklepu wczytuje plik XML z folderu sam, a bez nich wczytałby fakturę z
            // błędami. Plik XML powstaje dopiero po makrze nowych artykułów albo potwierdzeniu pracownika (queueXml).
            List<ProductFileRequest.Row> articleRows = productRows(lines);
            UUID exportId = null;
            UUID xmlItem = null;
            UUID productItem = null;
            if (articleRows.isEmpty()) {
                DataEntryXmlService.ExportedFile file = xml.export(storeId, exportRequest(storeId, proposal, lines), userId);
                xmlItem = fileQueue.add(storeId, XML_FOLDER, XML_LABEL, group, groupLabel, file.fileName(),
                        file.content(), userId).id();
                exportId = file.id();
            } else {
                DataEntryService.ExportFile file = productFiles.file(storeId, new ProductFileRequest(
                        entrySupplierId(storeId, proposal), proposal.sellerNip(), proposal.sellerName(), proposal.invoiceNumber(),
                        articleRows));
                productItem = fileQueue.add(storeId, DefaultFolders.PRODUCT_FILE, PRODUCT_FILE_LABEL, group,
                        groupLabel, file.fileName(), file.content(), userId).id();
            }
            // Zmiana cen dopiero po zapisie pliku XML (queuePrices): produkty → faktura → ceny → zamknięcie.
            UUID priceFile = null;
            EntryProposal accepted = new EntryProposal(proposal.invoiceId(), proposal.invoiceNumber(),
                    proposal.issueDate(), proposal.sellerName(), proposal.sellerNip(), proposal.supplierId(),
                    proposal.supplierCode(), proposal.fresh(), proposal.invoiceNet(), proposal.linesNet(),
                    proposal.flags(), lines, proposal.skippedDeposits(), exportId, proposal.createdAt(),
                    proposal.invoiceDeposit(), proposal.expectedDeposit());
            delivery.saving(json.writeValueAsString(accepted), changed, auto, xmlItem, priceFile, productItem);
            // Status „wczytana” w oknie wczytywania faktur, jak po „Wczytaj do tabeli” we Wprowadzaniu danych.
            invoiceMarks.markLoaded(storeId, proposal.invoiceId(), userId);
        });
        if (!producerCodes.isEmpty() || !newEans.isEmpty()) {
            try {
                scaleCodes.linkFromDelivery(storeId, newEans, producerCodes, userId);
            } catch (RuntimeException e) {
                // Dostawa jest już zatwierdzona: kod da się dopiąć później przez asystenta.
                log.warn("Nowe kody artykułów z dostawy {}", deliveryId, e);
            }
        }
    }

    /**
     * Nowy EAN, który AI uznało za artykuł z kartoteki. Pomyłka wpisałaby kod złemu artykułowi w Mercalys (23.12.2026:
     * ser w kubku uznany za ser w plastrach), więc człowiek potwierdza każdą taką pozycję osobno.
     */
    private static boolean matchedByAi(EntryProposal.Line line) {
        return line.known() && !line.picked() && !blank(line.extraEan())
                && !ScaleCode.isProducerTemplate(line.extraEan());
    }

    private static boolean single(Integer pack) {
        return pack == null || pack <= 1;
    }

    private static EntryProposal.Line edited(EntryProposal.Line line, EntryAcceptRequest.LineEdit edit) {
        Integer pack = edit.packSize() != null ? edit.packSize() : line.packSize();
        BigDecimal quantity = line.quantity();
        BigDecimal unitNet = line.unitNet();
        if (edit.packSize() != null && line.invoiceQuantity() != null && line.invoiceUnitNet() != null) {
            quantity = line.invoiceQuantity().multiply(BigDecimal.valueOf(pack));
            unitNet = perPiece(line.invoiceUnitNet(), pack);
        }
        BigDecimal salePrice = edit.salePrice() != null ? edit.salePrice() : line.salePrice();
        // Zdjęte „Na kuchnię” zdejmuje też podrodzinę kuchni: nowy artykuł czeka na wybór innej.
        boolean unmarked = Boolean.FALSE.equals(edit.kitchen()) && !line.known() && line.forKitchen();
        String subfamily = !blank(edit.subfamilyCode()) ? edit.subfamilyCode().strip()
                : unmarked ? null : line.subfamilyCode();
        BigDecimal margin = salePrice != null && unitNet != null && line.vatPercent() != null
                ? Margin.percent(salePrice, line.vatPercent(), unitNet, 2) : line.margin();
        String source = edit.salePrice() != null ? "Wpisana w podglądzie" : line.priceSource();
        String name = !line.known() && !blank(edit.name()) ? Measure.plain(edit.name().strip()) : line.name();
        // Podrodzina na wagę wybrana w podglądzie: towar z faktury w kg sprzedaje się na kilogramy (nazwę bez gramatury
        // podgląd pokazuje od razu po wyborze).
        boolean looseKg = !line.known() && !blank(edit.subfamilyCode())
                && LooseGoods.invoicedPerKg(line.invoiceUnit())
                && LooseGoods.matches(subfamily, line.invoiceUnit(), name, line.invoiceName());
        String unit = looseKg ? Measure.KG : line.unit();
        BigDecimal netContent = looseKg ? BigDecimal.ONE : line.netContent();
        String brand = !line.known() && edit.brand() != null
                ? (edit.brand().isBlank() ? null : edit.brand().strip()) : line.brand();
        Short deposit = edit.depositCode() == null ? line.depositCode()
                : edit.depositCode() == 0 ? null : edit.depositCode();
        return new EntryProposal.Line(line.no(), line.invoiceName(), line.invoiceUnit(), line.ean(), line.itm8(),
                name, brand, line.known(), line.linkCode(), line.invoiceQuantity(),
                line.invoiceUnitNet(), pack, edit.packSize() != null ? "Wpisana w podglądzie" : line.packSource(),
                quantity, unitNet, line.lineNet(), line.vatPercent(), line.catalogVat(), line.previousPurchase(),
                line.currentSalePrice(), line.cadencierPrice(), line.suggestedPrice(), salePrice, source, margin,
                subfamily, line.subfamilyProposals(), unit, netContent, line.suggestionStatus(),
                line.suggestionId(), line.supplierCode(), line.cn(), line.flags(), line.manual(),
                line.catalogDepositCode(), deposit, line.extraEan(), line.notes(), line.picked(),
                line.recentPurchases(), edit.kitchen() == null || edit.kitchen() == line.forKitchen() ? line.kitchen()
                        : edit.kitchen() ? new EntryProposal.Kitchen(true, "Zaznaczone w podglądzie") : null);
    }

    private static boolean same(EntryProposal.Line a, EntryProposal.Line b) {
        return equal(a.salePrice(), b.salePrice()) && java.util.Objects.equals(a.packSize(), b.packSize())
                && java.util.Objects.equals(a.subfamilyCode(), b.subfamilyCode())
                && java.util.Objects.equals(a.name(), b.name()) && java.util.Objects.equals(a.brand(), b.brand())
                && java.util.Objects.equals(a.depositCode(), b.depositCode()) && a.forKitchen() == b.forKitchen();
    }

    private static boolean equal(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    ExportRequest exportRequest(UUID storeId, EntryProposal proposal, List<EntryProposal.Line> lines) {
        List<ExportRequest.Row> rows = lines.stream().map(line -> new ExportRequest.Row(
                line.known() ? null : line.suggestionId(), line.ean(), line.quantity(), line.unitNet(),
                line.packSize() != null && line.packSize() > 1 ? "szt" : line.invoiceUnit(), cut(line.name(), 500),
                cut(line.brand(), 100), line.vatPercent(),
                line.salePrice() != null ? line.salePrice() : line.currentSalePrice(), line.cadencierPrice(),
                line.subfamilyCode(), cut(line.unit(), 4), line.netContent(),
                line.suggestionStatus() == null ? null : SuggestionStatus.valueOf(line.suggestionStatus()),
                line.known())).toList();
        return new ExportRequest(proposal.invoiceId(), proposal.invoiceNumber(), proposal.sellerName(),
                proposal.sellerNip(), proposal.issueDate(), entrySupplierId(storeId, proposal), rows);
    }

    /** Dostawca refaktur bazy SCA PR w Mercalys. */
    private static final String BASE_REBILL_CODE = "16538";

    /**
     * Dostawca dokumentu w programie sklepu (plik XML, plik nowych artykułów, zmiana cen). Zwykle dostawca dostawy, ale
     * przy refakturze bazy (faktura SCA PR z kodem dostawcy, przypięta po jego NIP-ie, patrz „Refaktury bazy” w
     * ksef.md) dokument idzie na dostawcę z NIP-u sprzedawcy faktury, czyli refaktury bazy 16538 (2026-12-21, sklep
     * 10023: Big Nature zamiast 16538). Marże i ceny sugerowane zostają od dostawcy dostawy.
     */
    private UUID entrySupplierId(UUID storeId, EntryProposal proposal) {
        String sellerNip = DeliveryInvoiceService.nip(proposal.sellerNip());
        if (proposal.invoiceId() == null || proposal.supplierId() == null || sellerNip == null) {
            return proposal.supplierId();
        }
        Supplier supplier = suppliers.findInStore(storeId, proposal.supplierId()).orElse(null);
        if (supplier == null || sellerNip.equals(DeliveryInvoiceService.nip(supplier.getNip()))
                || blank(ksefInvoices.summary(storeId, proposal.invoiceId()).baseSupplierCode())) {
            return proposal.supplierId();
        }
        List<Supplier> base = suppliers.findByStore(storeId).stream()
                .filter(candidate -> sellerNip.equals(DeliveryInvoiceService.nip(candidate.getNip()))).toList();
        // Bez dostawcy z tym NIP-em na liście: plik XML bierze nazwę i NIP z faktury.
        return base.stream().filter(candidate -> candidate.getCode() != null
                        && BASE_REBILL_CODE.equals(candidate.getCode().replaceFirst("^0+", "")))
                .findFirst().or(() -> base.stream().findFirst()).map(Supplier::getId).orElse(null);
    }

    /**
     * Reset całego wprowadzania (podgląd, zapis, zamykanie, błąd, stan „ręcznie”): dostawa wraca do „gotowa do
     * wprowadzenia”. Wprowadzonej nie cofa. Plik XML, którego agent jeszcze nie zapisał, wypada z kolejki; końce makr
     * zleconych wcześniej już jej nie ruszają (znaczniki zadań są skasowane).
     */
    public void reset(UUID storeId, UUID deliveryId, UUID userId) {
        List<UUID> pending = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (delivery.getEntryState() == EntryState.ENTERED) {
                throw ApiException.conflict("Dostawa jest już wprowadzona");
            }
            List<UUID> items = new ArrayList<>();
            if (delivery.getXmlSavedAt() == null && delivery.getXmlQueueItemId() != null) {
                items.add(delivery.getXmlQueueItemId());
            }
            // Plik nowych artykułów, którego agent jeszcze nie zapisał (czeka na komputer sklepu), też wypada.
            if (delivery.isWaitingForArticles()) {
                items.add(delivery.getProductFileItemId());
            }
            delivery.resetEntry();
            return items;
        });
        for (UUID item : pending) {
            try {
                fileQueue.remove(storeId, item, userId);
            } catch (RuntimeException e) {
                log.info("Plik zresetowanej dostawy {}: {}", item, e.getMessage());
            }
        }
    }

    /**
     * Ręczne zamknięcie, gdy makro nowych artykułów nie ruszyło (wyłączone albo zakończone ręcznie). Bez
     * {@code articlesConfirmed} (pracownik potwierdził, że nowe artykuły są w programie sklepu) 409 z
     * {@code newArticlesPending}, a front pyta. Dostawa, której plik XML jeszcze nie powstał (czeka na nowe artykuły),
     * po potwierdzeniu dostaje plik XML i dalej idzie jak po makrze nowych artykułów.
     */
    public void closeNow(UUID storeId, UUID deliveryId, boolean articlesConfirmed, UUID userId) {
        UUID articlesItem = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            return delivery.isWaitingForArticles() ? delivery.getProductFileItemId() : null;
        });
        if (articlesItem != null) {
            if (!articlesConfirmed) {
                throw ApiException.conflict("Nowe artykuły z tej faktury nie są potwierdzone w programie sklepu")
                        .withProperty("newArticlesPending", true);
            }
            // Jak koniec makra nowych artykułów: artykuły z pliku zostają szkicami do raportu kartoteki.
            transaction.executeWithoutResult(status -> fileQueueItems.findById(articlesItem)
                    .flatMap(item -> productFiles.exported(storeId, item.getFileName(), item.getContent()))
                    .ifPresent(export -> productFiles.confirm(storeId, export, userId)));
            queueXml(storeId, deliveryId);
            return;
        }
        boolean waiting = Boolean.TRUE.equals(transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            return (delivery.getEntryState() == EntryState.SAVING && delivery.getXmlSavedAt() != null)
                    || delivery.getEntryState() == EntryState.FAILED && delivery.getXmlSavedAt() != null;
        }));
        if (!waiting) {
            throw ApiException.conflict("Dostawa nie czeka na zamknięcie");
        }
        startClose(storeId, List.of(deliveryId), articlesConfirmed ? userId : null, true);
    }

    // ---------- dalsze kroki po agencie i makrach

    /** Agent zapisał plik XML dostawy: historia i kolejka zamknięć, plik nowych artykułów albo od razu zamknięcie. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterFileSaved(StoreFileQueueService.FileSavedByAgent event) {
        if (!XML_FOLDER.equals(event.folderKey())) {
            return;
        }
        Thread.ofVirtual().name("delivery-xml-" + event.id()).start(() -> {
            try {
                UUID ready = transaction.execute(status -> deliveries.findByXmlQueueItemId(event.id())
                        .filter(delivery -> delivery.getEntryState() == EntryState.SAVING
                                && delivery.getXmlSavedAt() == null)
                        .map(this::xmlSaved).orElse(null));
                if (ready != null) {
                    afterArticles(event.storeId(), ready);
                }
            } catch (RuntimeException e) {
                log.warn("Dostawa po zapisie pliku XML {}", event.id(), e);
                transaction.executeWithoutResult(status -> deliveries.findByXmlQueueItemId(event.id())
                        .ifPresent(delivery -> delivery.failed("Po zapisie pliku XML: " + e.getMessage())));
            }
        });
    }

    /**
     * Historia i kolejka zamknięć; nowe artykuły są już w programie sklepu (plik XML powstaje po nich). Teraz zmiana
     * cen artykułów z kartoteki (CTRLPRIX, z niej cenówki): dopiero po fakturze, a zamknięcie dopiero po jej
     * wczytaniu ({@link #startClose}).
     */
    private UUID xmlSaved(Delivery delivery) {
        EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
        UUID userId = delivery.getEntryStartedBy();
        xml.confirmSaved(delivery.getStoreId(), proposal.exportId(), exportRequest(delivery.getStoreId(), proposal, proposal.lines()),
                userId);
        delivery.xmlSaved();
        if (delivery.getPriceFileId() == null) {
            List<PriceControlRequest.Row> priceRows = proposal.lines().stream()
                    .filter(line -> line.known() && line.salePrice() != null && line.ean() != null
                            && (line.currentSalePrice() == null
                                    || line.salePrice().compareTo(line.currentSalePrice()) != 0))
                    .map(line -> new PriceControlRequest.Row(line.ean(), line.salePrice())).toList();
            if (!priceRows.isEmpty()) {
                AppUser user = users.findById(userId).orElseThrow();
                DataEntryPriceControlFile prices = priceControl.generate(delivery.getStoreId(),
                        new PriceControlRequest(entrySupplierId(delivery.getStoreId(), proposal), proposal.sellerNip(), proposal.invoiceNumber(),
                                priceRows),
                        userId, user.getUsername());
                fileQueue.add(delivery.getStoreId(), DefaultFolders.PROTO, PROTO_LABEL, "dostawa:" + delivery.getId(),
                        "Dostawa " + (proposal.sellerName() == null ? "" : proposal.sellerName() + " ")
                                + proposal.invoiceNumber(),
                        prices.getFileName(), prices.getContent(), userId);
                delivery.pricesQueued(prices.getId());
            }
        }
        return delivery.getId();
    }

    /** Zmiana cen dostawy nie weszła jeszcze do programu sklepu (bez zmiany cen: {@code false}). */
    private boolean pricesPending(Delivery delivery) {
        return delivery.getPriceFileId() != null && priceFiles.findById(delivery.getPriceFileId())
                .filter(file -> !file.isLoaded() && !file.isDeleted()).isPresent();
    }

    /**
     * „Wygeneruj XML ponownie” (błąd po zapisie pliku XML, np. makro zamknięcia): nowy plik XML faktury do agenta, wpis
     * w kolejce zamknięć wskazuje nowy plik, a po zapisie dostawa idzie dalej do zamknięcia (zmiana cen i kaucje drugi
     * raz nie idą).
     */
    public void regenerateXml(UUID storeId, UUID deliveryId, UUID userId) {
        transaction.executeWithoutResult(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (delivery.getEntryState() != EntryState.FAILED || delivery.getXmlSavedAt() == null) {
                throw ApiException.conflict("Plik XML tej dostawy da się wygenerować ponownie tylko po błędzie, gdy "
                        + "pierwszy był już zapisany");
            }
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            DataEntryXmlService.ExportedFile file = xml.export(storeId, exportRequest(storeId, proposal, proposal.lines()),
                    userId);
            UUID xmlItem = fileQueue.add(storeId, XML_FOLDER, XML_LABEL, "dostawa:" + deliveryId,
                    "Dostawa " + (proposal.sellerName() == null ? "" : proposal.sellerName() + " ")
                            + proposal.invoiceNumber(),
                    file.fileName(), file.content(), userId).id();
            closings.findByStoreIdAndDocumentNumberAndDeletedAtIsNull(storeId, proposal.invoiceNumber().strip())
                    .stream().filter(item -> proposal.exportId() != null && proposal.exportId().equals(item.getExportId()))
                    .forEach(item -> item.exportReplaced(file.id()));
            delivery.xmlRegenerated(json.writeValueAsString(withExport(proposal, file.id())), xmlItem);
        });
    }

    private static EntryProposal withExport(EntryProposal proposal, UUID exportId) {
        return new EntryProposal(proposal.invoiceId(), proposal.invoiceNumber(), proposal.issueDate(),
                proposal.sellerName(), proposal.sellerNip(), proposal.supplierId(), proposal.supplierCode(),
                proposal.fresh(), proposal.invoiceNet(), proposal.linesNet(), proposal.flags(), proposal.lines(),
                proposal.skippedDeposits(), exportId, proposal.createdAt(), proposal.invoiceDeposit(),
                proposal.expectedDeposit());
    }

    /** Wiersze pliku CADBEZP: pozycje z nowymi artykułami (pusto = bez nowych). */
    private static List<ProductFileRequest.Row> productRows(List<EntryProposal.Line> lines) {
        return lines.stream().filter(line -> !line.known())
                .map(line -> new ProductFileRequest.Row(line.ean(), cut(line.name(), 500), cut(line.brand(), 100),
                        cut(line.unit(), 4), line.netContent(), line.unitNet(), line.vatPercent(), line.salePrice(),
                        line.subfamilyCode(), cut(line.supplierCode(), 50), cut(line.cn(), 20),
                        line.packSize() != null && line.packSize() > 1 ? BigDecimal.valueOf(line.packSize()) : null))
                .toList();
    }

    /**
     * Nowe artykuły dostawy są w programie sklepu (makro nowych artykułów albo potwierdzenie pracownika): dopiero teraz
     * plik XML faktury idzie do agenta, a dalej jak dostawa bez nowych artykułów.
     */
    private void queueXml(UUID storeId, UUID deliveryId) {
        transaction.executeWithoutResult(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (!delivery.isWaitingForArticles()) {
                return;
            }
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            UUID userId = delivery.getEntryStartedBy();
            DataEntryXmlService.ExportedFile file = xml.export(storeId, exportRequest(storeId, proposal, proposal.lines()),
                    userId);
            UUID xmlItem = fileQueue.add(storeId, XML_FOLDER, XML_LABEL, "dostawa:" + deliveryId,
                    "Dostawa " + (proposal.sellerName() == null ? "" : proposal.sellerName() + " ")
                            + proposal.invoiceNumber(),
                    file.fileName(), file.content(), userId).id();
            delivery.xmlQueued(json.writeValueAsString(withExport(proposal, file.id())), xmlItem);
        });
    }

    /** Koniec makra: CADBEZP nowych artykułów → zamknięcie; zamknięcie dostawy → wprowadzona albo błąd. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PRODUCT_FILES && event.kind() != AgentMacroKind.INVOICE_CLOSE
                && event.kind() != AgentMacroKind.DEPOSIT) {
            return;
        }
        Thread.ofVirtual().name("delivery-macro-" + event.jobId()).start(() -> {
            try {
                if (event.kind() == AgentMacroKind.INVOICE_CLOSE) {
                    closed(event);
                } else if (event.kind() == AgentMacroKind.DEPOSIT) {
                    afterDeposits(event);
                } else {
                    afterProductFile(event);
                }
            } catch (RuntimeException e) {
                log.warn("Dostawa po makrze {}", event.jobId(), e);
            }
        });
    }

    private void afterProductFile(AgentMacroService.MacroEnded event) {
        // Tylko dostawy, których plik wczytało to makro: druga dostawa wprowadzana w tym samym czasie czeka na swoje
        // (zamknięcie przed wczytaniem jej nowych artykułów kończyło się błędem w programie sklepu).
        List<UUID> waiting = transaction.execute(status -> {
            Set<UUID> files = fileQueueItems.findMacroFiles(event.jobId()).stream()
                    .map(StoreFileQueueRepository.MacroFile::getId).collect(Collectors.toSet());
            return deliveries.findWaitingForProductFile(event.storeId()).stream()
                    .filter(delivery -> files.contains(delivery.getProductFileItemId()))
                    .map(Delivery::getId).toList();
        });
        for (UUID id : waiting) {
            if (event.status() == AgentMacroStatus.DONE) {
                try {
                    queueXml(event.storeId(), id);
                } catch (RuntimeException e) {
                    log.warn("Plik XML dostawy {} po nowych artykułach", id, e);
                    transaction.executeWithoutResult(status -> deliveries.findById(id).ifPresent(delivery -> delivery
                            .failed("Plik faktury po nowych artykułach: " + e.getMessage())));
                }
            } else {
                transaction.executeWithoutResult(status -> deliveries.findById(id).ifPresent(delivery -> delivery
                        .failed("Makro nowych artykułów skończyło się bez zapisu, więc plik faktury jeszcze nie "
                                + "powstał. Wprowadź artykuły w programie sklepu i kliknij „Artykuły są w programie "
                                + "sklepu”")));
            }
        }
    }

    /**
     * Artykuły dostawy są już w programie sklepu: kaucje do ustawienia na kartach (nowe artykuły z kaucją i artykuły z
     * kartoteki bez kodu kaucji) idą makrem, a bez nich od razu zamknięcie.
     */
    private void afterArticles(UUID storeId, UUID deliveryId) {
        record Deposits(List<DepositMacro.Item> items, String number, UUID userId) {
        }
        Deposits deposits = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            Map<String, DepositMacro.Item> items = new java.util.LinkedHashMap<>();
            if (delivery.getDepositJobId() != null) {
                // Plik XML wygenerowany ponownie: kaucje są już ustawione.
                return new Deposits(List.of(), proposal.invoiceNumber(), delivery.getEntryStartedBy());
            }
            for (EntryProposal.Line line : proposal.lines()) {
                if (line.depositCode() != null && line.depositCode() > 0 && !blank(line.ean())
                        && !line.depositCode().equals(line.catalogDepositCode())) {
                    items.putIfAbsent(line.ean(), new DepositMacro.Item(line.ean(), line.depositCode()));
                }
            }
            return new Deposits(List.copyOf(items.values()), proposal.invoiceNumber(), delivery.getEntryStartedBy());
        });
        if (deposits.items().isEmpty()) {
            queueClose(storeId, deliveryId);
            return;
        }
        try {
            AgentMacroApi.Job job = macros.deposits(storeId, "Kaucje dostawy " + deposits.number(),
                    DepositMacro.build(deposits.items()), deliveryId.toString(), deposits.items().size(),
                    deposits.userId());
            transaction.executeWithoutResult(status -> load(storeId, deliveryId).depositing(job.id()));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, deliveryId).failed("Makro kaucji: "
                    + e.getMessage() + ". Ustaw kaucje makrem „Kaucja” we Wprowadzaniu danych i kliknij "
                    + "„Zamknij dostawę”"));
        }
    }

    private void afterDeposits(AgentMacroService.MacroEnded event) {
        UUID[] found = new UUID[2];
        transaction.executeWithoutResult(status -> deliveries.findByDepositJobId(event.jobId())
                .filter(delivery -> delivery.getEntryState() == EntryState.SAVING)
                .ifPresent(delivery -> {
                    if (event.status() == AgentMacroStatus.DONE) {
                        found[0] = delivery.getStoreId();
                        found[1] = delivery.getId();
                    } else {
                        delivery.failed("Makro kaucji: " + switch (event.status()) {
                            case CANCELLED -> "anulowane";
                            case NO_COMPUTER -> "brak wolnego komputera sklepu";
                            default -> "błąd (protokół makra w Agencie sklepu)";
                        } + ". Ustaw kaucje makrem „Kaucja” we Wprowadzaniu danych i kliknij „Zamknij dostawę”");
                    }
                }));
        if (found[1] != null) {
            queueClose(found[0], found[1]);
        }
    }

    /** Dostawa czeka na najbliższe godzinne makro zamknięć ({@link #closeQueued()}), żeby nie zamykać po jednej. */
    private void queueClose(UUID storeId, UUID deliveryId) {
        transaction.executeWithoutResult(status -> load(storeId, deliveryId).queueClose());
    }

    /**
     * Co godzinę: dostawy z kolejki zamknięć każdego sklepu idą jednym makrem zamknięcia z wydrukiem. Zwraca liczbę
     * dostaw zleconych do zamknięcia.
     */
    public int closeQueued() {
        Map<UUID, List<UUID>> byStore = transaction.execute(status -> {
            Map<UUID, List<UUID>> result = new java.util.LinkedHashMap<>();
            for (Delivery delivery : deliveries.findQueuedForClose()) {
                result.computeIfAbsent(delivery.getStoreId(), key -> new ArrayList<>()).add(delivery.getId());
            }
            return result;
        });
        int started = 0;
        for (Map.Entry<UUID, List<UUID>> store : byStore.entrySet()) {
            try {
                started += startClose(store.getKey(), store.getValue(), null, false);
            } catch (RuntimeException e) {
                log.warn("Kolejka zamknięć dostaw sklepu {}", store.getKey(), e);
            }
        }
        return started;
    }

    /**
     * Dostawy w zapisie, zamykaniu albo z błędem, których faktura weszła już do sklepu inaczej (zamknięta ręcznie, PZ
     * w raporcie dokumentów, oznaczona jako wprowadzona): stan „wprowadzona”, bez zamykania jej drugi raz. Plik XML,
     * którego agent jeszcze nie zapisał, wypada z kolejki. Zwraca liczbę takich dostaw.
     */
    public int syncEntered() {
        return syncEntered(null);
    }

    /** Po imporcie raportu dokumentów: PZ zamkniętej w sklepie faktury od razu kończy jej dostawę. */
    @EventListener
    public void afterDocumentsImported(DocumentService.DocumentsImported event) {
        try {
            int count = syncEntered(event.storeId());
            if (count > 0) {
                log.info("Raport dokumentów sklepu {}: wprowadzone dostawy {}", event.storeId(), count);
            }
        } catch (RuntimeException e) {
            log.warn("Dostawy po imporcie dokumentów sklepu {}", event.storeId(), e);
        }
    }

    /** {@code storeId}: tylko dostawy tego sklepu, {@code null}: wszystkie. */
    private int syncEntered(UUID storeId) {
        record Pending(UUID storeId, UUID xmlItemId, UUID userId) {
        }
        List<Pending> dropped = new ArrayList<>();
        Integer count = transaction.execute(status -> {
            int found = 0;
            Map<UUID, List<Delivery>> byStore = deliveries.findUnfinishedEntries().stream()
                    .filter(delivery -> storeId == null || storeId.equals(delivery.getStoreId()))
                    .collect(Collectors.groupingBy(Delivery::getStoreId));
            for (Map.Entry<UUID, List<Delivery>> store : byStore.entrySet()) {
                Set<UUID> entered = progress.entered(store.getKey(),
                        store.getValue().stream().map(Delivery::getKsefInvoiceId).toList());
                for (Delivery delivery : store.getValue()) {
                    if (!entered.contains(delivery.getKsefInvoiceId())) {
                        continue;
                    }
                    if (delivery.getEntryState() == EntryState.SAVING && delivery.getXmlSavedAt() == null
                            && delivery.getXmlQueueItemId() != null) {
                        dropped.add(new Pending(delivery.getStoreId(), delivery.getXmlQueueItemId(),
                                delivery.getEntryStartedBy()));
                    }
                    finish(delivery);
                    found++;
                }
            }
            return found;
        });
        for (Pending item : dropped) {
            try {
                fileQueue.remove(item.storeId(), item.xmlItemId(), item.userId());
            } catch (RuntimeException e) {
                log.info("Plik XML wprowadzonej dostawy {}: {}", item.xmlItemId(), e.getMessage());
            }
        }
        return count == null ? 0 : count;
    }

    /**
     * Dostawa wprowadzona: jej faktura znika z „Zamknij faktury” (znacznik), żeby nikt nie zamknął jej drugi raz.
     * Zostawała tam w wygenerowanych, a gdy weszła bez makra dostawy, dalej czekała na zamknięcie (2026-12-30). Nowy
     * zapis pliku przywraca wpis.
     */
    private void finish(Delivery delivery) {
        delivery.entered();
        closings.findOfInvoice(delivery.getStoreId(), delivery.getKsefInvoiceId())
                .forEach(closing -> closing.delete(null));
    }

    /** Zmiana cen dostawy nie weszła mimo makr i ponownego zapisu: błąd z opisem zamiast czekania bez końca. */
    @EventListener
    public void pricesNotLoaded(PriceControlMacroService.NotLoaded event) {
        deliveries.findByPriceFileId(event.fileId()).stream()
                .filter(delivery -> delivery.getEntryState() == EntryState.SAVING)
                .forEach(delivery -> delivery.failed("Zmiana cen z tej dostawy nie weszła do programu sklepu, choć "
                        + "makro skończyło się bez błędu. We Wprowadzaniu danych → Zmiany cen kliknij przy niej "
                        + "„Zapisz ponownie” (albo „Wgrana”, gdy ceny są już dobre), a potem „Zamknij dostawę”"));
    }

    /** Wznowione zamknięcie: dostawy nieudanego makra czekają na wynik nowego. */
    @EventListener
    public void closeRepeated(AgentMacroService.MacroRepeated event) {
        deliveries.findByCloseJobId(event.previousId()).stream()
                .filter(delivery -> delivery.getEntryState() == EntryState.FAILED)
                .forEach(delivery -> delivery.closing(event.jobId()));
    }

    /**
     * Koniec makra zamknięcia. Zakończone bez błędu nie znaczy, że każda faktura jest zamknięta (10023, 11.12.2026: makro
     * stanęło na pierwszej, a siedem dostaw zostało „wprowadzonych”), więc liczy się tylko faktura z listy zamkniętych.
     */
    private void closed(AgentMacroService.MacroEnded event) {
        transaction.executeWithoutResult(status -> deliveries.findByCloseJobId(event.jobId()).forEach(delivery -> {
            if (delivery.getEntryState() == EntryState.ENTERED) {
                return;
            }
            if (event.status() == AgentMacroStatus.DONE && !InvoiceCloseReport.closed(
                    macroJobs.findById(event.jobId()).map(AgentMacroJob::getResultMessage).orElse(null),
                    json.readValue(delivery.getEntryProposal(), EntryProposal.class).invoiceNumber())) {
                delivery.failed("Makro skończyło się, ale nie zamknęło tej faktury (szczegóły w protokole makra w "
                        + "Agencie sklepu). Sprawdź ją w programie sklepu: otwartą zamknij przez „Zamknij dostawę”, a "
                        + "zamknięta sama przejdzie do wprowadzonych po raporcie dokumentów");
            } else if (event.status() == AgentMacroStatus.DONE) {
                finish(delivery);
                ksefInvoices.setEntered(delivery.getStoreId(), delivery.getKsefInvoiceId(), true,
                        delivery.getEntryStartedBy());
            } else {
                delivery.failed("Makro zamknięcia dostawy: " + switch (event.status()) {
                    case CANCELLED -> "anulowane";
                    case NO_COMPUTER -> "brak wolnego komputera sklepu";
                    default -> "błąd (protokół makra w Agencie sklepu)";
                } + ". Kliknij „Zamknij dostawę”, żeby spróbować jeszcze raz");
            }
        }));
    }

    /**
     * Zamknięcie dostaw sklepu z wydrukiem jednym makrem: wpisy z kolejki zamknięć (z ich plików XML). Dostawa bez
     * wpisu dostaje błąd, reszta idzie dalej. Zwraca liczbę dostaw zleconych do zamknięcia.
     *
     * <p>Nowe artykuły faktury muszą być potwierdzone (makro „Wczytaj nowe artykuły” albo pracownik), inaczej program
     * sklepu przyjmie dokument z artykułami, których jeszcze nie ma. Serwer sam ich nie potwierdza: {@code confirmedBy}
     * to pracownik, który potwierdził w oknie „Zamknij dostawę”. Bez niego ręczne zamknięcie ({@code manual}) kończy się
     * 409 z {@code newArticlesPending}, a godzinne makro pomija dostawę z błędem do poprawienia.
     */
    private int startClose(UUID storeId, List<UUID> deliveryIds, UUID confirmedBy, boolean manual) {
        record Closing(UUID deliveryId, UUID closingId, UUID userId, boolean newArticles) {
        }
        List<Closing> all = transaction.execute(status -> {
            List<Closing> result = new ArrayList<>();
            for (UUID deliveryId : deliveryIds) {
                Delivery delivery = load(storeId, deliveryId);
                if (pricesPending(delivery)) {
                    // Zgoda na zamknięcie dopiero po zmianie cen: godzinne makro zostawia dostawę w kolejce.
                    if (manual) {
                        throw ApiException.conflict("Zmiana cen z tej dostawy jeszcze nie weszła do programu sklepu. "
                                + "Poczekaj na makro zmian cen albo oznacz ją jako wgraną we Wprowadzaniu danych "
                                + "(Zmiany cen)");
                    }
                    continue;
                }
                EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
                DataEntryInvoiceClosing closing = closings.findByStoreIdAndDocumentNumberAndDeletedAtIsNull(storeId,
                        proposal.invoiceNumber().strip()).stream()
                        .filter(item -> proposal.exportId().equals(item.getExportId())).findFirst()
                        // Kolejka wskazuje starszy plik tej faktury (zapis z Wprowadzania danych) albo wpis usunięty
                        // lub już zamykany: plik dostawy był zapisany, więc wpis wraca do kolejki z nim (2026-12-18,
                        // KARBO FAS/0577/12/26: wpis z 17.12, dostawa z 18.12 dostawała „Faktury nie ma w kolejce”).
                        .or(() -> delivery.getXmlSavedAt() == null ? Optional.empty()
                                : xml.closingFor(storeId, proposal.exportId()))
                        .orElse(null);
                if (closing == null) {
                    delivery.failed("Faktury nie ma w kolejce zamknięć (Wprowadzanie danych → Zamknij faktury)");
                } else {
                    result.add(new Closing(deliveryId, closing.getId(), delivery.getEntryStartedBy(),
                            closing.isNewArticlesPending()));
                }
            }
            return result;
        });
        if (confirmedBy == null && all.stream().anyMatch(Closing::newArticles)) {
            if (manual) {
                throw ApiException.conflict("Nowe artykuły z tej faktury nie są potwierdzone w programie sklepu")
                        .withProperty("newArticlesPending", true);
            }
            List<UUID> unconfirmed = all.stream().filter(Closing::newArticles).map(Closing::deliveryId).toList();
            transaction.executeWithoutResult(status -> unconfirmed.forEach(id -> load(storeId, id).failed(
                    "Nowe artykuły z faktury nie są potwierdzone w programie sklepu, więc dostawa się nie zamknęła. "
                            + "Wprowadź je (makro „Wczytaj nowe artykuły” albo ręcznie) i kliknij „Zamknij dostawę”")));
        }
        List<Closing> found = all.stream().filter(closing -> confirmedBy != null || !closing.newArticles())
                .toList();
        if (found.isEmpty()) {
            return 0;
        }
        UUID userId = found.getFirst().userId();
        List<UUID> ids = found.stream().map(Closing::deliveryId).toList();
        try {
            List<UUID> toConfirm = found.stream().filter(Closing::newArticles).map(Closing::closingId).toList();
            if (!toConfirm.isEmpty()) {
                productFiles.confirmClosings(storeId, toConfirm, confirmedBy);
            }
            AgentMacroApi.Job job = closeMacro.run(storeId, new AgentMacroApi.InvoiceCloseRequest(
                    found.stream().map(Closing::closingId).toList(), true, true, null), userId);
            transaction.executeWithoutResult(status -> ids.forEach(id -> load(storeId, id).closing(job.id())));
            return ids.size();
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> ids.forEach(id -> load(storeId, id)
                    .failed("Zamknięcie dostawy: " + e.getMessage())));
            return 0;
        }
    }

    // ---------- automat (krok 5)

    /**
     * Dostawy dostawców z automatem: po potwierdzeniu i fakturze podgląd i od razu akceptacja, gdy podgląd nie ma
     * żadnej uwagi (pozycja z uwagą czeka na człowieka w Nowych dostawach).
     */
    public int autoEnter() {
        record Ready(UUID storeId, UUID id, UUID userId) {
        }
        List<Ready> ready = transaction.execute(status -> {
            List<Delivery> found = deliveries.findReadyForEntry(Instant.now().minus(DeliveryInvoiceService.LOOKBACK));
            List<Ready> result = new ArrayList<>();
            for (Delivery delivery : found) {
                boolean auto = supplierSettings.findOfSupplier(delivery.getStoreId(), delivery.getSupplier().getId())
                        .map(IntakeSupplierSettings::isAutoEntry).orElse(false);
                if (auto && delivery.getConfirmedBy() != null && DeliveryProgressService.READY.equals(
                        DeliveryProgressService.stage(delivery, !progress.entered(delivery.getStoreId(),
                                List.of(delivery.getKsefInvoiceId())).isEmpty()))) {
                    result.add(new Ready(delivery.getStoreId(), delivery.getId(), delivery.getConfirmedBy().getId()));
                }
            }
            return result;
        });
        int entered = 0;
        for (Ready item : ready) {
            try {
                if (propose(item.storeId(), item.id(), item.userId()) != EntryState.PREVIEW) {
                    continue;
                }
                EntryProposal proposal = transaction.execute(status -> json.readValue(
                        load(item.storeId(), item.id()).getEntryProposal(), EntryProposal.class));
                boolean clean = proposal.flags().isEmpty()
                        && proposal.lines().stream().allMatch(line -> line.flags().isEmpty() && !line.manual()
                                && (line.known() || !SuggestionStatus.TO_CHECK.name().equals(line.suggestionStatus())));
                if (clean) {
                    accept(item.storeId(), item.id(), new EntryAcceptRequest(List.of()), item.userId(), true);
                    entered++;
                }
            } catch (ApiException e) {
                log.info("Automat dostawy {}: {}", item.id(), e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Automat dostawy {}", item.id(), e);
            }
        }
        return entered;
    }

    /**
     * Cena pozycji podglądu po zmianie podrodziny (nowy artykuł bez pewnej podrodziny nie miał z czego policzyć ceny)
     * albo ceny zakupu sztuki; liczona tak samo jak przy tworzeniu podglądu. {@code forKitchen}: nowy artykuł z
     * włączonym „Na kuchnię” (marża {@link KitchenArticles#MARGIN}).
     */
    public EntryPriceResponse linePrice(UUID storeId, UUID deliveryId, int lineNo, String subfamily,
            BigDecimal unitNet, boolean forKitchen) {
        EntryProposal proposal = proposal(storeId, deliveryId);
        EntryProposal.Line line = proposal.lines().stream().filter(item -> item.no() == lineNo).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej pozycji w podglądzie"));
        String code = blank(subfamily) ? line.subfamilyCode() : subfamily.strip();
        BigDecimal net = unitNet != null && unitNet.signum() > 0 ? unitNet : line.unitNet();
        boolean newForKitchen = forKitchen && !line.known();
        Pricing base = pricing(storeId, proposal.supplierId());
        Pricing pricing = newForKitchen ? base.forKitchen() : base;
        Clearance clearance = line.known() || newForKitchen ? null : clearance(net, code, similar(storeId,
                proposal.sellerNip(), proposal.supplierCode(), line.invoiceName(), List.of()));
        Price price = banderole(normalPrice(price(line.known(), line.cadencierPrice(), net, line.vatPercent(), code,
                line.currentSalePrice(), pricing), clearance, line.vatPercent(), code, pricing), line.invoiceName(),
                net, line.vatPercent());
        return new EntryPriceResponse(price.suggested(), price.salePrice(), price.source());
    }

    /**
     * Artykuł pozycji da się zmienić w podglądzie: bez artykułu (AI nic nie znalazło), bez EAN-u połączona przez AI
     * albo człowieka, nowy kod EAN uznany przez AI za artykuł z kartoteki i nowy artykuł. Pozycja z EAN-em z kartoteki
     * zostaje (EAN mówi, co to jest).
     */
    private static boolean changeable(EntryProposal.Line line) {
        return line.manual() || line.linkCode() != null || line.extraEan() != null || !line.known();
    }

    /**
     * EAN z faktury pozycji, gdy go miała (nowy kod artykułu z kartoteki albo nowy artykuł z tym EAN-em); {@code null}
     * dla pozycji bez EAN-u, także zamienionej w podglądzie na nowy artykuł z EAN-em z opakowania (ma wtedy kod
     * przypięcia inny niż ten EAN).
     */
    private static String invoiceEan(EntryProposal.Line line) {
        if (line.extraEan() != null) {
            return line.extraEan();
        }
        if (!line.known() && !line.manual() && line.ean() != null
                && (line.linkCode() == null || line.linkCode().equals(DataEntryLinkService.code(line.ean())))) {
            return line.ean();
        }
        return null;
    }

    /** Uwagi pozycji, które zależą od artykułu: po zmianie artykułu liczą się od nowa. */
    private static List<String> keptFlags(EntryProposal.Line line) {
        return new ArrayList<>(line.flags().stream()
                .filter(flag -> !flag.contains("artykułu w kartotece") && !flag.startsWith("Anomalia")
                        && !flag.startsWith("Nowy artykuł") && !flag.startsWith(WEIGHT_INVOICED)
                        && !flag.startsWith("Nowy EAN") && !flag.startsWith("Cena zakupu")
                        && !flag.startsWith("Stawka VAT") && !flag.startsWith("Brak ceny")
                        && !flag.startsWith("Cena sprzedaży poniżej") && !flag.startsWith("Za wysoka marża")
                        && !flag.startsWith("Sztuk w opakowaniu")
                        && !flag.startsWith("Jednostka"))
                .toList());
    }

    /**
     * Artykuł pozycji wybrany przez człowieka w podglądzie (patrz {@link #changeable}): także zamiast źle połączonego
     * przez AI. Pozycja liczy się od nowa jak artykuł z kartoteki (opakowanie z ceny zakupu, uwagi, cena sugerowana,
     * kaucja), a przypięcie kodu dostawcy zapisuje się dopiero po zatwierdzeniu. Pozycja z EAN-em z faktury dostaje go
     * jako nowy kod artykułu (dopisze go makro po zatwierdzeniu). Gdy każda pozycja ma artykuł, dostawa przechodzi ze
     * stanu „ręcznie” do podglądu.
     */
    public void pickArticle(UUID storeId, UUID deliveryId, int lineNo, String itm8) {
        pickArticle(storeId, deliveryId, lineNo, itm8, null);
    }

    /**
     * Jak {@link #pickArticle(UUID, UUID, int, String)}, a bez ITM8 artykuł po EAN-ie: także wprowadzony do programu
     * sklepu, którego nie ma jeszcze w kartotece (czeka na raport, potwierdzony przez pracownika albo makro). Taki
     * artykuł nie ma ITM8, więc przypięcia kodu dostawcy nie da się zapisać; pozycja idzie z jego EAN-em.
     */
    public void pickArticle(UUID storeId, UUID deliveryId, int lineNo, String itm8, String ean) {
        transaction.executeWithoutResult(status -> {
            Delivery delivery = editable(storeId, deliveryId);
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            EntryProposal.Line line = line(proposal, lineNo);
            if (!changeable(line)) {
                throw ApiException.conflict("Ta pozycja ma EAN artykułu z kartoteki, więc artykułu się nie zmienia");
            }
            CatalogProduct catalog;
            String articleEan;
            Short depositCode;
            if (!blank(itm8)) {
                Product product = products.findByStoreIdAndItm8(storeId, itm8.strip())
                        .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu w kartotece"));
                if (blank(product.getEan())) {
                    throw ApiException.badRequest("Artykuł nie ma EAN-u, więc nie trafi do pliku faktury");
                }
                catalog = DataEntryLinkService.ownProduct(product,
                        dataEntry.lookup(storeId, List.of(product.getEan())));
                articleEan = blank(catalog.ean()) ? product.getEan() : catalog.ean();
                depositCode = product.getDepositCode();
            } else {
                String key = ean == null ? "" : ean.strip().replaceFirst("^0+", "");
                catalog = key.isEmpty() ? null
                        : dataEntry.lookup(storeId, List.of(key)).stream().findFirst().orElse(null);
                if (catalog == null) {
                    throw ApiException.notFound("Nie znaleziono artykułu z EAN-em " + key
                            + " w kartotece ani wśród wprowadzonych");
                }
                articleEan = catalog.ean();
                depositCode = catalog.itm8() == null ? null : products.findByStoreIdAndItm8(storeId, catalog.itm8())
                        .map(Product::getDepositCode).orElse(null);
            }
            boolean pending = catalog.itm8() == null;
            String template = producerTemplate(line);
            String invoiceEan = template != null ? template : invoiceEan(line);
            String code = template != null ? stableCode(line.supplierCode(), line.invoiceName())
                    : invoiceEan != null ? DataEntryLinkService.code(invoiceEan)
                    : line.linkCode() != null ? line.linkCode()
                            : DataEntryLinkService.code(line.supplierCode() != null ? line.supplierCode()
                                    : line.invoiceName());
            if (!pending && (code.isEmpty() || blank(proposal.sellerNip()))) {
                throw ApiException.conflict("Pozycja nie ma kodu albo faktura NIP-u dostawcy, więc nie da się jej "
                        + "przypiąć. Wprowadź fakturę we Wprowadzaniu danych");
            }
            BigDecimal drop = storeSettings.findById(storeId).map(IntakeStoreSettings::getPriceDropPercent)
                    .orElse(IntakeStoreSettings.DEFAULT_PRICE_DROP);

            List<String> flags = keptFlags(line);
            String extraEan = invoiceEan != null && !invoiceEan.equals(catalog.ean())
                    && !invoiceEan.equals(articleEan) ? invoiceEan : null;
            String newEan = null;
            if (extraEan != null && template != null) {
                flags.add(producerCodeFlag(template, catalog));
            } else if (extraEan != null) {
                newEan = extraEan;
            }
            List<EntryProposal.RecentPurchase> recent = catalog.itm8() == null ? List.of()
                    : purchaseHistory.recent(storeId, List.of(catalog.itm8())).getOrDefault(catalog.itm8(), List.of());
            String weightNote = null;
            BigDecimal content = LooseGoods.invoicedPerKg(line.invoiceUnit())
                    ? packWeight(catalog, articleEan, line.invoiceName()) : null;
            WeightInvoiced.Pieces pieces = content == null ? null : WeightInvoiced.pieces(line.invoiceQuantity(),
                    line.invoiceUnitNet(), line.lineNet(), content, previous(recent, catalog.purchasePrice()));
            if (pieces != null) {
                String text = weightText(line.invoiceQuantity(), line.invoiceUnitNet(), content, pieces);
                if (pieces.confirmed()) {
                    weightNote = text;
                } else {
                    flags.add(text);
                }
                line = inPieces(line, pieces);
            }
            Integer pack = pieceOrKg(line.invoiceUnit()) ? Integer.valueOf(1) : null;
            String packSource = null;
            if (pack == null) {
                Pack known = knownPack(line.invoiceUnitNet(), catalog, recent, line.invoiceName());
                if (known != null) {
                    pack = known.size();
                    packSource = known.source();
                    flags.removeIf(flag -> flag.startsWith("Sztuk w opakowaniu") || flag.startsWith("Jednostka"));
                    if (known.flag() != null) {
                        flags.add(known.flag());
                    }
                } else {
                    pack = line.packSize();
                    packSource = line.packSource();
                    // Uwagi opakowania z poprzedniego artykułu zostają, bo liczba też została.
                    line.flags().stream()
                            .filter(flag -> flag.startsWith("Sztuk w opakowaniu") || flag.startsWith("Jednostka"))
                            .forEach(flags::add);
                }
            }
            if (newEan != null) {
                flags.add(pack != null && pack > 1
                        ? "Nowy EAN " + newEan + " to artykuł " + catalog.name() + " po " + pack + " szt.: jeśli to kod"
                                + " całego opakowania i tak się sprzedaje, dopisz go w Mercalys z opakowaniem " + pack
                        : newEanFlag(storeId, newEan, catalog, articleEan, ""));
            }
            int divisor = pack == null ? 1 : pack;
            BigDecimal quantity = line.invoiceQuantity() == null ? null
                    : line.invoiceQuantity().multiply(BigDecimal.valueOf(divisor));
            BigDecimal unitNet = perPiece(line.invoiceUnitNet(), divisor);
            BigDecimal vat = line.vatPercent() != null ? line.vatPercent() : catalog.catalogVat();
            BigDecimal previous = previous(recent, catalog.purchasePrice());
            catalogFlags(previous, !recent.isEmpty(), unitNet, vat, catalog.catalogVat(), drop, flags);
            EntryProposal.Kitchen forKitchen = KitchenArticles.mark(
                    kitchen.remembered(storeId, proposal.sellerNip(), java.util.Arrays.asList(articleEan))
                            .get(KitchenArticles.key(articleEan)),
                    KitchenArticles.known(kitchen.ofSupplier(storeId, proposal.supplierCode()), catalog.itm8(),
                            recent));
            boolean vegetable = proposal.fresh() || vegetable(catalog.subfamilyCode());
            Price price = vegetable ? new Price(null, catalog.salePrice(), VEGETABLE_SOURCE)
                    : banderole(price(true, catalog.cadencierPrice(), unitNet, vat, catalog.subfamilyCode(),
                            catalog.salePrice(), pricing(storeId, proposal.supplierId())), line.invoiceName(),
                            unitNet, vat);
            if (price.salePrice() == null && !vegetable) {
                flags.add("Brak ceny sprzedaży: wpisz ją");
            }
            BigDecimal margin = price.salePrice() != null && unitNet != null && vat != null
                    ? Margin.percent(price.salePrice(), vat, unitNet, 2) : null;
            if (margin != null && margin.signum() < 0 && !vegetable) {
                flags.add("Cena sprzedaży poniżej ceny zakupu");
            }
            boolean promotion = catalog.promoPrice() != null && catalog.promoTo() != null
                    && !catalog.promoTo().isBefore(LocalDate.now(StoreTime.ZONE));
            String high = vegetable || price.source() != null && price.source().startsWith("Cena z banderoli") ? null
                    : highMargin(margin, forKitchen != null ? KitchenArticles.MARGIN
                            : requiredMargin(catalog.subfamilyCode(), pricing(storeId, proposal.supplierId())),
                            promotion);
            if (high != null) {
                flags.add(high);
            }
            List<String> notes = new ArrayList<>(line.notes() == null ? List.of() : line.notes().stream()
                    .filter(note -> !note.startsWith("Bez EAN-u") && !note.startsWith("Nazwa")
                            && !note.startsWith("Artykuł wybrany") && !note.startsWith("Nowy artykuł dodany")
                            && !note.startsWith("Kod 24") && !note.startsWith("Towar na wagę"))
                    .toList());
            if (weightNote != null) {
                notes.add(weightNote);
            }
            notes.add(pending ? "Artykuł wybrany ręcznie spośród wprowadzonych, które czekają na raport kartoteki"
                    : "Artykuł wybrany ręcznie; przypięcie kodu zapisze się po zatwierdzeniu");
            EntryProposal.Line picked = new EntryProposal.Line(line.no(), line.invoiceName(), line.invoiceUnit(),
                    articleEan, catalog.itm8(), catalog.name(),
                    catalog.brand(), true, code, line.invoiceQuantity(), line.invoiceUnitNet(), pack,
                    pack == null || divisor == 1 ? null : packSource, quantity, unitNet, line.lineNet(), vat,
                    catalog.catalogVat(), previous, catalog.salePrice(), catalog.cadencierPrice(),
                    price.suggested(), price.salePrice(), price.source(), margin, catalog.subfamilyCode(), List.of(),
                    catalog.unit(), catalog.netContent(), null, null, line.supplierCode(), line.cn(), flags, false,
                    depositCode, null, extraEan, notes, true, recent, forKitchen);
            replaceLine(storeId, delivery, proposal, picked);
        });
    }

    /**
     * Pozycja zamieniona przez człowieka w podglądzie na nowy artykuł z EAN-em z opakowania: AI nie znalazło
     * artykułu w kartotece albo połączyło pozycję ze złym. Nazwę, markę i podrodzinę podpowiada model jak przy nowych
     * artykułach faktury (bez odpowiedzi nazwa z faktury i podrodzina do wyboru), cenę liczy się jak dla nowego
     * artykułu. EAN z kartoteki albo artykułu wprowadzonego, który czeka na raport, daje pozycji ten artykuł.
     */
    public void newArticle(UUID storeId, UUID deliveryId, int lineNo, String rawEan, UUID userId) {
        String ean = rawEan == null ? "" : rawEan.replaceAll("\\s", "");
        if (!ean.matches("\\d{8,14}")) {
            throw ApiException.badRequest("Wpisz albo zeskanuj kod kreskowy z opakowania (8-13 cyfr)");
        }
        EntryProposal before = transaction.execute(status -> {
            Delivery delivery = editable(storeId, deliveryId);
            return json.readValue(delivery.getEntryProposal(), EntryProposal.class);
        });
        EntryProposal.Line line = line(before, lineNo);
        if (!changeable(line)) {
            throw ApiException.conflict("Ta pozycja ma EAN artykułu z kartoteki, więc artykułu się nie zmienia");
        }
        // Kod z opakowania jest już w kartotece albo wśród wprowadzonych, które czekają na raport: to ten artykuł.
        if (!dataEntry.lookup(storeId, List.of(ean)).isEmpty()) {
            pickArticle(storeId, deliveryId, lineNo, null, ean);
            return;
        }
        if (!validNewEan(ean)) {
            throw ApiException.badRequest("Błędny EAN " + ean + " (zła cyfra kontrolna): sprawdź kod z opakowania");
        }
        String taken = scaleCodeTaken(before, lineNo, ean);
        if (taken != null) {
            throw ApiException.conflict(taken);
        }

        SuggestionResponse.Suggestion suggestion = null;
        if (!blank(line.invoiceName())) {
            try {
                suggestion = suggestions.suggest(storeId, new SuggestionRequest(before.invoiceId(),
                        before.sellerNip(), before.sellerName(), List.of(),
                        List.of(new SuggestionRequest.Item(String.valueOf(lineNo), cut(ean, 14),
                                cut(line.invoiceName(), 500), cut(line.invoiceUnit(), 20), line.invoiceQuantity(),
                                line.invoiceUnitNet()))),
                        userId).items().stream().findFirst().orElse(null);
            } catch (RuntimeException e) {
                log.warn("AI: nowy artykuł z podglądu dostawy {}", deliveryId, e);
            }
        }

        List<String> flags = keptFlags(line);
        List<String> notes = new ArrayList<>(line.notes() == null ? List.of() : line.notes().stream()
                .filter(note -> !note.startsWith("Bez EAN-u") && !note.startsWith("Nazwa")
                        && !note.startsWith("Artykuł wybrany") && !note.startsWith("Nowy artykuł dodany")
                        && !note.startsWith("Kod 24")).toList());
        Integer pack = pieceOrKg(line.invoiceUnit()) ? Integer.valueOf(1) : null;
        String packSource = null;
        if (pack == null) {
            Pack known = knownPack(line.invoiceUnitNet(), (BigDecimal) null, line.invoiceName());
            if (known != null) {
                pack = known.size();
                packSource = known.source();
            } else {
                flags.add("Jednostka „" + line.invoiceUnit() + "”: sprawdź, ile sztuk jest w opakowaniu");
            }
        }
        int divisor = pack == null ? 1 : pack;
        BigDecimal quantity = line.invoiceQuantity() == null ? null
                : line.invoiceQuantity().multiply(BigDecimal.valueOf(divisor));
        BigDecimal unitNet = perPiece(line.invoiceUnitNet(), divisor);
        BigDecimal vat = line.vatPercent();

        String subfamily = suggestion == null ? null : suggestion.subfamilyCode();
        List<String> proposals = suggestion == null ? List.of()
                : suggestion.proposals().stream().map(SuggestionResponse.Proposal::code).toList();
        // Kod 24 = towar na wagę: kg, a wędlina albo ser z nazwy idzie do rejonu lady tradycyjnej.
        boolean scale = scaleCode24(ean) != null;
        String region = scale ? WeighedGoods.region(line.invoiceName()) : null;
        if (region != null) {
            subfamily = weighedSubfamily(region, subfamily, proposals,
                    links.suggestions(storeId, line.invoiceName(), null).stream().limit(LINK_CANDIDATES).toList());
        }
        if (blank(subfamily)) {
            flags.add("Nowy artykuł: wybierz podrodzinę");
        }
        if (!scale && suggestion != null && suggestion.unitMismatch()) {
            flags.add("Nowy artykuł: model podał inną miarę niż faktura");
        }
        String unit = scale ? "kg" : suggestion != null ? suggestion.unit() : null;
        BigDecimal netContent = scale ? BigDecimal.ONE : suggestion != null ? suggestion.netContent() : null;
        String name = suggestion != null ? suggestion.name() : null;
        boolean loose = scale || LooseGoods.matches(subfamily, line.invoiceUnit(), name, line.invoiceName());
        if (loose && LooseGoods.invoicedPerKg(line.invoiceUnit())) {
            unit = Measure.KG;
            netContent = BigDecimal.ONE;
        }
        Measure measure = Measure.of(unit, netContent);
        if (blank(name)) {
            name = ArticleName.clean(line.invoiceName(), null, measure != null ? measure : Measure.piece());
            notes.add("Nazwa z faktury: AI nie podało nazwy");
        }
        name = ArticleName.withoutDots(loose ? LooseGoods.withoutMeasure(name) : name);
        if (name.length() > NAME_LIMIT) {
            name = ArticleName.fit(name, measure, NAME_LIMIT);
            notes.add("Nazwa skrócona do " + NAME_LIMIT + " znaków");
        }
        Pricing pricing = pricing(storeId, before.supplierId());
        Clearance clearance = clearance(unitNet, subfamily, similar(storeId, before.sellerNip(),
                before.supplierCode(), line.invoiceName(), List.of()));
        Price price = banderole(normalPrice(price(false, null, unitNet, vat, subfamily, null, pricing), clearance,
                vat, subfamily, pricing), line.invoiceName(), unitNet, vat);
        if (price.salePrice() == null) {
            flags.add("Brak ceny sprzedaży: wpisz ją");
        }
        BigDecimal margin = price.salePrice() != null && unitNet != null && vat != null
                ? Margin.percent(price.salePrice(), vat, unitNet, 2) : null;
        if (margin != null && margin.signum() < 0) {
            flags.add("Cena sprzedaży poniżej ceny zakupu");
        }
        if (clearance != null) {
            flags.add(clearance.flag());
        } else if (price.source() == null || !price.source().startsWith("Cena z banderoli")) {
            String high = highMargin(margin, requiredMargin(subfamily, pricing), false);
            if (high != null) {
                flags.add(high);
            }
        }
        notes.add("Nowy artykuł dodany ręcznie z EAN-em " + ean);
        if (scale) {
            notes.add("Kod 24 (towar na wagę): jednostka kg; PLU założy automat PLU na kodach priorytetowych "
                    + "(rejony 32/33) po raporcie kartoteki, w innych rejonach załóż je w Mercalys");
        }
        // Kod przypięcia pozycji bez EAN-u zostaje: po „Zmień artykuł” znowu przypnie się ten sam kod dostawcy.
        String code = producerTemplate(line) != null ? stableCode(line.supplierCode(), line.invoiceName())
                : line.extraEan() != null ? DataEntryLinkService.code(line.extraEan())
                : invoiceEan(line) != null ? null : line.linkCode();
        EntryProposal.Line created = new EntryProposal.Line(line.no(), line.invoiceName(), line.invoiceUnit(), ean,
                null, name, suggestion != null ? suggestion.brand() : null, false, code, line.invoiceQuantity(),
                line.invoiceUnitNet(), pack, pack == null || divisor == 1 ? null : packSource, quantity, unitNet,
                line.lineNet(), vat, null, null, null, null, price.suggested(), price.salePrice(), price.source(),
                margin, subfamily, proposals, unit, netContent,
                suggestion == null || suggestion.status() == null ? null : suggestion.status().name(),
                suggestion == null ? null : suggestion.id(), line.supplierCode(), line.cn(), flags, false, null,
                null, null, notes, true, List.of(), null);

        transaction.executeWithoutResult(status -> {
            Delivery delivery = editable(storeId, deliveryId);
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            replaceLine(storeId, delivery, proposal, created);
        });
    }

    /** Artykuł z kodu 24 (towar na wagę): pierwsze 6 cyfr kodu, inaczej {@code null}. */
    public static String scaleCode24(String ean) {
        String plain = ean == null ? "" : ean.replaceFirst("^0+", "");
        return plain.matches("24\\d{10,11}") ? plain.substring(0, 6) : null;
    }

    /**
     * Kod 24 nowego artykułu, który ma już inna pozycja tego podglądu (wolne kody z serwera nie wiedzą o pozycjach,
     * które czekają na zatwierdzenie): opis błędu, inaczej {@code null}.
     */
    static String scaleCodeTaken(EntryProposal proposal, int lineNo, String ean) {
        String code = scaleCode24(ean);
        if (code == null) {
            return null;
        }
        return proposal.lines().stream()
                .filter(other -> other.no() != lineNo && code.equals(scaleCode24(other.ean())))
                .findFirst()
                .map(other -> "Kod " + code + " ma już pozycja " + other.no() + " („" + other.invoiceName()
                        + "”): weź inny wolny kod 24")
                .orElse(null);
    }

    /** Dostawa, której podgląd da się zmieniać (podgląd albo stan „ręcznie”). */
    private Delivery editable(UUID storeId, UUID deliveryId) {
        Delivery delivery = load(storeId, deliveryId);
        if (delivery.getEntryState() != EntryState.PREVIEW && delivery.getEntryState() != EntryState.MANUAL) {
            throw ApiException.conflict("Podgląd jest nieaktualny. Odśwież stronę");
        }
        return delivery;
    }

    private static EntryProposal.Line line(EntryProposal proposal, int lineNo) {
        return proposal.lines().stream().filter(item -> item.no() == lineNo).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej pozycji w podglądzie"));
    }

    /** Podmienia pozycję podglądu, liczy od nowa kaucje całej faktury i stan „ręcznie”. */
    private void replaceLine(UUID storeId, Delivery delivery, EntryProposal proposal, EntryProposal.Line replaced) {
        int lineNo = replaced.no();
        List<EntryProposal.Line> lines = proposal.lines().stream()
                .map(item -> item.no() == lineNo ? replaced : item).toList();
        List<String> invoiceFlags = new ArrayList<>(proposal.flags());
        BigDecimal invoiceDeposit = proposal.invoiceDeposit();
        BigDecimal expectedDeposit = proposal.expectedDeposit();
        if (invoiceDeposit != null) {
            List<DepositCheck.Kind> kinds = depositKinds.findAllByStore(storeId).stream()
                    .map(kind -> new DepositCheck.Kind(kind.getCode(), kind.getName(), kind.getValue())).toList();
            DepositCheck.Result deposit = DepositCheck.check(lines.stream().filter(item -> !item.manual())
                    .map(item -> new DepositCheck.Item(item.no(), item.known(), item.catalogDepositCode(),
                            item.quantity(), item.invoiceName() + " " + (item.name() == null ? "" : item.name()),
                            !item.known() && (item.depositCode() != null
                                    || ArticleName.mentionsDeposit(item.invoiceName()))))
                    .toList(), kinds, invoiceDeposit);
            invoiceFlags.removeIf(flag -> flag.startsWith("Kaucja"));
            if (deposit.problem() != null) {
                invoiceFlags.add(deposit.problem());
            }
            lines = lines.stream().map(item -> withDeposit(item, deposit.toSet().get(item.no()))).toList();
            invoiceDeposit = deposit.invoiceDeposit();
            expectedDeposit = deposit.expected();
        }
        EntryProposal next = new EntryProposal(proposal.invoiceId(), proposal.invoiceNumber(),
                proposal.issueDate(), proposal.sellerName(), proposal.sellerNip(), proposal.supplierId(),
                proposal.supplierCode(), proposal.fresh(), proposal.invoiceNet(), proposal.linesNet(),
                invoiceFlags, lines, proposal.skippedDeposits(), null, proposal.createdAt(), invoiceDeposit,
                expectedDeposit);
        String error = manualError(lines);
        delivery.updateProposal(error == null ? EntryState.PREVIEW : EntryState.MANUAL,
                json.writeValueAsString(next), error);
    }

    /** Podgląd dostawy do strony (zapisany JSON). */
    public EntryProposal proposal(UUID storeId, UUID deliveryId) {
        return transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            if (delivery.getEntryProposal() == null) {
                throw ApiException.notFound("Dostawa nie ma podglądu");
            }
            return json.readValue(delivery.getEntryProposal(), EntryProposal.class);
        });
    }

    // ---------- pomocnicze

    public static boolean pieceOrKg(String unit) {
        String plain = unit == null ? "" : unit.strip().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        return PIECE_OR_KG.contains(plain);
    }

    /** Sztuk w opakowaniu bez modelu, skąd ta liczba i uwaga, gdy nazwa i kartoteka podają różne. */
    public record Pack(int size, String source, String flag) {
    }

    /**
     * Jak {@link #knownPack(BigDecimal, BigDecimal, BigDecimal, String)}, a artykuł na wagę najpierw z wagi w nazwie.
     * {@code recent}: ostatnie przyjęcia PZ artykułu.
     */
    private static Pack knownPack(BigDecimal unitNet, CatalogProduct product,
            List<EntryProposal.RecentPurchase> recent, String invoiceName) {
        Pack weight = product == null ? null
                : weightPack(invoiceName, product.name(), product.unit(), product.netContent());
        return weight != null ? weight
                : knownPack(unitNet, product == null ? null : product.purchasePrice(),
                        PurchaseHistory.reference(recent), invoiceName);
    }

    /** Jak {@link #knownPack(BigDecimal, BigDecimal, BigDecimal, String)} bez ostatnich przyjęć. */
    public static Pack knownPack(BigDecimal unitNet, BigDecimal catalogPurchase, String invoiceName) {
        return knownPack(unitNet, catalogPurchase, null, invoiceName);
    }

    /**
     * Kilogramów w opakowaniu artykułu sprzedawanego na wagę (kg, waga 1), gdy nazwa z faktury podaje wagę ponad 1 kg:
     * „Papryka czerwona kl.I -5kg” za 73,33 zł/op to 5 kg. Cena zakupu warzyw w kartotece zmienia się co kilka dni
     * (7,90 zł dawało 9 kg), więc liczy się nazwa. Niepełne kilogramy są do sprawdzenia, bo dzielimy przez liczbę
     * całkowitą. {@code null}: artykuł nie jest na wagę (też z własną wagą w nazwie), opis kartonu albo brak wagi.
     */
    public static Pack weightPack(String invoiceName, String articleName, String unit, BigDecimal netContent) {
        if (!Measure.KG.equals(Measure.normalizeUnit(unit)) || netContent == null
                || netContent.compareTo(BigDecimal.ONE) != 0 || Measure.parse(articleName) != null
                || PackCount.cartonFromName(invoiceName) != null) {
            return null;
        }
        Measure weight = Measure.parse(invoiceName);
        if (weight == null || !Measure.KG.equals(weight.unit())
                || weight.netContent().compareTo(BigDecimal.ONE) <= 0) {
            return null;
        }
        int size = weight.netContent().setScale(0, RoundingMode.HALF_UP).intValue();
        boolean whole = weight.netContent().compareTo(BigDecimal.valueOf(size)) == 0;
        return new Pack(size, "Z wagi w nazwie pozycji", whole ? null
                : "Sztuk w opakowaniu: nazwa pozycji podaje " + weight.label() + ", a liczba musi być całkowita: sprawdź");
    }

    /**
     * Sztuk w opakowaniu bez modelu: opis kartonu z nazwy („/10/”, „12SZT”) przed ceną zakupu w kartotece, bo ta bywa
     * nieaktualna albo wpisana za karton (papierosy po podwyżce: 185,24 zł za karton /10/ i 14,81 zł w kartotece dawały
     * 13 paczek). Gdy obie liczby są i się różnią, pozycja jest do sprawdzenia. Wielopak z nazwy („12X150G”) dopiero po
     * kartotece, bo w kartotece bywa jedną sztuką. {@code null}: model.
     * <p>
     * Najpierw jednak cena z ostatnich przyjęć PZ ({@code recentPurchase}, {@link PackCount#fromPrices}): to cena
     * jednostki, w której sklep naprawdę przyjmuje towar, a nazwa sama myli, bo podaje też zawartość opakowania
     * sprzedawanego w całości (faktura Czachorowskiego FS 1505/MAG/12/2026: „Jaja … L 10 szt” po 8,50 zł za op. przy
     * przyjęciach po 8,99 zł dawały 180 sztuk po 0,85 zł zamiast 18 opakowań).
     */
    public static Pack knownPack(BigDecimal unitNet, BigDecimal catalogPurchase, BigDecimal recentPurchase,
            String invoiceName) {
        Integer byPrice = PackCount.fromPrices(unitNet, recentPurchase, invoiceName);
        if (byPrice != null) {
            return new Pack(byPrice, "Z ceny ostatnich przyjęć", null);
        }
        Integer fromCatalog = packFromCatalog(unitNet, catalogPurchase);
        Integer carton = PackCount.cartonFromName(invoiceName);
        if (carton != null) {
            String flag = fromCatalog == null || fromCatalog.equals(carton) ? null
                    : "Sztuk w opakowaniu: nazwa pozycji podaje " + carton + ", a cena zakupu z kartoteki ("
                            + money(catalogPurchase) + " zł) wskazuje " + fromCatalog + ": sprawdź";
            return new Pack(carton, "Z nazwy pozycji", flag);
        }
        if (fromCatalog != null) {
            return new Pack(fromCatalog, "Z ceny zakupu w kartotece", null);
        }
        Integer fromName = PackCount.fromName(invoiceName);
        return fromName == null ? null : new Pack(fromName, "Z nazwy pozycji", null);
    }

    /** „opakowań w kartonie/sztuk w opakowaniu” w nazwie: „M33 10/8 (CE)” (JORGE). */
    private static final Pattern CARTON_AND_PIECES =
            Pattern.compile("(?<![\\d,.])(\\d{1,4})/(\\d{1,3})(?![\\d,./]|\\s*(?:ML|L|G|KG|CL|M)\\b)",
                    Pattern.CASE_INSENSITIVE);

    /**
     * Opakowanie sprzedawane w całości: „M33 10/8” to karton z 10 opakowaniami po 8 sztuk w środku, więc gdy faktura
     * liczy opakowania (opk), a ich ilość to pełne kartony (10, 20), jednostką z faktury jest to, co kupuje klient.
     * Sprawdzone na przyjęciach faktur JORGE 12/03/2026/12 i 69/03/2026/12 (14.12.2026 dzieliliśmy tu przez 8, błędnie).
     * {@code null}: nazwa tego nie podaje.
     */
    public static Pack retailPack(String invoiceName, String invoiceUnit, BigDecimal quantity) {
        if (invoiceName == null || invoiceUnit == null || !invoiceUnit.strip().toLowerCase(Locale.ROOT).startsWith("op")
                || quantity == null || quantity.signum() <= 0) {
            return null;
        }
        Matcher matcher = CARTON_AND_PIECES.matcher(invoiceName);
        while (matcher.find()) {
            int packs = Integer.parseInt(matcher.group(1));
            if (packs >= 2 && quantity.remainder(BigDecimal.valueOf(packs)).signum() == 0) {
                return new Pack(1, "Całe opakowanie (zapis w nazwie: opakowań w kartonie/sztuk w środku)", null);
            }
        }
        return null;
    }

    /** Cena opakowania to prawie dokładnie wielokrotność ceny sztuki z kartoteki (±5%): to tyle sztuk. */
    static Integer packFromCatalog(BigDecimal unitNet, BigDecimal catalogPurchase) {
        if (unitNet == null || catalogPurchase == null || catalogPurchase.signum() <= 0) {
            return null;
        }
        BigDecimal ratio = unitNet.divide(catalogPurchase, 4, RoundingMode.HALF_UP);
        int pack = ratio.setScale(0, RoundingMode.HALF_UP).intValue();
        if (pack < 2 || pack > 1000) {
            return pack == 1 && ratio.subtract(BigDecimal.ONE).abs().compareTo(new BigDecimal("0.3")) < 0 ? 1 : null;
        }
        BigDecimal error = ratio.subtract(BigDecimal.valueOf(pack)).abs().divide(BigDecimal.valueOf(pack), 4,
                RoundingMode.HALF_UP);
        return error.compareTo(new BigDecimal("0.05")) <= 0 ? pack : null;
    }

    private Delivery load(UUID storeId, UUID id) {
        return deliveries.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String cut(String value, int max) {
        return value == null ? null : value.length() <= max ? value : value.substring(0, max);
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }
}
