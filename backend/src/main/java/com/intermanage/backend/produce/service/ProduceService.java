package com.intermanage.backend.produce.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.ExportRequest;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.dataentry.service.DataEntryXmlService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.intake.service.DeliveryEntryService;
import com.intermanage.backend.produce.component.ProducePdf;
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.produce.dto.ProduceLinkCandidate;
import com.intermanage.backend.produce.dto.ProduceOverview;
import com.intermanage.backend.produce.dto.ProducePriceRequest;
import com.intermanage.backend.produce.dto.ProducePriceResult;
import com.intermanage.backend.produce.entity.ProduceBatch;
import com.intermanage.backend.produce.entity.ProduceLine;
import com.intermanage.backend.produce.entity.ProduceSource;
import com.intermanage.backend.produce.mapper.ProduceMapper;
import com.intermanage.backend.produce.repository.ProduceBatchRepository;
import com.intermanage.backend.produce.repository.ProduceLineRepository;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StorePartnerRepository;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.store.service.StoreService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Kontrola cen zakupów świeżych: warzywa (rejon {@value #REGION}) z dostaw z bazy („Wprowadź całą dostawę”) i z faktur wprowadzonych
 * do programu sklepu plikiem XML (Przyjęcie dostaw i Wprowadzanie danych) czekają na ceny. Przy każdej pozycji ceny
 * tego artykułu w sklepach zaprzyjaźnionych i innych sklepach użytkownika (ten sam ITM8 albo połączenie artykułów).
 * „Zmień ceny” wysyła nowe ceny plikiem zmiany cen (z cenówkami, wczytuje go makro zmian cen), a artykuły w trwającej
 * promocji makrem ceny zwykłej ({@link RegularPriceMacro}). Zmieniona pozycja znika od razu, niezmienione
 * {@link ProduceBatch#UNCHANGED_KEPT} po pierwszej zmianie ceny w tej dostawie.
 */
@Service
public class ProduceService {

    /** Rejon nomenklatury warzyw i owoców. */
    public static final String REGION = "14";
    /** Rejony mięsa z lady (jak w Zakupie mięsa): z faktur czekają tu na ceny jak warzywa. */
    public static final List<String> MEAT_REGIONS = List.of("24", "46");
    /** Tyle wstecz szukamy dostaw z pozycjami bez ceny. */
    static final java.time.Duration HISTORY = java.time.Duration.ofDays(14);
    /** {@link DataEntryService#lookup} bierze najwyżej 500 kodów naraz. */
    private static final int LOOKUP_BATCH = 500;
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    private static final String BASE_SUPPLIER = "538";

    private static final Logger log = LoggerFactory.getLogger(ProduceService.class);

    private final ProduceBatchRepository batches;
    private final ProduceLineRepository lines;
    private final ProduceMapper mapper;
    private final DataEntryService dataEntry;
    private final DeliveryEntryService pricing;
    private final ProductRepository products;
    private final ArticleStoreLinkService articleLinks;
    private final StorePartnerRepository partners;
    private final StoreService storeService;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SupplierRepository suppliers;
    private final DataEntryPriceControlService priceControl;
    private final StoreFileQueueService fileQueue;
    private final AgentMacroService macros;
    private final ProducePdf pdf;
    private final LiveEvents liveEvents;
    private final IntakeSupplierSettingsRepository intakeSuppliers;

    public ProduceService(ProduceBatchRepository batches, ProduceLineRepository lines, ProduceMapper mapper,
            DataEntryService dataEntry, DeliveryEntryService pricing, ProductRepository products,
            ArticleStoreLinkService articleLinks, StorePartnerRepository partners, StoreService storeService,
            StoreRepository stores, AppUserRepository users, SupplierRepository suppliers,
            DataEntryPriceControlService priceControl, StoreFileQueueService fileQueue, AgentMacroService macros,
            ProducePdf pdf, LiveEvents liveEvents, IntakeSupplierSettingsRepository intakeSuppliers) {
        this.batches = batches;
        this.lines = lines;
        this.mapper = mapper;
        this.dataEntry = dataEntry;
        this.pricing = pricing;
        this.products = products;
        this.articleLinks = articleLinks;
        this.partners = partners;
        this.storeService = storeService;
        this.stores = stores;
        this.users = users;
        this.suppliers = suppliers;
        this.priceControl = priceControl;
        this.fileQueue = fileQueue;
        this.macros = macros;
        this.pdf = pdf;
        this.liveEvents = liveEvents;
        this.intakeSuppliers = intakeSuppliers;
    }

    /**
     * Artykuł z faktury czeka na cenę tutaj, a nie dostaje ceny sugerowanej przy wprowadzaniu: warzywa (rejon 14) i
     * mięso z lady (rejony 24 i 46).
     */
    public static boolean pricedHere(String subfamilyCode) {
        return subfamilyCode != null && (subfamilyCode.startsWith(REGION)
                || MEAT_REGIONS.stream().anyMatch(subfamilyCode::startsWith));
    }

    /**
     * Zakładka pozycji w tabeli: warzywa (rejon 14), mięso z lady (24, 46) albo inne (dostawca „z faktur”). Podrodzina
     * z kartoteki teraz, bez niej z chwili wczytania; pozycja sprzed V307 bez żadnej to warzywa, chyba że partia ma
     * wszystkie artykuły faktury.
     */
    static String category(ProduceLine line, Map<String, CatalogProduct> catalog) {
        CatalogProduct product = line.getEan() == null ? null : catalog.get(key(line.getEan()));
        String subfamily = product != null && product.subfamilyCode() != null && !product.subfamilyCode().isBlank()
                ? product.subfamilyCode() : line.getSubfamilyCode();
        if (subfamily == null) {
            return line.getBatch().isAllArticles() ? CATEGORY_OTHER : CATEGORY_VEGETABLES;
        }
        if (subfamily.startsWith(REGION)) {
            return CATEGORY_VEGETABLES;
        }
        return MEAT_REGIONS.stream().anyMatch(subfamily::startsWith) ? CATEGORY_MEAT : CATEGORY_OTHER;
    }

    public static final String CATEGORY_VEGETABLES = "VEGETABLES";
    public static final String CATEGORY_MEAT = "MEAT";
    public static final String CATEGORY_OTHER = "OTHER";

    /** Linia z rejonu: rejon z dokumentu albo podrodzina artykułu z kartoteki. */
    public static boolean inRegion(String region, String regionCode, String subfamilyCode) {
        return region.equals(regionCode) || subfamilyCode != null && subfamilyCode.startsWith(region);
    }

    // ---------- dodawanie

    /** Pozycja w trakcie zbierania: jeden artykuł z kartoteki (ilości z kilku linii sumowane). */
    private static final class Item {
        final String itm8;
        String ean;
        String name;
        String brand;
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal purchase;
        BigDecimal vat;
        BigDecimal basePrice;
        BigDecimal suggested;
        BigDecimal salePrice;
        String subfamily;

        Item(String itm8) {
            this.itm8 = itm8;
        }
    }

    /**
     * Warzywa dostawy z bazy (artykuły z kartoteki, które przyjechały): cena sugerowana = cena dla klienta z dokumentu
     * (C_Publi). Dostawa trafia raz; zwraca liczbę pozycji (0, gdy była już dodana albo nie ma warzyw).
     */
    @Transactional
    public int addFromBase(UUID storeId, BaseDeliveryResponse delivery, UUID userId) {
        if (batches.existsByBaseDeliveryId(delivery.id())) {
            return 0;
        }
        Map<String, Item> items = new LinkedHashMap<>();
        for (BaseDeliveryLineResponse line : delivery.lines()) {
            CatalogProduct product = line.product();
            // Nowy artykuł (szkic albo brak w kartotece): po EAN-ie z dokumentu, ITM8 po imporcie kartoteki.
            boolean known = product != null && !product.draft() && product.itm8() != null;
            String ean = known ? null : key(line.ean());
            // Nomenklatura z kartoteki sklepu, a rejon z dokumentu bazy tylko bez niej: baza daje rejon 14 także
            // towarom, które sklep ma w innej nomenklaturze (te tu nie trafiają).
            String subfamily = product == null ? null : product.subfamilyCode();
            boolean priced = subfamily != null && !subfamily.isBlank() ? pricedHere(subfamily)
                    : pricedHere(line.regionCode());
            if (!known && (ean == null || ean.isEmpty()) || !priced
                    || line.quantity() == null || line.quantity().signum() == 0) {
                continue;
            }
            Item item = items.computeIfAbsent(known ? product.itm8() : "ean:" + ean,
                    id -> new Item(known ? product.itm8() : null));
            item.ean = first(item.ean, product == null ? null : product.catalogEan(), line.ean());
            item.name = first(item.name, product == null ? null : product.name(), line.name());
            item.brand = first(item.brand, product == null ? null : product.brand(), line.brand());
            item.quantity = item.quantity.add(line.quantity());
            item.purchase = item.purchase != null ? item.purchase : line.purchasePrice();
            item.vat = item.vat != null ? item.vat : line.vatRate() != null ? line.vatRate()
                    : product == null ? null : product.catalogVat();
            if (item.basePrice == null && line.retailPrice() != null && line.retailPrice().signum() > 0) {
                item.basePrice = line.retailPrice();
            }
            item.suggested = item.basePrice;
            item.salePrice = product == null ? null : product.salePrice();
            item.subfamily = first(item.subfamily, subfamily, line.regionCode());
        }
        if (items.isEmpty()) {
            return 0;
        }
        Supplier base = suppliers.findImported(storeId).stream()
                .filter(supplier -> BASE_SUPPLIER.equals(supplierKey(supplier.getCode()))).findFirst().orElse(null);
        ProduceBatch batch = batches.save(new ProduceBatch(storeId, ProduceSource.BASE, delivery.id(), null,
                base == null ? null : base.getId(), base == null ? "Baza SCA PR" : base.getName(), delivery.number(),
                delivery.deliveryDate(), userId == null ? null : users.getReferenceById(userId)));
        int saved = save(batch, items.values());
        announce(storeId, "added");
        return saved;
    }

    /**
     * Faktura zapisana plikiem XML (Przyjęcie dostaw albo Wprowadzanie danych): warzywa z kartoteki z ceną sugerowaną
     * z marży. Błąd nie cofa zapisu pliku XML.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void afterXmlSaved(DataEntryXmlService.XmlSaved event) {
        try {
            addFromInvoice(event);
        } catch (RuntimeException e) {
            log.warn("Kontrola cen zakupów świeżych z faktury {}", event.exportId(), e);
        }
    }

    void addFromInvoice(DataEntryXmlService.XmlSaved event) {
        UUID storeId = event.storeId();
        if (batches.existsByXmlExportId(event.exportId())) {
            return;
        }
        List<ExportRequest.Row> rows = event.request().rows().stream()
                .filter(row -> row.ean() != null && !row.ean().isBlank()).toList();
        if (rows.isEmpty()) {
            return;
        }
        Map<String, CatalogProduct> catalog = catalog(storeId, rows.stream().map(ExportRequest.Row::ean).toList());
        UUID supplierId = supplierId(storeId, event.request());
        // Dostawca „z faktur” w Przyjęciu dostaw (piekarnia): ceny wszystkich artykułów ustala się tutaj.
        boolean allArticles = supplierId != null && intakeSuppliers.isInvoiceDeliveries(storeId, supplierId);
        Map<String, Item> items = new LinkedHashMap<>();
        for (ExportRequest.Row row : rows) {
            CatalogProduct product = catalog.get(key(row.ean()));
            // Nowy artykuł: szkic z faktury (albo jeszcze nic w kartotece) bez ITM8 do następnego importu kartoteki.
            boolean known = product != null && !product.draft() && product.itm8() != null;
            String subfamily = known ? product.subfamilyCode()
                    : first(row.subfamilyCode(), product == null ? null : product.subfamilyCode());
            String ean = key(row.ean());
            if (!allArticles && !pricedHere(subfamily) || ean == null || ean.isEmpty()) {
                continue;
            }
            Item item = items.computeIfAbsent(known ? product.itm8() : "ean:" + ean,
                    id -> new Item(known ? product.itm8() : null));
            item.ean = first(item.ean, product == null ? null : product.catalogEan(), row.ean());
            item.name = first(item.name, product == null ? null : product.name(), row.name());
            item.brand = first(item.brand, product == null ? null : product.brand(), row.brand());
            if (row.quantity() != null) {
                item.quantity = item.quantity.add(row.quantity());
            }
            if (item.purchase == null) {
                item.purchase = row.unitNet();
                item.vat = row.vatPercent() != null ? row.vatPercent()
                        : product == null ? null : product.catalogVat();
                item.suggested = pricing.suggestedPrice(storeId, supplierId, subfamily,
                        product != null ? product.cadencierPrice() : row.cadencierPrice(), item.purchase, item.vat);
            }
            item.salePrice = product != null && product.salePrice() != null ? product.salePrice() : row.salePrice();
            item.subfamily = first(item.subfamily, subfamily);
        }
        if (items.isEmpty()) {
            return;
        }
        ProduceBatch batch = batches.save(new ProduceBatch(storeId, ProduceSource.INVOICE, null, event.exportId(),
                supplierId, event.supplierName() != null ? event.supplierName() : event.request().sellerName(),
                event.documentNumber() != null ? event.documentNumber() : event.request().invoiceNumber(),
                event.documentDate() != null ? event.documentDate() : event.request().issueDate(),
                event.userId() == null ? null : users.getReferenceById(event.userId())).withAllArticles(allArticles));
        save(batch, items.values());
        announce(storeId, "added");
    }

    /** Otwarte karty Kontroli cen odświeżają tabelę od razu (wiadomość na żywo po zatwierdzeniu transakcji). */
    private void announce(UUID storeId, String action) {
        liveEvents.publish(storeId, "produce", Map.of("action", action));
    }

    private int save(ProduceBatch batch, java.util.Collection<Item> items) {
        List<ProduceLine> created = new ArrayList<>();
        int no = 1;
        for (Item item : items) {
            String name = first(item.name, item.itm8, item.ean);
            created.add(new ProduceLine(batch, no++, item.itm8, cut(item.ean, 14), name == null ? "Bez nazwy" : name,
                    item.brand, item.quantity.setScale(3, RoundingMode.HALF_UP),
                    scale(item.purchase, 4), scale(item.vat, 2), scale(item.basePrice, 2),
                    scale(item.suggested, 2), scale(item.salePrice, 2), item.subfamily));
        }
        lines.saveAll(created);
        supersede(batch);
        return created.size();
    }

    /**
     * Ten sam artykuł w kilku dostawach bez zmienionej ceny: zostaje tylko najnowsza dostawa (data dokumentu, potem
     * chwila wczytania), starsze pozycje znikają z tabeli, bo cenę ustala się do ostatniego zakupu. Artykuł to ITM8,
     * a nowy artykuł (bez ITM8) jego EAN; pozycja bez ITM8 łączy się z pozycją z ITM8 o tym samym EAN-ie.
     */
    private void supersede(ProduceBatch batch) {
        Instant now = Instant.now();
        List<ProduceLine> open = lines.findOpenSince(batch.getStoreId(), now.minus(HISTORY));
        Map<String, CatalogProduct> catalog = catalog(batch.getStoreId(),
                open.stream().map(ProduceLine::getEan).filter(Objects::nonNull).toList());
        Map<ProduceLine, String> keys = articleKeys(open, catalog);
        Set<String> added = open.stream().filter(line -> line.getBatch().getId().equals(batch.getId()))
                .map(keys::get).collect(Collectors.toSet());
        open.stream().filter(line -> added.contains(keys.get(line)))
                .collect(Collectors.groupingBy(keys::get)).values().forEach(group -> {
                    ProduceLine kept = group.stream().max(NEWEST).orElseThrow();
                    group.stream().filter(line -> line != kept).forEach(line -> line.supersede(now));
                });
    }

    /** Nowsza dostawa: data dokumentu, potem chwila wczytania. */
    private static final java.util.Comparator<ProduceLine> NEWEST = java.util.Comparator
            .comparing((ProduceLine line) -> line.getBatch().getDocumentDate(),
                    java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()))
            .thenComparing(line -> line.getBatch().getCreatedAt());

    /**
     * Klucz artykułu każdej pozycji: ITM8 (nowy artykuł bierze go z kartoteki po EAN-ie, gdy już jest), a bez niego
     * EAN; pozycja bez ITM8 łączy się z pozycją z ITM8 o tym samym EAN-ie.
     */
    private static Map<ProduceLine, String> articleKeys(java.util.Collection<ProduceLine> all,
            Map<String, CatalogProduct> catalog) {
        Map<String, String> itm8ByEan = new HashMap<>();
        for (ProduceLine line : all) {
            String itm8 = itm8Of(line, catalog);
            if (itm8 != null && line.getEan() != null) {
                itm8ByEan.putIfAbsent(key(line.getEan()), itm8);
            }
        }
        Map<ProduceLine, String> result = new java.util.IdentityHashMap<>();
        for (ProduceLine line : all) {
            String itm8 = itm8Of(line, catalog);
            String ean = key(line.getEan());
            result.put(line, itm8 != null ? itm8 : itm8ByEan.getOrDefault(ean, "ean:" + ean));
        }
        return result;
    }

    /**
     * Pozycja dalej należy do kontroli: nomenklatura z kartoteki teraz 14, 24 albo 46 (artykuł przeniesiony do innej
     * nomenklatury albo wczytany wcześniej z rejonem z dokumentu znika). Bez kartoteki zostaje, z partii dostawcy
     * „z faktur” (wszystkie artykuły) też.
     */
    private static boolean stillPricedHere(ProduceLine line, Map<String, CatalogProduct> catalog) {
        if (line.getBatch().isAllArticles()) {
            return true;
        }
        CatalogProduct product = line.getEan() == null ? null : catalog.get(key(line.getEan()));
        return product == null || product.subfamilyCode() == null || product.subfamilyCode().isBlank()
                || pricedHere(product.subfamilyCode());
    }

    // ---------- tabela

    @Transactional(readOnly = true)
    public ProduceOverview overview(UUID storeId, UUID userId) {
        Instant now = Instant.now();
        // Wszystkie dostawy z 14 dni: z ukrytych (zaakceptowanych, zmienionych) bierzemy inne dostawy artykułu.
        List<ProduceBatch> history = batches.findRecent(storeId, now.minus(HISTORY));
        List<ProduceBatch> recent = history.stream().filter(batch -> batch.keepsUnchanged(now)).toList();
        List<ProduceOverview.StoreRef> compared = comparedStores(storeId, userId);
        if (recent.isEmpty()) {
            return new ProduceOverview(compared, List.of());
        }
        List<ProduceLine> everything = lines.findByBatches(history.stream().map(ProduceBatch::getId).toList());
        Map<String, CatalogProduct> catalog = catalog(storeId, everything.stream().map(ProduceLine::getEan)
                .filter(Objects::nonNull).toList());
        Map<ProduceLine, String> keys = articleKeys(everything, catalog);
        // Artykuł jest w tabeli raz: w najnowszej dostawie, w której czeka na cenę.
        Map<String, ProduceLine> kept = new HashMap<>();
        everything.stream()
                .filter(line -> line.isOpen() && line.getBatch().keepsUnchanged(now) && stillPricedHere(line, catalog))
                .forEach(line -> kept.merge(keys.get(line), line,
                        (a, b) -> NEWEST.compare(a, b) >= 0 ? a : b));
        Set<ProduceLine> shown = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        shown.addAll(kept.values());
        Map<String, List<ProduceLine>> byArticle = everything.stream()
                .filter(line -> kept.containsKey(keys.get(line)) && !shown.contains(line))
                .collect(Collectors.groupingBy(keys::get));
        Map<UUID, List<ProduceLine>> byBatch = everything.stream()
                .collect(Collectors.groupingBy(line -> line.getBatch().getId(), LinkedHashMap::new,
                        Collectors.toList()));
        Live live = live(storeId, List.copyOf(shown), compared, catalog);
        List<ProduceOverview.Batch> result = new ArrayList<>();
        for (ProduceBatch batch : recent) {
            List<ProduceLine> all = byBatch.getOrDefault(batch.getId(), List.of());
            List<ProduceOverview.Line> visible = all.stream().filter(shown::contains)
                    .map(line -> live.line(line, otherDeliveries(byArticle.get(keys.get(line))))).toList();
            if (visible.isEmpty()) {
                continue;
            }
            int changed = (int) all.stream().filter(ProduceLine::isChanged).count();
            result.add(mapper.toBatch(batch, batch.getFirstChangeAt() == null ? null
                    : batch.getFirstChangeAt().plus(ProduceBatch.UNCHANGED_KEPT), all.size(), changed, visible));
        }
        return new ProduceOverview(compared, result);
    }

    /** Najwięcej tylu innych dostaw pod pozycją. */
    private static final int OTHER_DELIVERIES = 5;

    private List<ProduceOverview.OtherDelivery> otherDeliveries(List<ProduceLine> others) {
        return others == null ? List.of() : others.stream().sorted(NEWEST.reversed()).limit(OTHER_DELIVERIES)
                .map(mapper::toOtherDelivery).toList();
    }

    /** Cena i promocja z kartoteki teraz oraz ceny w sklepach do porównania. */
    private final class Live {
        final Map<String, CatalogProduct> catalog;
        final Map<String, Product> byItm8;
        final List<ProduceOverview.StoreRef> stores;
        final ArticleLinks links;
        final Map<UUID, Map<String, Product>> others;
        final LocalDate today = LocalDate.now(StoreTime.ZONE);

        Live(Map<String, CatalogProduct> catalog, Map<String, Product> byItm8,
                List<ProduceOverview.StoreRef> stores, ArticleLinks links, Map<UUID, Map<String, Product>> others) {
            this.catalog = catalog;
            this.byItm8 = byItm8;
            this.stores = stores;
            this.links = links;
            this.others = others;
        }

        CatalogProduct product(ProduceLine line) {
            return line.getEan() == null ? null : catalog.get(key(line.getEan()));
        }

        /** ITM8 pozycji, a nowego artykułu z kartoteki po jej imporcie; dalej szkic = {@code null}. */
        String itm8(ProduceLine line) {
            return itm8Of(line, catalog);
        }

        BigDecimal salePrice(ProduceLine line) {
            CatalogProduct product = product(line);
            if (product != null && product.salePrice() != null) {
                return product.salePrice();
            }
            String itm8 = itm8(line);
            Product fallback = itm8 == null ? null : byItm8.get(itm8);
            return fallback != null ? fallback.getSalePrice() : line.getSalePrice();
        }

        /** Trwająca promocja (cena i koniec), inaczej {@code null}. */
        CatalogProduct promo(ProduceLine line) {
            CatalogProduct product = product(line);
            return product != null && product.promoPrice() != null && product.promoTo() != null
                    && !product.promoTo().isBefore(today) ? product : null;
        }

        ProduceOverview.Line line(ProduceLine line) {
            return line(line, List.of());
        }

        ProduceOverview.Line line(ProduceLine line, List<ProduceOverview.OtherDelivery> otherDeliveries) {
            CatalogProduct promo = promo(line);
            List<ProduceOverview.StorePrice> prices = new ArrayList<>();
            for (ProduceOverview.StoreRef store : stores) {
                Product other = others.getOrDefault(store.id(), Map.of()).get(articleId(line, catalog));
                if (other != null && other.getSalePrice() != null) {
                    prices.add(new ProduceOverview.StorePrice(store.id(), other.getItm8(), other.getName(),
                            other.getSalePrice(), links.linkId(store.id(), other.getItm8())));
                }
            }
            return mapper.toLine(line, itm8(line), line.getItm8() == null, category(line, catalog), salePrice(line),
                    promo == null ? null : promo.promoPrice(), promo == null ? null : promo.promoTo(), prices,
                    otherDeliveries);
        }
    }

    private Live live(UUID storeId, List<ProduceLine> open, List<ProduceOverview.StoreRef> compared) {
        return live(storeId, open, compared, catalog(storeId, open.stream().map(ProduceLine::getEan)
                .filter(Objects::nonNull).toList()));
    }

    private Live live(UUID storeId, List<ProduceLine> open, List<ProduceOverview.StoreRef> compared,
            Map<String, CatalogProduct> catalog) {
        Set<String> itm8s = open.stream().map(line -> itm8Of(line, catalog)).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, Product> own = itm8s.isEmpty() ? Map.of() : products.findByStoreIdAndItm8In(storeId, itm8s)
                .stream().collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        List<UUID> order = new ArrayList<>();
        order.add(storeId);
        compared.forEach(store -> order.add(store.id()));
        ArticleLinks links = articleLinks.between(order);
        Map<UUID, Map<String, Product>> others = new HashMap<>();
        for (ProduceOverview.StoreRef store : compared) {
            others.put(store.id(), counterparts(store.id(), open, links, storeId, catalog));
        }
        return new Live(catalog, own, compared, links, others);
    }

    /**
     * Odpowiedniki pozycji w innym sklepie, po ITM8 pozycji u nas: połączony artykuł, a bez połączenia artykuł z tym
     * samym EAN-em (też z multikodów) w kartotece tamtego sklepu. ITM8 nie porównujemy: ten sam kod w innym sklepie
     * bywa innym towarem. Klucz wyniku: {@link #articleId}.
     */
    private Map<String, Product> counterparts(UUID otherStoreId, List<ProduceLine> open, ArticleLinks links,
            UUID storeId, Map<String, CatalogProduct> catalog) {
        Map<String, String> wanted = new HashMap<>();
        Map<String, String> byEan = new HashMap<>();
        for (ProduceLine line : open) {
            String itm8 = itm8Of(line, catalog);
            String id = articleId(line, catalog);
            String linked = itm8 == null ? null : links.member(links.key(storeId, itm8), otherStoreId);
            if (linked != null) {
                wanted.putIfAbsent(id, linked);
            } else {
                String ean = key(line.getEan());
                if (ean != null && !ean.isEmpty()) {
                    byEan.putIfAbsent(id, ean);
                }
            }
        }
        byEan.keySet().removeAll(wanted.keySet());
        if (!byEan.isEmpty()) {
            Map<String, CatalogProduct> found = catalog(otherStoreId, List.copyOf(new LinkedHashSet<>(byEan.values())));
            byEan.forEach((itm8, ean) -> {
                CatalogProduct product = found.get(ean);
                if (product != null && !product.draft() && product.itm8() != null) {
                    wanted.put(itm8, product.itm8());
                }
            });
        }
        if (wanted.isEmpty()) {
            return Map.of();
        }
        Map<String, Product> theirs = products.findByStoreIdAndItm8In(otherStoreId, Set.copyOf(wanted.values()))
                .stream().collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        Map<String, Product> result = new HashMap<>();
        wanted.forEach((itm8, other) -> {
            Product product = theirs.get(other);
            if (product != null) {
                result.put(itm8, product);
            }
        });
        return result;
    }

    /** Sklepy zaprzyjaźnione (zaakceptowane) i inne sklepy użytkownika, bez bieżącego, po numerze. */
    private List<ProduceOverview.StoreRef> comparedStores(UUID storeId, UUID userId) {
        Map<UUID, Store> found = new LinkedHashMap<>();
        partners.findActive(storeId).stream().filter(pair -> pair.getAcceptedAt() != null).forEach(pair -> {
            found.put(pair.getStore().getId(), pair.getStore());
            found.put(pair.getPartnerStore().getId(), pair.getPartnerStore());
        });
        List<ProduceOverview.StoreRef> result = new ArrayList<>();
        found.values().stream().filter(store -> !store.getId().equals(storeId))
                .forEach(store -> result.add(new ProduceOverview.StoreRef(store.getId(), store.getNumber(),
                        store.getName())));
        if (userId != null) {
            users.findById(userId).ifPresent(user -> storeService.accessibleStores(user).stream()
                    .filter(store -> !store.id().equals(storeId) && !found.containsKey(store.id()))
                    .forEach(store -> result.add(new ProduceOverview.StoreRef(store.id(), store.number(),
                            store.name()))));
        }
        result.sort(java.util.Comparator.comparing(ProduceOverview.StoreRef::number));
        return result;
    }

    /** Warzywa sklepu do porównania do połączenia z artykułem (okno łączenia artykułów). */
    @Transactional(readOnly = true)
    public List<ProduceLinkCandidate> linkCandidates(UUID storeId, UUID otherStoreId, UUID userId) {
        if (comparedStores(storeId, userId).stream().noneMatch(store -> store.id().equals(otherStoreId))) {
            throw ApiException.forbidden("Ten sklep nie jest zaprzyjaźniony ani nie należy do Twoich sklepów");
        }
        List<String> regions = new ArrayList<>(List.of(REGION));
        regions.addAll(MEAT_REGIONS);
        return regions.stream().flatMap(region -> products.findBySubfamilyRange(otherStoreId, region,
                String.valueOf(Integer.parseInt(region) + 1)).stream()).map(mapper::toCandidate).toList();
    }

    // ---------- akceptacja całej dostawy

    /**
     * Akceptuje całą dostawę: pozycje bez zmienionej ceny zostają w obecnej cenie, dostawa znika z tabeli od razu (bez
     * czekania 2 h po pierwszej zmianie ani 14 dni). Cofa to {@link #restoreBatch}.
     */
    @Transactional
    public void acceptBatch(UUID storeId, UUID batchId, UUID userId) {
        ProduceBatch batch = batches.findByIdAndStoreId(batchId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
        batch.accept(users.findById(userId).orElse(null), Instant.now());
        announce(storeId, "accepted");
    }

    /** Po tylu dniach od wczytania niezaakceptowana dostawa akceptuje się sama. */
    static final java.time.Duration AUTO_ACCEPT = java.time.Duration.ofDays(7);

    /**
     * Dostawy wczytane ponad tydzień temu akceptują się same (bez osoby): pozycje bez zmienionej ceny zostają w obecnej
     * cenie, a dostawa znika z tabeli. „Przywróć” nie jest tu potrzebne, ale {@link #restoreBatch} działa i dla nich.
     */
    @Scheduled(cron = "0 7 * * * *", zone = "Europe/Warsaw")
    @Transactional
    public void acceptOld() {
        Instant now = Instant.now();
        List<ProduceBatch> old = batches.findUnacceptedBefore(now.minus(AUTO_ACCEPT), now.minus(HISTORY));
        old.forEach(batch -> batch.accept(null, now));
        old.stream().map(ProduceBatch::getStoreId).distinct().forEach(storeId -> announce(storeId, "accepted"));
    }

    /** Cofa akceptację dostawy: wraca do tabeli z pozycjami, których cena nie została zmieniona. */
    @Transactional
    public void restoreBatch(UUID storeId, UUID batchId) {
        ProduceBatch batch = batches.findByIdAndStoreId(batchId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
        batch.restore();
        announce(storeId, "restored");
    }

    // ---------- zmiana cen

    /**
     * Nowe ceny pozycji: artykuły bez promocji jednym plikiem zmiany cen na cały zapis, ze wszystkich dostaw (z
     * cenówkami; wczytuje go makro zmian cen, a ono na końcu wysyła ceny na kasy), artykuły w trwającej promocji jednym makrem ceny zwykłej. Najpierw makro (sklep może mieć wyłączone
     * makra z przeglądarki), więc przy błędzie nic się nie zmienia.
     */
    @Transactional
    public ProducePriceResult changePrices(UUID storeId, ProducePriceRequest request, UUID userId, String username) {
        Map<UUID, BigDecimal> prices = new LinkedHashMap<>();
        request.items().forEach(item -> prices.put(item.lineId(), item.price().setScale(2, RoundingMode.HALF_UP)));
        List<ProduceLine> found = lines.findInStore(storeId, prices.keySet());
        if (found.size() != prices.size()) {
            throw ApiException.notFound("Nie znaleziono części pozycji. Odśwież stronę");
        }
        Instant now = Instant.now();
        for (ProduceLine line : found) {
            if (line.isChanged()) {
                throw ApiException.conflict("Cena „" + line.getName() + "” jest już zmieniona. Odśwież stronę");
            }
            if (line.isSuperseded()) {
                throw ApiException.conflict("„" + line.getName() + "” przyszło w nowszej dostawie. Odśwież stronę");
            }
            if (line.getBatch().isAccepted()) {
                throw ApiException.conflict("Dostawa " + line.getBatch().getDocumentNumber()
                        + " jest zaakceptowana bez zmian cen. Odśwież stronę");
            }
            if (!line.getBatch().keepsUnchanged(now)) {
                throw ApiException.conflict("Pozycje dostawy " + line.getBatch().getDocumentNumber()
                        + " zniknęły z tabeli 2 h po pierwszej zmianie ceny. Odśwież stronę");
            }
            if (line.getEan() == null) {
                throw ApiException.badRequest("„" + line.getName() + "” nie ma EAN-u, więc ceny nie da się zmienić");
            }
        }
        Live live = live(storeId, found, List.of());
        List<ProduceLine> byMacro = found.stream()
                .filter(line -> live.promo(line) != null && live.itm8(line) != null).toList();
        List<ProduceLine> byFile = found.stream().filter(line -> !byMacro.contains(line)).toList();

        UUID jobId = null;
        if (!byMacro.isEmpty()) {
            List<RegularPriceMacro.Item> items = byMacro.stream().map(line -> new RegularPriceMacro.Item(line.getEan(),
                    live.itm8(line), prices.get(line.getId()), RegularPriceMacro.vatCode(vat(live, line)))).toList();
            AgentMacroApi.Job job = macros.regularPrices(storeId, "Ceny zwykłe w promocji · Kontrola cen zakupów świeżych ("
                    + items.size() + ")", RegularPriceMacro.build(items, LocalDate.now(StoreTime.ZONE)), items.size(),
                    userId);
            jobId = job.id();
        }
        AppUser user = users.getReferenceById(userId);
        // Jeden plik zmiany cen na zapis, ze wszystkich dostaw: pliki zapisane w tej samej sekundzie miały tę samą
        // nazwę (ten sam dostawca albo bez dostawcy), a historia Mercalys i tak rozróżnia tylko minutę, więc makro
        // zmian cen wczytywało dwa razy ten sam plik zamiast dwóch różnych.
        List<String> fileNames = new ArrayList<>();
        if (!byFile.isEmpty()) {
            List<ProduceBatch> batchesInFile = byFile.stream().map(ProduceLine::getBatch).distinct().toList();
            ProduceBatch single = batchesInFile.size() == 1 ? batchesInFile.getFirst() : null;
            List<PriceControlRequest.Row> rows = byFile.stream()
                    .map(line -> new PriceControlRequest.Row(line.getEan(), prices.get(line.getId()))).toList();
            String documents = batchesInFile.stream().map(ProduceBatch::getDocumentNumber).filter(Objects::nonNull)
                    .distinct().collect(Collectors.joining(", "));
            if (documents.length() > 100) {
                documents = documents.substring(0, 99) + "…";
            }
            DataEntryPriceControlFile file = priceControl.generate(storeId, new PriceControlRequest(
                    single == null ? null : single.getSupplierId(), null, documents.isEmpty() ? null : documents,
                    rows), userId, username);
            fileQueue.add(storeId, DefaultFolders.PROTO, PROTO_LABEL, "zakupy-warzyw:" + batchesInFile.getFirst().getId(),
                    "Kontrola cen zakupów świeżych · " + (single != null ? label(single)
                            : "dostawy: " + batchesInFile.size()), file.getFileName(), file.getContent(), userId);
            fileNames.add(file.getFileName());
            byFile.forEach(line -> line.changed(prices.get(line.getId()), false, file.getId(), null, user, now));
        }
        UUID macroJob = jobId;
        byMacro.forEach(line -> line.changed(prices.get(line.getId()), true, null, macroJob, user, now));
        found.stream().map(ProduceLine::getBatch).distinct().forEach(batch -> batch.priceChanged(now));
        supersedeSameArticles(storeId, found, now);
        announce(storeId, "changed");
        return new ProducePriceResult(found.size(), byFile.size(), String.join(", ", fileNames), byMacro.size(),
                jobId, null);
    }

    /**
     * Cena artykułu ustalona: jego pozycje z innych dostaw, jeszcze bez ceny, nie wracają do tabeli (artykuł był w niej
     * raz, w najnowszej dostawie, a pod nim inne dostawy).
     */
    private void supersedeSameArticles(UUID storeId, List<ProduceLine> changed, Instant now) {
        List<ProduceLine> open = lines.findOpenSince(storeId, now.minus(HISTORY)).stream()
                .filter(line -> changed.stream().noneMatch(done -> done == line)).toList();
        if (open.isEmpty()) {
            return;
        }
        List<ProduceLine> both = new ArrayList<>(open);
        both.addAll(changed);
        Map<String, CatalogProduct> catalog = catalog(storeId, both.stream().map(ProduceLine::getEan)
                .filter(Objects::nonNull).toList());
        Map<ProduceLine, String> keys = articleKeys(both, catalog);
        Set<String> done = changed.stream().map(keys::get).collect(Collectors.toSet());
        open.stream().filter(line -> done.contains(keys.get(line))).forEach(line -> line.supersede(now));
    }

    private static BigDecimal vat(Live live, ProduceLine line) {
        CatalogProduct product = live.product(line);
        return product != null && product.catalogVat() != null ? product.catalogVat() : line.getVatPercent();
    }

    // ---------- wydruk

    /** Wydruk dostawy: wszystkie pozycje (także zmienione, z nową ceną) z cenami i najdroższym sklepem. */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile pdf(UUID storeId, UUID batchId, UUID userId) {
        ProduceBatch batch = batches.findByIdAndStoreId(batchId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
        List<ProduceLine> all = lines.findByBatches(List.of(batchId));
        List<ProduceOverview.StoreRef> compared = comparedStores(storeId, userId);
        Live live = live(storeId, all, compared);
        Map<UUID, ProduceOverview.StoreRef> storeById = compared.stream()
                .collect(Collectors.toMap(ProduceOverview.StoreRef::id, Function.identity()));
        List<ProducePdf.Line> rows = all.stream().map(line -> {
            ProduceOverview.Line view = live.line(line);
            ProduceOverview.StorePrice highest = view.stores().stream()
                    .max(java.util.Comparator.comparing(ProduceOverview.StorePrice::salePrice)).orElse(null);
            ProduceOverview.StoreRef store = highest == null ? null : storeById.get(highest.storeId());
            return new ProducePdf.Line(view.itm8(), line.getEan(), line.getName(), line.getQuantity(),
                    line.getPurchaseNet(), line.getVatPercent(), view.salePrice(), view.promoPrice(),
                    line.getSuggestedPrice(), highest == null ? null : highest.salePrice(),
                    store == null ? null : store.number(), line.getNewPrice());
        }).toList();
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        String title = batch.getSource() == ProduceSource.BASE ? "Dostawa z bazy" : "Faktura";
        byte[] content = pdf.pdf(new ProducePdf.Report(store.getNumber() + " " + store.getName(), title,
                batch.getSupplierName(), batch.getDocumentNumber(), batch.getDocumentDate(),
                batch.getSource() == ProduceSource.BASE ? "Cena BL" : "Cena sug.", rows));
        String name = ("zakupy_warzyw_" + store.getNumber() + "_"
                + (batch.getDocumentNumber() == null ? "dostawa" : batch.getDocumentNumber()) + ".pdf")
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\s]+", "_");
        return new DocumentService.ExportFile(name, "application/pdf", content);
    }

    // ---------- pomocnicze

    /** ITM8 pozycji; nowy artykuł (zapisany bez ITM8) bierze go z kartoteki po EAN-ie, gdy już jest. */
    private static String itm8Of(ProduceLine line, Map<String, CatalogProduct> catalog) {
        if (line.getItm8() != null) {
            return line.getItm8();
        }
        CatalogProduct product = line.getEan() == null ? null : catalog.get(key(line.getEan()));
        return product != null && !product.draft() ? product.itm8() : null;
    }

    /** Klucz artykułu w mapach porównania: ITM8, a szkic nowego artykułu jego EAN. */
    private static String articleId(ProduceLine line, Map<String, CatalogProduct> catalog) {
        String itm8 = itm8Of(line, catalog);
        return itm8 != null ? itm8 : "ean:" + key(line.getEan());
    }

    private Map<String, CatalogProduct> catalog(UUID storeId, List<String> eans) {
        Map<String, CatalogProduct> result = new HashMap<>();
        List<String> distinct = eans.stream().filter(Objects::nonNull).distinct().toList();
        for (int from = 0; from < distinct.size(); from += LOOKUP_BATCH) {
            dataEntry.lookup(storeId, distinct.subList(from, Math.min(distinct.size(), from + LOOKUP_BATCH)))
                    .forEach(product -> result.put(product.ean(), product));
        }
        return result;
    }

    private UUID supplierId(UUID storeId, ExportRequest request) {
        if (request.supplierId() != null) {
            return request.supplierId();
        }
        String nip = request.sellerNip() == null ? "" : request.sellerNip().replaceAll("\\D", "");
        return nip.isEmpty() ? null : suppliers.findByNip(storeId, nip).stream().findFirst().map(Supplier::getId)
                .orElse(null);
    }

    private static String label(ProduceBatch batch) {
        return (batch.getSupplierName() == null ? "" : batch.getSupplierName() + " ")
                + (batch.getDocumentNumber() == null ? "" : batch.getDocumentNumber());
    }

    /** Klucz EAN-u jak w kartotece: same cyfry bez zer wiodących (GTIN-14 = EAN-13). */
    static String key(String ean) {
        if (ean == null) {
            return null;
        }
        String digits = ean.replaceAll("\\D", "");
        if (digits.length() == 14 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return digits.replaceFirst("^0+", "");
    }

    private static String supplierKey(String code) {
        return code == null ? "" : code.strip().replaceFirst("^0+(?=.)", "");
    }

    @SafeVarargs
    private static <T> T first(T... values) {
        for (T value : values) {
            if (value != null && !(value instanceof String text && text.isBlank())) {
                return value;
            }
        }
        return null;
    }

    private static String cut(String value, int max) {
        return value == null ? null : value.length() > max ? value.substring(0, max) : value;
    }

    private static BigDecimal scale(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
    }
}
