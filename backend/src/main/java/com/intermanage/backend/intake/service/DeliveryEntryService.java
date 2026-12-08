package com.intermanage.backend.intake.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.InvoiceCloseMacroService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.exception.ApiException;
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
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.dataentry.service.DataEntrySuggestionService;
import com.intermanage.backend.dataentry.service.DataEntryXmlService;
import com.intermanage.backend.dataentry.service.PriceRoundingService;
import com.intermanage.backend.dataentry.service.SupplierMarginService;
import com.intermanage.backend.dataentry.service.SupplierSalePriceService;
import com.intermanage.backend.intake.component.DeliveryEntryAssistant;
import com.intermanage.backend.intake.dto.EntryAcceptRequest;
import com.intermanage.backend.intake.dto.EntryProposal;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.entity.IntakeFreshPrice;
import com.intermanage.backend.intake.entity.IntakeStoreSettings;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeFreshPriceRepository;
import com.intermanage.backend.intake.repository.IntakeStoreSettingsRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.nomenclature.service.NomenclatureMarginService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Krok 3 przyjęcia dostaw: „Wprowadź” w Nowych dostawach. Serwer wczytuje fakturę KSeF jak tabela wprowadzania danych,
 * dzieli ceny opakowań (AI), łączy pozycje bez EAN-u z kartoteką (AI), uzupełnia nowe artykuły (AI jak „Uzupełnij z
 * AI”), liczy cenę sugerowaną jak autouzupełnienie i oznacza pozycje do sprawdzenia. Po akceptacji podglądu robi to,
 * co człowiek przy tabeli: plik XML do agenta, zmiana cen (CTRLPRIX, z niej cenówki), plik nowych artykułów (CADBEZP)
 * i zamknięcie dostawy z wydrukiem makrem. Kolejne kroki ruszają same po zapisie pliku i końcu makra.
 */
@Service
public class DeliveryEntryService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryEntryService.class);
    static final String XML_FOLDER = "data-entry-xml";
    private static final String XML_LABEL = "Plik XML faktury";
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    private static final String PRODUCT_FILE_LABEL = "Nowe i zmienione artykuły";
    /** Cena zakupu wyższa o tyle procent od poprzedniej też jest do sprawdzenia. */
    private static final BigDecimal PRICE_RISE_PERCENT = new BigDecimal("50");
    private static final BigDecimal LINE_TOLERANCE = new BigDecimal("0.05");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int LINK_CANDIDATES = 8;
    private static final Set<String> PIECE_OR_KG = Set.of("", "szt", "sztuka", "sztuki", "sztuk", "h87", "c62",
            "pcs", "pc", "st", "kg", "kgm", "kilogram");

    private final DeliveryRepository deliveries;
    private final IntakeStoreSettingsRepository storeSettings;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final IntakeFreshPriceRepository freshPrices;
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
    private final StoreAgentService agents;
    private final InvoiceCloseMacroService closeMacro;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final PushService push;
    private final DeliveryEntryAssistant assistant;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public DeliveryEntryService(DeliveryRepository deliveries, IntakeStoreSettingsRepository storeSettings,
            IntakeSupplierSettingsRepository supplierSettings, IntakeFreshPriceRepository freshPrices,
            DataEntryService dataEntry, DataEntryXmlService xml, DataEntryLinkService links,
            DataEntrySuggestionService suggestions, DataEntryPriceControlService priceControl,
            DataEntryProductFileService productFiles, DataEntryInvoiceClosingRepository closings,
            SupplierMarginService supplierMargins, SupplierSalePriceService supplierPrices,
            NomenclatureMarginService nomenclatureMargins, PriceRoundingService rounding,
            KsefInvoiceService ksefInvoices, DeliveryProgressService progress, DeliveryInvoiceService invoiceService,
            StoreFileQueueService fileQueue, StoreAgentService agents, InvoiceCloseMacroService closeMacro,
            ProductRepository products, AppUserRepository users, PushService push, DeliveryEntryAssistant assistant,
            JsonMapper json, TransactionTemplate transaction) {
        this.deliveries = deliveries;
        this.storeSettings = storeSettings;
        this.supplierSettings = supplierSettings;
        this.freshPrices = freshPrices;
        this.dataEntry = dataEntry;
        this.xml = xml;
        this.links = links;
        this.suggestions = suggestions;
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
        this.agents = agents;
        this.closeMacro = closeMacro;
        this.products = products;
        this.users = users;
        this.push = push;
        this.assistant = assistant;
        this.json = json;
        this.transaction = transaction;
    }

    // ---------- podgląd

    /** Dane dostawy potrzebne do podglądu, zebrane w krótkiej transakcji (AI idzie poza nią). */
    private record Start(UUID invoiceId, UUID supplierId, String supplierCode, boolean fresh,
            BigDecimal priceDropPercent, String correctionNumber) {
    }

    /** Podgląd zmian; zwraca stan po nim (PREVIEW albo MANUAL). Ponowny podgląd zastępuje poprzedni. */
    public EntryState propose(UUID storeId, UUID deliveryId, UUID userId) {
        Start start = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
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
            IntakeSupplierSettings setting = delivery.getSupplier() == null ? null
                    : supplierSettings.findOfSupplier(storeId, delivery.getSupplier().getId()).orElse(null);
            BigDecimal drop = storeSettings.findById(storeId).map(IntakeStoreSettings::getPriceDropPercent)
                    .orElse(IntakeStoreSettings.DEFAULT_PRICE_DROP);
            String correction = delivery.getCorrectionInvoiceId() == null ? null
                    : ksefInvoices.summary(storeId, delivery.getCorrectionInvoiceId()).invoiceNumber();
            return new Start(delivery.getKsefInvoiceId(),
                    delivery.getSupplier() == null ? null : delivery.getSupplier().getId(),
                    delivery.getSupplier() == null ? null : delivery.getSupplier().getCode(),
                    setting != null && setting.isFresh(), drop, correction);
        });
        EntryProposal proposal;
        String manual = null;
        try {
            proposal = build(storeId, start, userId);
            List<String> missing = proposal.lines().stream().filter(EntryProposal.Line::manual)
                    .map(line -> line.no() + ". " + line.invoiceName()).toList();
            if (!missing.isEmpty()) {
                manual = "Wymaga wprowadzenia ręcznego: pozycje bez artykułu w kartotece: "
                        + String.join("; ", missing);
            }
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
            Map<String, BigDecimal> nomenclature, List<PriceRoundingRule> rules) {
    }

    private EntryProposal build(UUID storeId, Start start, UUID userId) {
        KsefInvoiceSummary invoice = ksefInvoices.summary(storeId, start.invoiceId());
        List<DataEntryService.InvoiceLine> source = dataEntry.invoiceLines(storeId, start.invoiceId());
        Pricing pricing = pricing(storeId, start.supplierId());
        List<String> flags = new ArrayList<>();
        if (start.correctionNumber() != null) {
            flags.add("Dostawca wystawił korektę " + start.correctionNumber()
                    + ": po zamknięciu dostawy wprowadź ją w Korektach");
        }

        // Pozycje do wprowadzenia (bez kaucji, które program sklepu dolicza sam).
        List<DataEntryService.InvoiceLine> lines = new ArrayList<>();
        int deposits = 0;
        BigDecimal linesNet = BigDecimal.ZERO;
        for (DataEntryService.InvoiceLine line : source) {
            if (line.source() != null && line.source().net() != null) {
                linesNet = linesNet.add(line.source().net());
            }
            if (line.source() != null && line.source().deposit()) {
                deposits++;
            } else {
                lines.add(line);
            }
        }
        if (invoice.netAmount() != null && linesNet.subtract(invoice.netAmount()).abs().compareTo(LINE_TOLERANCE) > 0) {
            flags.add("Suma pozycji " + money(linesNet) + " zł nie zgadza się z wartością netto faktury "
                    + money(invoice.netAmount()) + " zł");
        }

        // Pozycje bez EAN-u: kandydaci z kartoteki i wybór modelu.
        Map<Integer, CatalogProduct> linked = new HashMap<>();
        Map<Integer, String> linkCodes = new HashMap<>();
        List<DeliveryEntryAssistant.LinkQuestion> linkQuestions = new ArrayList<>();
        Map<Integer, Map<String, CatalogListItem>> candidatesOf = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            DataEntryLine row = lines.get(i).row();
            if (row.product() == null && blank(row.ean())) {
                List<CatalogListItem> found = links.suggestions(storeId, row.invoiceName(), invoice.sellerNip())
                        .stream().limit(LINK_CANDIDATES).toList();
                if (!found.isEmpty()) {
                    candidatesOf.put(i + 1, found.stream()
                            .collect(Collectors.toMap(CatalogListItem::itm8, Function.identity(), (a, b) -> a)));
                    linkQuestions.add(new DeliveryEntryAssistant.LinkQuestion(i + 1, row.invoiceName(),
                            row.fallbackCode(), row.unitNet(), found.stream()
                                    .map(item -> new DeliveryEntryAssistant.Candidate(item.itm8(), item.name(),
                                            item.brand(), item.purchasePrice()))
                                    .toList()));
                }
            }
        }
        if (!linkQuestions.isEmpty() && assistant.available()) {
            try {
                assistant.pickProducts(linkQuestions).forEach((no, itm8) -> {
                    CatalogListItem item = candidatesOf.get(no).get(itm8);
                    DataEntryLine row = lines.get(no - 1).row();
                    String code = DataEntryLinkService.code(row.fallbackCode() != null ? row.fallbackCode()
                            : row.invoiceName());
                    if (item != null && !blank(item.ean()) && !code.isEmpty()) {
                        CatalogProduct product = dataEntry.lookup(storeId, List.of(item.ean())).stream().findFirst()
                                .orElse(null);
                        if (product != null) {
                            linked.put(no, product);
                            linkCodes.put(no, code);
                        }
                    }
                });
            } catch (RuntimeException e) {
                log.warn("AI: artykuły dla pozycji bez EAN-u", e);
            }
        }

        // Opakowania zbiorcze: najpierw z ceny zakupu w kartotece, potem model.
        Map<Integer, Integer> packs = new HashMap<>();
        Map<Integer, String> packSources = new HashMap<>();
        List<DeliveryEntryAssistant.PackQuestion> packQuestions = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            DataEntryLine row = lines.get(i).row();
            if (pieceOrKg(row.invoiceUnit()) || row.unitNet() == null) {
                continue;
            }
            CatalogProduct product = row.product() != null ? row.product() : linked.get(i + 1);
            Integer fromCatalog = packFromCatalog(row.unitNet(), product == null ? null : product.purchasePrice());
            if (fromCatalog != null) {
                packs.put(i + 1, fromCatalog);
                packSources.put(i + 1, "Z ceny zakupu w kartotece");
            } else {
                packQuestions.add(new DeliveryEntryAssistant.PackQuestion(i + 1, row.invoiceName(),
                        row.invoiceUnit(), row.unitNet(), product == null ? null : product.name(),
                        product == null ? null : product.purchasePrice()));
            }
        }
        if (!packQuestions.isEmpty() && assistant.available()) {
            try {
                assistant.packSizes(packQuestions).forEach((no, pack) -> {
                    packs.put(no, pack);
                    packSources.put(no, "AI");
                });
            } catch (RuntimeException e) {
                log.warn("AI: opakowania zbiorcze", e);
            }
        }

        // Nowe artykuły (EAN spoza kartoteki): propozycje jak „Uzupełnij z AI”.
        Map<String, SuggestionResponse.Suggestion> suggested = new HashMap<>();
        List<SuggestionRequest.Item> newItems = new ArrayList<>();
        List<SuggestionRequest.Example> examples = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            DataEntryLine row = lines.get(i).row();
            if (row.product() == null && !blank(row.ean()) && !blank(row.invoiceName())) {
                newItems.add(new SuggestionRequest.Item(String.valueOf(i + 1), cut(row.ean(), 14),
                        cut(row.invoiceName(), 500), cut(row.invoiceUnit(), 20)));
            } else if (row.product() != null && examples.size() < 20 && !blank(row.invoiceName())
                    && !blank(row.product().name())) {
                examples.add(new SuggestionRequest.Example(cut(row.invoiceName(), 500), cut(row.product().name(), 200),
                        cut(row.product().brand(), 100)));
            }
        }
        if (!newItems.isEmpty()) {
            if (newItems.size() > 200) {
                throw ApiException.conflict("Faktura ma ponad 200 nowych artykułów: wprowadź ją ręcznie");
            }
            try {
                suggestions.suggest(storeId, new SuggestionRequest(start.invoiceId(), invoice.sellerNip(),
                        invoice.sellerName(), examples, newItems), userId).items()
                        .forEach(item -> suggested.put(item.key(), item));
            } catch (RuntimeException e) {
                log.warn("AI: nowe artykuły", e);
                flags.add("Propozycje nowych artykułów się nie udały: uzupełnij podrodziny");
            }
        }

        BigDecimal drop = start.priceDropPercent();
        List<EntryProposal.Line> result = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            int no = i + 1;
            DataEntryService.InvoiceLine line = lines.get(i);
            DataEntryLine row = line.row();
            CatalogProduct product = row.product() != null ? row.product() : linked.get(no);
            List<String> lineFlags = new ArrayList<>();
            boolean known = product != null;
            boolean manual = !known && blank(row.ean());
            SuggestionResponse.Suggestion suggestion = known ? null : suggested.get(String.valueOf(no));

            Integer pack = pieceOrKg(row.invoiceUnit()) ? Integer.valueOf(1) : packs.get(no);
            if (pack == null) {
                lineFlags.add("Jednostka „" + row.invoiceUnit() + "”: sprawdź, ile sztuk jest w opakowaniu");
            }
            int divisor = pack == null ? 1 : pack;
            BigDecimal quantity = row.quantity() == null ? null : row.quantity().multiply(BigDecimal.valueOf(divisor));
            BigDecimal unitNet = row.unitNet() == null ? null
                    : row.unitNet().divide(BigDecimal.valueOf(divisor), 4, RoundingMode.HALF_UP);
            BigDecimal vat = row.vatPercent() != null ? row.vatPercent() : known ? product.catalogVat() : null;
            BigDecimal catalogVat = known ? product.catalogVat() : null;
            BigDecimal previous = known ? product.purchasePrice() : null;
            BigDecimal current = known ? product.salePrice() : null;
            BigDecimal net = line.source() == null ? null : line.source().net();

            if (row.quantity() != null && row.unitNet() != null && net != null) {
                BigDecimal computed = row.quantity().multiply(row.unitNet()).setScale(2, RoundingMode.HALF_UP);
                BigDecimal tolerance = net.abs().multiply(new BigDecimal("0.01")).max(LINE_TOLERANCE);
                if (computed.subtract(net).abs().compareTo(tolerance) > 0) {
                    lineFlags.add("Ilość × cena (" + money(computed) + " zł) ≠ wartość pozycji (" + money(net)
                            + " zł)");
                }
            }
            if (previous != null && previous.signum() > 0 && unitNet != null) {
                BigDecimal change = unitNet.subtract(previous).multiply(HUNDRED).divide(previous, 1,
                        RoundingMode.HALF_UP);
                if (change.negate().compareTo(drop) >= 0) {
                    lineFlags.add("Cena zakupu niższa o " + change.negate().toPlainString() + "% od poprzedniej ("
                            + money(previous) + " zł): sprawdź");
                } else if (change.compareTo(PRICE_RISE_PERCENT) >= 0) {
                    lineFlags.add("Cena zakupu wyższa o " + change.toPlainString() + "% od poprzedniej ("
                            + money(previous) + " zł)");
                }
            }
            if (vat != null && catalogVat != null && vat.compareTo(catalogVat) != 0) {
                lineFlags.add("Stawka VAT " + vat.stripTrailingZeros().toPlainString() + "% inna niż w kartotece ("
                        + catalogVat.stripTrailingZeros().toPlainString() + "%)");
            }

            String subfamily = known ? product.subfamilyCode() : suggestion == null ? null : suggestion.subfamilyCode();
            List<String> proposals = suggestion == null ? List.of()
                    : suggestion.proposals().stream().map(SuggestionResponse.Proposal::code).toList();
            if (!known && !manual && blank(subfamily)) {
                lineFlags.add("Nowy artykuł: wybierz podrodzinę");
            }
            if (!known && !manual && suggestion != null && suggestion.unitMismatch()) {
                lineFlags.add("Nowy artykuł: model podał inną miarę niż faktura");
            }

            BigDecimal cadencier = known ? product.cadencierPrice() : null;
            Price price = start.fresh() && known
                    ? new Price(null, current, "Bez zmiany: ceny warzyw i mięsa ustala pracownik działu")
                    : price(known, cadencier, unitNet, vat, subfamily, current, pricing);
            if (price.salePrice() == null && !manual) {
                lineFlags.add("Brak ceny sprzedaży: wpisz ją");
            }
            BigDecimal margin = price.salePrice() != null && unitNet != null && vat != null
                    ? Margin.percent(price.salePrice(), vat, unitNet, 2) : null;
            if (margin != null && margin.signum() < 0 && !start.fresh()) {
                lineFlags.add("Cena sprzedaży poniżej ceny zakupu");
            }

            result.add(new EntryProposal.Line(no, row.invoiceName(), row.invoiceUnit(),
                    known ? (blank(product.ean()) ? row.ean() : product.ean()) : row.ean(),
                    known ? product.itm8() : null,
                    known ? product.name() : suggestion != null ? suggestion.name() : row.invoiceName(),
                    known ? product.brand() : suggestion != null ? suggestion.brand() : null,
                    known, linkCodes.get(no), row.quantity(), row.unitNet(), pack,
                    pack == null ? null : divisor == 1 ? null : packSources.getOrDefault(no, null), quantity, unitNet,
                    net, vat, catalogVat, previous, current, cadencier, price.suggested(), price.salePrice(),
                    price.source(), margin, subfamily, proposals,
                    known ? product.unit() : suggestion != null ? suggestion.unit() : row.unit(),
                    known ? product.netContent() : suggestion != null ? suggestion.netContent() : row.netContent(),
                    suggestion == null || suggestion.status() == null ? null : suggestion.status().name(),
                    suggestion == null ? null : suggestion.id(), row.supplierCode(), row.cn(), lineFlags, manual));
        }
        return new EntryProposal(start.invoiceId(), invoice.invoiceNumber(), invoice.issueDate(),
                invoice.sellerName(), invoice.sellerNip(), start.supplierId(), start.supplierCode(), start.fresh(),
                invoice.netAmount(), linesNet, flags, result, deposits, null, Instant.now());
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
            BigDecimal required = null;
            if (subfamily != null) {
                required = pricing.supplierRules().entrySet().stream()
                        .filter(rule -> subfamily.startsWith(rule.getKey()))
                        .max(Comparator.comparingInt(rule -> rule.getKey().length()))
                        .map(Map.Entry::getValue).orElse(null);
            }
            if (required != null) {
                source = "Marża dostawcy dla podrodziny " + required.stripTrailingZeros().toPlainString() + "%";
            } else if (pricing.supplierDefault() != null) {
                required = pricing.supplierDefault();
                source = "Marża dostawcy " + required.stripTrailingZeros().toPlainString() + "%";
            } else if (subfamily != null && pricing.nomenclature().get(subfamily) != null) {
                required = pricing.nomenclature().get(subfamily);
                source = "Marża nomenklatury " + required.stripTrailingZeros().toPlainString() + "%";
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
                rounding.active(storeId));
    }

    // ---------- akceptacja

    /**
     * Akceptacja podglądu ({@code auto}: automat bez człowieka). Zapisuje przypięcia AI, plik XML trafia do agenta,
     * zmiana cen do pliku CTRLPRIX (z niej cenówki), a przy warzywach i mięsie pozycje do ustawienia cen.
     */
    public void accept(UUID storeId, UUID deliveryId, EntryAcceptRequest request, UUID userId, boolean auto) {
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
            }
            List<String> errors = new ArrayList<>();
            for (EntryProposal.Line line : lines) {
                if (line.manual()) {
                    errors.add(line.no() + ". bez artykułu w kartotece");
                } else if (line.quantity() == null || line.unitNet() == null) {
                    errors.add(line.no() + ". bez ilości albo ceny");
                } else if (!line.known() && blank(line.subfamilyCode())) {
                    errors.add(line.no() + ". nowy artykuł bez podrodziny");
                } else if (line.salePrice() == null && !(proposal.fresh() && line.known())) {
                    errors.add(line.no() + ". bez ceny sprzedaży");
                }
            }
            if (!errors.isEmpty()) {
                throw ApiException.badRequest("Uzupełnij pozycje: " + String.join(", ", errors));
            }
            AppUser user = users.findById(userId).orElseThrow();
            for (EntryProposal.Line line : lines) {
                if (line.linkCode() != null && line.itm8() != null && proposal.sellerNip() != null) {
                    links.link(storeId, new ProductLinkRequest(proposal.sellerNip(), line.linkCode(), line.itm8()),
                            userId);
                }
            }
            String group = "dostawa:" + deliveryId;
            String groupLabel = "Dostawa " + (proposal.sellerName() == null ? "" : proposal.sellerName() + " ")
                    + proposal.invoiceNumber();
            DataEntryXmlService.ExportedFile file = xml.export(storeId, exportRequest(proposal, lines), userId);
            UUID xmlItem = fileQueue.add(storeId, XML_FOLDER, XML_LABEL, group, groupLabel, file.fileName(),
                    file.content(), userId).id();
            UUID priceFile = null;
            if (!proposal.fresh()) {
                List<PriceControlRequest.Row> priceRows = lines.stream()
                        .filter(line -> line.known() && line.salePrice() != null && line.ean() != null
                                && (line.currentSalePrice() == null
                                        || line.salePrice().compareTo(line.currentSalePrice()) != 0))
                        .map(line -> new PriceControlRequest.Row(line.ean(), line.salePrice())).toList();
                if (!priceRows.isEmpty()) {
                    DataEntryPriceControlFile prices = priceControl.generate(storeId, new PriceControlRequest(
                            proposal.supplierId(), proposal.sellerNip(), proposal.invoiceNumber(), priceRows), userId,
                            user.getUsername());
                    fileQueue.add(storeId, DefaultFolders.PROTO, PROTO_LABEL, group, groupLabel, prices.getFileName(),
                            prices.getContent(), userId);
                    priceFile = prices.getId();
                }
            }
            EntryProposal accepted = new EntryProposal(proposal.invoiceId(), proposal.invoiceNumber(),
                    proposal.issueDate(), proposal.sellerName(), proposal.sellerNip(), proposal.supplierId(),
                    proposal.supplierCode(), proposal.fresh(), proposal.invoiceNet(), proposal.linesNet(),
                    proposal.flags(), lines, proposal.skippedDeposits(), file.id(), proposal.createdAt());
            delivery.saving(json.writeValueAsString(accepted), changed, auto, xmlItem, priceFile);
            if (proposal.fresh()) {
                freshPrices(storeId, delivery, accepted);
            }
        });
    }

    private static EntryProposal.Line edited(EntryProposal.Line line, EntryAcceptRequest.LineEdit edit) {
        Integer pack = edit.packSize() != null ? edit.packSize() : line.packSize();
        BigDecimal quantity = line.quantity();
        BigDecimal unitNet = line.unitNet();
        if (edit.packSize() != null && line.invoiceQuantity() != null && line.invoiceUnitNet() != null) {
            quantity = line.invoiceQuantity().multiply(BigDecimal.valueOf(pack));
            unitNet = line.invoiceUnitNet().divide(BigDecimal.valueOf(pack), 4, RoundingMode.HALF_UP);
        }
        BigDecimal salePrice = edit.salePrice() != null ? edit.salePrice() : line.salePrice();
        String subfamily = !blank(edit.subfamilyCode()) ? edit.subfamilyCode().strip() : line.subfamilyCode();
        BigDecimal margin = salePrice != null && unitNet != null && line.vatPercent() != null
                ? Margin.percent(salePrice, line.vatPercent(), unitNet, 2) : line.margin();
        String source = edit.salePrice() != null ? "Wpisana w podglądzie" : line.priceSource();
        return new EntryProposal.Line(line.no(), line.invoiceName(), line.invoiceUnit(), line.ean(), line.itm8(),
                line.name(), line.brand(), line.known(), line.linkCode(), line.invoiceQuantity(),
                line.invoiceUnitNet(), pack, edit.packSize() != null ? "Wpisana w podglądzie" : line.packSource(),
                quantity, unitNet, line.lineNet(), line.vatPercent(), line.catalogVat(), line.previousPurchase(),
                line.currentSalePrice(), line.cadencierPrice(), line.suggestedPrice(), salePrice, source, margin,
                subfamily, line.subfamilyProposals(), line.unit(), line.netContent(), line.suggestionStatus(),
                line.suggestionId(), line.supplierCode(), line.cn(), line.flags(), line.manual());
    }

    private static boolean same(EntryProposal.Line a, EntryProposal.Line b) {
        return equal(a.salePrice(), b.salePrice()) && java.util.Objects.equals(a.packSize(), b.packSize())
                && java.util.Objects.equals(a.subfamilyCode(), b.subfamilyCode());
    }

    private static boolean equal(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    static ExportRequest exportRequest(EntryProposal proposal, List<EntryProposal.Line> lines) {
        List<ExportRequest.Row> rows = lines.stream().map(line -> new ExportRequest.Row(
                line.known() ? null : line.suggestionId(), line.ean(), line.quantity(), line.unitNet(),
                line.packSize() != null && line.packSize() > 1 ? "szt" : line.invoiceUnit(), cut(line.name(), 500),
                cut(line.brand(), 100), line.vatPercent(),
                line.salePrice() != null ? line.salePrice() : line.currentSalePrice(), line.cadencierPrice(),
                line.subfamilyCode(), cut(line.unit(), 4), line.netContent(),
                line.suggestionStatus() == null ? null : SuggestionStatus.valueOf(line.suggestionStatus()),
                line.known())).toList();
        return new ExportRequest(proposal.invoiceId(), proposal.invoiceNumber(), proposal.sellerName(),
                proposal.sellerNip(), proposal.issueDate(), proposal.supplierId(), rows);
    }

    /** Warzywa i mięso: ceny ustala pracownik działu; marża poniżej progu daje mu powiadomienie. */
    private void freshPrices(UUID storeId, Delivery delivery, EntryProposal proposal) {
        IntakeSupplierSettings setting = proposal.supplierId() == null ? null
                : supplierSettings.findOfSupplier(storeId, proposal.supplierId()).orElse(null);
        BigDecimal threshold = setting != null && setting.getMarginAlert() != null ? setting.getMarginAlert()
                : storeSettings.findById(storeId).map(IntakeStoreSettings::getFreshMarginAlert)
                        .orElse(IntakeStoreSettings.DEFAULT_FRESH_MARGIN);
        List<String> low = new ArrayList<>();
        List<IntakeFreshPrice> created = new ArrayList<>();
        for (EntryProposal.Line line : proposal.lines()) {
            if (!line.known() || line.itm8() == null || line.unitNet() == null) {
                continue;
            }
            Product product = products.findByStoreIdAndItm8(storeId, line.itm8()).orElse(null);
            if (product == null) {
                continue;
            }
            BigDecimal margin = line.currentSalePrice() != null && line.vatPercent() != null
                    ? Margin.percent(line.currentSalePrice(), line.vatPercent(), line.unitNet(), 2) : null;
            IntakeFreshPrice price = new IntakeFreshPrice(storeId, delivery, product, line.unitNet(),
                    line.vatPercent(), line.currentSalePrice(), margin);
            if (margin == null || margin.compareTo(threshold) < 0) {
                price.alerted();
                low.add(line.name() + (margin == null ? "" : " " + margin.stripTrailingZeros().toPlainString() + "%"));
            }
            created.add(price);
        }
        freshPrices.saveAll(created);
        if (low.isEmpty()) {
            return;
        }
        List<UUID> recipients = setting != null && setting.getAssignee() != null
                ? List.of(setting.getAssignee().getId()) : invoiceService.editors(storeId);
        push.notify(recipients, "Marża poniżej " + threshold.stripTrailingZeros().toPlainString() + "% · "
                        + (proposal.sellerName() == null ? "dostawa" : proposal.sellerName()),
                "Ustaw ceny: " + String.join(", ", low.subList(0, Math.min(low.size(), 6)))
                        + (low.size() > 6 ? " i " + (low.size() - 6) + " więcej" : ""),
                Map.of());
    }

    /** Cofnięcie podglądu, błędu albo stanu „ręcznie” (np. po poprawce kartoteki); zapisanej dostawy nie cofa. */
    public void reset(UUID storeId, UUID deliveryId) {
        transaction.executeWithoutResult(status -> {
            Delivery delivery = load(storeId, deliveryId);
            EntryState state = delivery.getEntryState();
            if (state == EntryState.SAVING && delivery.getXmlSavedAt() == null) {
                throw ApiException.conflict("Plik XML czeka na zapis na komputerze sklepu");
            }
            if (state == EntryState.CLOSING || state == EntryState.ENTERED
                    || (state == EntryState.SAVING && delivery.getXmlSavedAt() != null)) {
                throw ApiException.conflict("Plik XML jest już zapisany. Dokończ dostawę w programie sklepu");
            }
            delivery.resetEntry();
        });
    }

    /** Ręczne zamknięcie, gdy makro nowych artykułów nie ruszyło (wyłączone albo zakończone ręcznie). */
    public void closeNow(UUID storeId, UUID deliveryId) {
        boolean waiting = Boolean.TRUE.equals(transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            return (delivery.getEntryState() == EntryState.SAVING && delivery.getXmlSavedAt() != null)
                    || delivery.getEntryState() == EntryState.FAILED && delivery.getXmlSavedAt() != null;
        }));
        if (!waiting) {
            throw ApiException.conflict("Dostawa nie czeka na zamknięcie");
        }
        startClose(storeId, deliveryId);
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
                    startClose(event.storeId(), ready);
                }
            } catch (RuntimeException e) {
                log.warn("Dostawa po zapisie pliku XML {}", event.id(), e);
                transaction.executeWithoutResult(status -> deliveries.findByXmlQueueItemId(event.id())
                        .ifPresent(delivery -> delivery.failed("Po zapisie pliku XML: " + e.getMessage())));
            }
        });
    }

    /** Zwraca id dostawy, gdy można ją od razu zamknąć (bez nowych artykułów). */
    private UUID xmlSaved(Delivery delivery) {
        EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
        UUID userId = delivery.getEntryStartedBy();
        xml.confirmSaved(delivery.getStoreId(), proposal.exportId(), exportRequest(proposal, proposal.lines()),
                userId);
        List<ProductFileRequest.Row> rows = proposal.lines().stream().filter(line -> !line.known())
                .map(line -> new ProductFileRequest.Row(line.ean(), cut(line.name(), 500), cut(line.brand(), 100),
                        cut(line.unit(), 4), line.netContent(), line.unitNet(), line.vatPercent(), line.salePrice(),
                        line.subfamilyCode(), cut(line.supplierCode(), 50), cut(line.cn(), 20),
                        line.packSize() != null && line.packSize() > 1 ? BigDecimal.valueOf(line.packSize()) : null))
                .toList();
        if (rows.isEmpty()) {
            delivery.xmlSaved(null);
            return delivery.getId();
        }
        DataEntryService.ExportFile file = productFiles.file(delivery.getStoreId(), new ProductFileRequest(
                proposal.supplierId(), proposal.sellerNip(), proposal.sellerName(), proposal.invoiceNumber(), rows));
        UUID item = fileQueue.add(delivery.getStoreId(), DefaultFolders.PRODUCT_FILE, PRODUCT_FILE_LABEL,
                "dostawa:" + delivery.getId(), "Dostawa " + proposal.invoiceNumber(), file.fileName(), file.content(),
                userId).id();
        delivery.xmlSaved(item);
        return null;
    }

    /** Koniec makra: CADBEZP nowych artykułów → zamknięcie; zamknięcie dostawy → wprowadzona albo błąd. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PRODUCT_FILES && event.kind() != AgentMacroKind.INVOICE_CLOSE) {
            return;
        }
        Thread.ofVirtual().name("delivery-macro-" + event.jobId()).start(() -> {
            try {
                if (event.kind() == AgentMacroKind.INVOICE_CLOSE) {
                    closed(event);
                } else {
                    afterProductFile(event);
                }
            } catch (RuntimeException e) {
                log.warn("Dostawa po makrze {}", event.jobId(), e);
            }
        });
    }

    private void afterProductFile(AgentMacroService.MacroEnded event) {
        List<UUID> waiting = transaction.execute(status -> deliveries.findWaitingForProductFile(event.storeId())
                .stream().map(Delivery::getId).toList());
        for (UUID id : waiting) {
            if (event.status() == AgentMacroStatus.DONE) {
                startClose(event.storeId(), id);
            } else {
                transaction.executeWithoutResult(status -> deliveries.findById(id).ifPresent(delivery -> delivery
                        .failed("Makro nowych artykułów skończyło się bez zapisu. Wprowadź artykuły i kliknij "
                                + "„Zamknij dostawę”")));
            }
        }
    }

    private void closed(AgentMacroService.MacroEnded event) {
        transaction.executeWithoutResult(status -> deliveries.findByCloseJobId(event.jobId()).ifPresent(delivery -> {
            if (event.status() == AgentMacroStatus.DONE) {
                delivery.entered();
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

    /** Zamknięcie dostawy z wydrukiem: wpis z kolejki zamknięć (z tego pliku XML) idzie do makra. */
    private void startClose(UUID storeId, UUID deliveryId) {
        record Closing(UUID closingId, UUID userId, boolean newArticles) {
        }
        Closing closing = transaction.execute(status -> {
            Delivery delivery = load(storeId, deliveryId);
            EntryProposal proposal = json.readValue(delivery.getEntryProposal(), EntryProposal.class);
            DataEntryInvoiceClosing found = closings.findByStoreIdAndDocumentNumberAndDeletedAtIsNull(storeId,
                    proposal.invoiceNumber().strip()).stream()
                    .filter(item -> proposal.exportId().equals(item.getExportId())).findFirst().orElse(null);
            if (found == null) {
                delivery.failed("Faktury nie ma w kolejce zamknięć (Wprowadzanie danych → Zamknij faktury)");
                return null;
            }
            return new Closing(found.getId(), delivery.getEntryStartedBy(), found.isNewArticlesPending());
        });
        if (closing == null) {
            return;
        }
        try {
            if (closing.newArticles()) {
                productFiles.confirmClosings(storeId, List.of(closing.closingId()), closing.userId());
            }
            AgentMacroApi.Job job = closeMacro.run(storeId, new AgentMacroApi.InvoiceCloseRequest(
                    List.of(closing.closingId()), true, true, null), closing.userId());
            transaction.executeWithoutResult(status -> load(storeId, deliveryId).closing(job.id()));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, deliveryId)
                    .failed("Zamknięcie dostawy: " + e.getMessage()));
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

    static boolean pieceOrKg(String unit) {
        String plain = unit == null ? "" : unit.strip().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        return PIECE_OR_KG.contains(plain);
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
