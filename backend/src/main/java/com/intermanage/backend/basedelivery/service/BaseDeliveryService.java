package com.intermanage.backend.basedelivery.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.basedelivery.component.BaseDeliveryParser;
import com.intermanage.backend.basedelivery.component.BaseNoteFile;
import com.intermanage.backend.basedelivery.component.PriceDifferencesPdf;
import com.intermanage.backend.basedelivery.component.ShortDatesPdf;
import com.intermanage.backend.basedelivery.component.TemporaryNoteParser;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.basedelivery.dto.BasePriceDifferencesRequest;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryRow;
import com.intermanage.backend.basedelivery.dto.BaseDeliverySummary;
import com.intermanage.backend.basedelivery.dto.TemporaryNoteResponse;
import com.intermanage.backend.basedelivery.entity.BaseDelivery;
import com.intermanage.backend.basedelivery.entity.BaseDeliveryLine;
import com.intermanage.backend.basedelivery.mapper.BaseDeliveryMapper;
import com.intermanage.backend.basedelivery.repository.BaseDeliveryRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.TextSheetReader;
import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.common.exception.InvalidWorkbookException;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.repository.ProductEanRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Dokumenty dostaw z bazy: wgranie pliku .xls (albo .xlsx) z bonem, lista wgranych i bon z liniami i artykułami
 * z kartoteki do tabeli jak we wprowadzaniu danych. Ponowne wgranie bonu zastępuje poprzednie (znacznik).
 */
@Service
public class BaseDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(BaseDeliveryService.class);
    static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    private static final int ITM8_LENGTH = 13;
    /** Tyle kodów {@link DataEntryService#lookup} przyjmuje w jednym wywołaniu. */
    private static final int LOOKUP_BATCH = 500;
    /** Kontener OLE starego Excela (.xls). */
    private static final byte[] OLE_SIGNATURE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1,
            (byte) 0xB1, 0x1A, (byte) 0xE1};
    /** Zip (.xlsx, .xlsm). */
    private static final byte[] ZIP_SIGNATURE = {0x50, 0x4B, 0x03, 0x04};

    /** Towar na wagę: 2 + cyfra 1-9, kod do 7 cyfr, zera w miejscu wagi i cyfra kontrolna. */
    private static final Pattern SCALE_EAN = Pattern.compile("2[1-9]\\d{5}00000\\d");
    private static final int SCALE_PREFIX_LENGTH = 7;
    /** Tyle cyfr ma krótki kod towaru na wagę w kartotece (219285). */
    private static final int SCALE_CODE_LENGTH = 6;

    private final BaseDeliveryRepository deliveries;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final ProductRepository products;
    private final ProductEanRepository productEans;
    private final ProductCodeRepository productCodes;
    private final ProductDraftRepository productDrafts;
    private final DataEntryService dataEntry;
    private final BaseDeliveryParser parser;
    private final XlsReader xlsReader;
    private final XlsxReader xlsxReader;
    private final TextSheetReader textSheetReader;
    private final TemporaryNoteParser temporaryNoteParser;
    private final ShortDatesPdf shortDatesPdf;
    private final PriceDifferencesPdf priceDifferencesPdf;
    private final BaseDeliveryMapper mapper;
    private final ApplicationEventPublisher events;
    private final LiveEvents live;

    /** Bon z bazy zapisany (wgrany albo pobrany z portalu); daty ważności z niego biorą np. partie na półkach. */
    public record BaseDeliverySaved(UUID storeId, UUID deliveryId, UUID userId) {
    }

    public BaseDeliveryService(BaseDeliveryRepository deliveries, StoreRepository stores, AppUserRepository users,
            ProductRepository products, ProductEanRepository productEans, ProductCodeRepository productCodes,
            ProductDraftRepository productDrafts,
            DataEntryService dataEntry, BaseDeliveryParser parser, XlsReader xlsReader,
            XlsxReader xlsxReader, TextSheetReader textSheetReader, TemporaryNoteParser temporaryNoteParser,
            ShortDatesPdf shortDatesPdf, PriceDifferencesPdf priceDifferencesPdf, BaseDeliveryMapper mapper,
            ApplicationEventPublisher events,
            LiveEvents live) {
        this.events = events;
        this.live = live;
        this.deliveries = deliveries;
        this.stores = stores;
        this.users = users;
        this.products = products;
        this.productEans = productEans;
        this.productCodes = productCodes;
        this.productDrafts = productDrafts;
        this.dataEntry = dataEntry;
        this.parser = parser;
        this.xlsReader = xlsReader;
        this.xlsxReader = xlsxReader;
        this.textSheetReader = textSheetReader;
        this.temporaryNoteParser = temporaryNoteParser;
        this.shortDatesPdf = shortDatesPdf;
        this.priceDifferencesPdf = priceDifferencesPdf;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<BaseDeliverySummary> list(UUID storeId) {
        return deliveries.findTop30ByStoreIdAndReplacedAtIsNullOrderByDeliveryDateDescUploadedAtDesc(storeId).stream()
                .map(mapper::toSummary).toList();
    }

    /**
     * Wgranie bonu: plik musi być dla tego sklepu; ten sam bon wgrany ponownie dostaje nowy wpis, a poprzedni
     * znacznik zastąpienia.
     */
    @Transactional
    public BaseDeliveryResponse upload(UUID storeId, MultipartFile file, UUID userId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        String fileName = file.getOriginalFilename() == null ? "dostawa.xls" : file.getOriginalFilename();
        check(file);
        return save(store, parse(file, fileName), fileName, userId);
    }

    /**
     * Bon pobrany z portalu Grupy Muszkieterów ({@code /documentbl/document/}): linie mają te same kolumny co plik
     * z bazy, więc idą przez ten sam parser i zapis co wgrany plik.
     */
    @Transactional
    public BaseDeliveryResponse importSheet(UUID storeId, List<List<String>> sheet, String fileName, UUID userId) {
        return importSheet(storeId, sheet, fileName, userId, false);
    }

    /**
     * Bon pobrany w tle z portalu (bez osoby): zapis jak wyżej, z oznaczeniem, że czeka na pracownika, dopóki ktoś go
     * nie wczyta ({@link #markOpened}).
     */
    @Transactional
    public BaseDeliveryResponse importAutomatically(UUID storeId, List<List<String>> sheet, String fileName) {
        return importSheet(storeId, sheet, fileName, null, true);
    }

    private BaseDeliveryResponse importSheet(UUID storeId, List<List<String>> sheet, String fileName, UUID userId,
            boolean automatic) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        BaseDeliveryParser.Parsed parsed;
        try {
            parsed = parser.parse(sheet);
        } catch (InvalidReportException e) {
            throw invalid(fileName, e);
        }
        return save(store, parsed, fileName, userId, automatic);
    }

    /** Bony pobrane w tle, których nikt jeszcze nie wczytał, od najnowszej dostawy. */
    @Transactional(readOnly = true)
    public List<BaseDeliverySummary> unopened(UUID storeId) {
        return deliveries.findUnopened(storeId).stream().map(mapper::toSummary).toList();
    }

    /** Bon wczytany do tabeli: pobrany w tle przestaje czekać na pracownika. Kolejne wczytania nic nie zmieniają. */
    @Transactional
    public void markOpened(UUID storeId, UUID id, UUID userId) {
        BaseDelivery delivery = delivery(storeId, id);
        if (delivery.open(userId == null ? null : users.getReferenceById(userId)) && delivery.isAutoFetched()) {
            // Baner „nowe bony” w innych przeglądarkach sklepu znika od razu.
            live.publish(storeId, "base-delivery", Map.of("action", "opened", "id", id.toString()));
        }
    }

    /** Ręczne „Oznacz jako zakończoną”: bon wprowadzono i zamknięto w Mercalys poza makrem. Zamówień nie zmienia. */
    @Transactional
    public BaseDeliverySummary complete(UUID storeId, UUID id, UUID userId) {
        BaseDelivery delivery = delivery(storeId, id);
        if (delivery.complete(users.getReferenceById(userId))) {
            publishCompletion(storeId, id);
        }
        return mapper.toSummary(delivery);
    }

    /** Cofnięcie ręcznego oznaczenia; dostawy zamkniętej w Mercalys przez makro nie da się otworzyć. */
    @Transactional
    public BaseDeliverySummary reopen(UUID storeId, UUID id) {
        BaseDelivery delivery = delivery(storeId, id);
        if (delivery.getCompletedAt() != null) {
            if (delivery.getCompletedBy() == null) {
                throw ApiException.conflict("Dostawę " + delivery.getNumber() + " zakończyło makro w Mercalys, tego nie "
                        + "da się cofnąć");
            }
            delivery.reopen();
            publishCompletion(storeId, id);
        }
        return mapper.toSummary(delivery);
    }

    /** Makro zamknęło wszystkie zamówienia bonu. */
    @Transactional
    public void completedByMacro(UUID storeId, String number) {
        deliveries.findByStoreIdAndNumberAndReplacedAtIsNull(storeId, number)
                .filter(delivery -> delivery.complete(null))
                .ifPresent(delivery -> publishCompletion(storeId, delivery.getId()));
    }

    private void publishCompletion(UUID storeId, UUID id) {
        live.publish(storeId, "base-delivery", Map.of("action", "completed", "id", id.toString()));
    }

    /** Numery bonów, które sklep ma już wgrane (aktywne), do oznaczenia na liście z portalu. */
    @Transactional(readOnly = true)
    public Set<String> loadedNumbers(UUID storeId, Collection<String> numbers) {
        if (numbers.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(deliveries.findLoadedNumbers(storeId, numbers));
    }

    private BaseDeliveryResponse save(Store store, BaseDeliveryParser.Parsed parsed, String fileName, UUID userId) {
        return save(store, parsed, fileName, userId, false);
    }

    private BaseDeliveryResponse save(Store store, BaseDeliveryParser.Parsed parsed, String fileName, UUID userId,
            boolean automatic) {
        UUID storeId = store.getId();
        if (!sameStore(parsed.storeNumber(), store.getNumber())) {
            throw ApiException.conflict("Plik jest dla sklepu " + parsed.storeNumber() + ", a wybrany sklep to "
                    + store.getNumber());
        }
        AppUser by = userId == null ? null : users.getReferenceById(userId);
        Optional<BaseDelivery> replaced = deliveries.findByStoreIdAndNumberAndReplacedAtIsNull(storeId, parsed.number());
        replaced.ifPresent(previous -> {
            previous.replace(by);
            // Znacznik przed nowym wpisem: aktywny może być tylko jeden bon o tym numerze (indeks unikalny).
            deliveries.flush();
        });
        BaseDelivery delivery = new BaseDelivery(store, parsed.number(), parsed.deliveryDate(), fileName, by);
        if (automatic) {
            delivery.markAutoFetched();
        }
        replaced.ifPresent(delivery::completedLike);
        int lineNo = 1;
        for (BaseDeliveryRow row : parsed.rows()) {
            delivery.addLine(new BaseDeliveryLine(delivery, lineNo++, row));
        }
        deliveries.saveAndFlush(delivery);
        events.publishEvent(new BaseDeliverySaved(storeId, delivery.getId(), userId));
        if (replaced.isEmpty()) {
            // Pierwsze wgranie bonu: jego kody MEA może wpisać komputer sklepu (automat kodów MEA).
            events.publishEvent(new MeaCodeService.NewDocument(storeId));
        }
        return response(storeId, delivery);
    }

    @Transactional(readOnly = true)
    public BaseDeliveryResponse get(UUID storeId, UUID id) {
        return response(storeId, delivery(storeId, id));
    }

    /** Raport krótkich terminów całego bonu (bez względu na wybrane nośniki). */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile shortDatesPdf(UUID storeId, UUID id) {
        BaseDelivery delivery = delivery(storeId, id);
        Store store = delivery.getStore();
        List<ShortDatesPdf.Line> lines = delivery.getLines().stream().filter(BaseDeliveryLine::isShortDated)
                .map(line -> new ShortDatesPdf.Line(line.getCarrier(), line.getItm8(), line.getEan(), line.getName(),
                        line.getQuantity(), line.getBestBefore(), line.getDaysForStore(),
                        line.getRequiredBestBefore()))
                .toList();
        // Standardowe DLV: najczęstsze dni dla sklepu w całym dokumencie (przy remisie mniejsze), jak w oknie.
        Integer standardDlv = delivery.getLines().stream().map(BaseDeliveryLine::getDaysForStore)
                .filter(days -> days != null && days > 0)
                .collect(Collectors.groupingBy(days -> days, Collectors.counting())).entrySet().stream()
                .sorted(Map.Entry.<Integer, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        byte[] content = shortDatesPdf.pdf(new ShortDatesPdf.Report(store.getNumber() + " " + store.getName(),
                delivery.getNumber(), delivery.getDeliveryDate(), standardDlv, lines));
        return new DocumentService.ExportFile("krotkie-terminy-" + delivery.getNumber() + ".pdf", "application/pdf",
                content);
    }

    /**
     * Wydruk różnic cen weryfikacji (warzywa, mięso pakowane z bonu we wprowadzaniu danych): wiersze przychodzą z
     * tabeli, bo ceny sprzedaży i zakupu mogą tam być poprawione; serwer liczy marże i składa PDF.
     */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile priceDifferencesPdf(UUID storeId, BasePriceDifferencesRequest request) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        List<PriceDifferencesPdf.Line> lines = request.lines().stream()
                .map(line -> new PriceDifferencesPdf.Line(line.itm8(), line.ean(), line.name(), line.brand(),
                        line.purchasePrice(), line.vatRate(), line.salePrice(), line.suggestedPrice()))
                .toList();
        byte[] content = priceDifferencesPdf.pdf(new PriceDifferencesPdf.Report(
                store.getNumber() + " " + store.getName(), request.title(), request.number(), request.date(), lines));
        String number = request.number() == null ? "" : request.number().replaceAll("[^0-9A-Za-z_-]", "");
        return new DocumentService.ExportFile("roznice-cen" + (number.isEmpty() ? "" : "-" + number) + ".pdf",
                "application/pdf", content);
    }

    /**
     * Plik dostawy dla programu sklepu (jak plik bazy LIVRJPOL…TXT) z całego bonu, bez względu na wybrane nośniki,
     * osobno dla dostawcy linii (538 baza, 88110 alkohol: {@code supplierCode} odpowiedzi, jak w tabeli).
     */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile noteFile(UUID storeId, UUID id, String supplierCode) {
        BaseDelivery delivery = delivery(storeId, id);
        String supplier = supplierCode == null ? "" : supplierCode.trim().replaceFirst("^0+(?=.)", "");
        List<BaseNoteFile.Line> lines = response(storeId, delivery).lines().stream()
                .filter(line -> line.supplierCode().replaceFirst("^0+(?=.)", "").equals(supplier))
                .map(line -> new BaseNoteFile.Line(line.itm8(), region(line), line.quantity(),
                        line.purchasePrice(), line.retailPrice(), line.ean(), line.vatRate()))
                .toList();
        if (lines.isEmpty()) {
            throw ApiException.notFound("Dokument nie ma linii dostawcy " + supplier);
        }
        BaseNoteFile.File file = BaseNoteFile.create(delivery.getStore().getNumber(), delivery.getNumber(),
                delivery.getDeliveryDate(), supplier, lines);
        return new DocumentService.ExportFile(file.fileName(), "text/plain", file.content());
    }

    private static String region(BaseDeliveryLineResponse line) {
        if (line.regionCode() != null && !line.regionCode().isBlank()) {
            return line.regionCode();
        }
        String subfamily = line.product() == null ? null : line.product().subfamilyCode();
        return subfamily != null && subfamily.length() >= 2 ? subfamily.substring(0, 2) : null;
    }

    private BaseDelivery delivery(UUID storeId, UUID id) {
        return deliveries.findByIdAndStoreIdAndReplacedAtIsNull(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu dostawy"));
    }

    /**
     * Bon z liniami i artykułami z kartoteki. Artykuł szukamy po ITM8 z pliku, a bez trafienia po EAN-ie (bieżącym,
     * z multikodów i dawnych par), bo baza wysyła część towaru pod własnym ITM8 (np. 7 UP: 61652855 w pliku,
     * 6893790 w kartotece). Dane artykułu jak we wprowadzaniu danych ({@link DataEntryService#lookup}).
     */
    private BaseDeliveryResponse response(UUID storeId, BaseDelivery delivery) {
        List<BaseDeliveryLine> lines = delivery.getLines();
        Map<String, Product> byItm8 = products
                .findByStoreIdAndItm8In(storeId, lines.stream().map(line -> catalogItm8(line.getItm8())).toList())
                .stream().collect(Collectors.toMap(Product::getItm8, Function.identity(), (first, second) -> first));
        Map<UUID, String> keys = new HashMap<>();
        for (BaseDeliveryLine line : lines) {
            Product product = byItm8.get(catalogItm8(line.getItm8()));
            String ean = product != null && product.getEan() != null ? product.getEan() : line.getEan();
            String key = key(ean);
            if (key != null) {
                keys.put(line.getId(), key);
            }
        }
        // lookup bierze najwyżej LOOKUP_BATCH kodów naraz, a bon ma ich ponad tysiąc.
        List<String> eans = keys.values().stream().distinct().toList();
        Map<String, CatalogProduct> catalog = new HashMap<>();
        for (int from = 0; from < eans.size(); from += LOOKUP_BATCH) {
            dataEntry.lookup(storeId, eans.subList(from, Math.min(from + LOOKUP_BATCH, eans.size())))
                    .forEach(product -> catalog.putIfAbsent(product.ean(), product));
        }
        Set<String> catalogItm8s = catalog.values().stream().map(CatalogProduct::itm8).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, Product> catalogProducts = new HashMap<>();
        products.findByStoreIdAndItm8In(storeId, catalogItm8s)
                .forEach(product -> catalogProducts.putIfAbsent(product.getItm8(), product));

        // Towar na wagę bez artykułu: nowy tylko, gdy sklep nie ma jego kodu nawet w krótkiej postaci ani w szkicu.
        Set<String> scaleCodes = lines.stream()
                .filter(line -> !catalog.containsKey(keys.getOrDefault(line.getId(), "")))
                .map(line -> scaleCardEan(line.getEan())).filter(Objects::nonNull)
                .map(ean -> ean.substring(0, SCALE_CODE_LENGTH)).collect(Collectors.toSet());
        Set<String> knownScaleCodes = scaleCodes.isEmpty() ? Set.of()
                : Set.copyOf(productDrafts.findKnownScaleCodes(storeId, scaleCodes.toArray(String[]::new)));

        Map<String, int[]> counts = new LinkedHashMap<>();
        Map<String, BigDecimal> values = new HashMap<>();
        List<BaseDeliveryLineResponse> responses = new ArrayList<>(lines.size());
        for (BaseDeliveryLine line : lines) {
            String key = keys.get(line.getId());
            CatalogProduct product = key == null ? null : catalog.get(key);
            Product catalogProduct = product == null ? null : catalogProducts.get(product.itm8());
            Short deposit = catalogProduct == null ? null
                    : catalogProduct.getDepositCode() == null ? 0 : catalogProduct.getDepositCode();
            String scaleEan = product == null ? scaleCardEan(line.getEan()) : null;
            responses.add(mapper.toLine(line, product, deposit,
                    catalogProduct != null && catalogProduct.isTillBlocked(),
                    scaleEan == null || knownScaleCodes.contains(scaleEan.substring(0, SCALE_CODE_LENGTH)) ? null
                            : scaleEan));
            counts.computeIfAbsent(line.getCarrier(), carrier -> new int[1])[0]++;
            values.merge(line.getCarrier(), line.getNetValue(), BigDecimal::add);
        }
        List<BaseDeliveryResponse.Carrier> carriers = counts.entrySet().stream()
                .map(entry -> new BaseDeliveryResponse.Carrier(entry.getKey(), entry.getValue()[0],
                        values.get(entry.getKey())))
                .toList();
        return mapper.toResponse(delivery, carriers, responses);
    }

    /**
     * EAN karty towaru na wagę: baza podaje kod z zerami w miejscu wagi i cyfrą kontrolną (2988670000002), a karta
     * w Mercalys ma same zera (2988670000000). {@code null} dla każdego innego kodu, także z wagą albo ceną w środku.
     */
    static String scaleCardEan(String ean) {
        return ean != null && SCALE_EAN.matcher(ean.strip()).matches()
                ? ean.strip().substring(0, SCALE_PREFIX_LENGTH) + "000000" : null;
    }

    /** ITM8 z pliku (8 cyfr) tak, jak jest w kartotece (13 cyfr z zerami wiodącymi). */
    static String catalogItm8(String itm8) {
        return itm8.length() >= ITM8_LENGTH ? itm8 : "0".repeat(ITM8_LENGTH - itm8.length()) + itm8;
    }

    /** EAN jako klucz kartoteki: same cyfry bez zer wiodących (GTIN-14 z zerem = EAN-13). */
    private static String key(String ean) {
        if (ean == null) {
            return null;
        }
        String digits = ean.replaceAll("\\D", "").replaceFirst("^0+", "");
        return digits.isEmpty() ? null : digits;
    }

    private static boolean sameStore(String fileStore, String storeNumber) {
        return com.intermanage.backend.store.entity.Store.sameNumber(fileStore, storeNumber);
    }

    /**
     * „Tymczasowy bon dostawy” z Mercalys do porównania z tabelą dostawy z bazy („Znajdź różnice”). Plik jest tylko
     * czytany, nic nie zapisujemy. Przy linii wszystkie EAN-y jej artykułu z kartoteki (bieżący, multikody, dawne
     * pary): program wpisuje dostawę pod artykułem sklepu, a w pliku bazy bywa inny jego kod (IMBIR 5KG
     * 2192850000007 to w programie IMBIR LUZ).
     */
    @Transactional(readOnly = true)
    public TemporaryNoteResponse readTemporaryNote(UUID storeId, MultipartFile file) {
        String fileName = file.getOriginalFilename() == null ? "bon.xlsx" : file.getOriginalFilename();
        check(file);
        TemporaryNoteResponse note;
        try {
            note = temporaryNoteParser.parse(sheet(file, fileName), fileName);
        } catch (InvalidReportException e) {
            throw invalid(fileName, e);
        }
        Set<String> itm8s = note.lines().stream().map(line -> catalogItm8(line.itm8())).collect(Collectors.toSet());
        if (itm8s.isEmpty()) {
            return note;
        }
        Map<String, Set<String>> eans = new HashMap<>();
        products.findByStoreIdAndItm8In(storeId, itm8s).forEach(product -> addEan(eans, product.getItm8(),
                product.getEan()));
        productEans.findEans(storeId, itm8s).forEach(pair -> addEan(eans, pair.getItm8(), pair.getEan()));
        productCodes.findCurrentByItm8s(storeId, itm8s).forEach(code -> addEan(eans, code.getItm8(), code.getEan()));
        return note.withLines(note.lines().stream()
                .map(line -> line.withCatalogEans(List.copyOf(eans.getOrDefault(catalogItm8(line.itm8()), Set.of()))))
                .toList());
    }

    /** Bon albo opis, dlaczego nie da się go odczytać. */
    public record NoteRead(TemporaryNoteResponse note, String error) {
    }

    /** Jak {@link #readTemporaryNote}, ale nieczytelny plik (z makra) nie jest błędem żądania. */
    @Transactional(readOnly = true)
    public NoteRead tryReadTemporaryNote(UUID storeId, MultipartFile file) {
        try {
            return new NoteRead(readTemporaryNote(storeId, file), null);
        } catch (ApiException e) {
            return new NoteRead(null, e.getMessage());
        }
    }

    private static void addEan(Map<String, Set<String>> eans, String itm8, String ean) {
        if (ean != null && !ean.isBlank()) {
            eans.computeIfAbsent(itm8, key -> new LinkedHashSet<>()).add(ean);
        }
    }

    private static void check(MultipartFile file) {
        if (file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik do wgrania");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw ApiException.badRequest("Plik jest za duży (najwyżej 20 MB)");
        }
    }

    private BaseDeliveryParser.Parsed parse(MultipartFile file, String fileName) {
        try {
            return parser.parse(sheet(file, fileName));
        } catch (InvalidReportException e) {
            throw invalid(null, e);
        }
    }

    private static ApiException invalid(String fileName, InvalidReportException e) {
        return ApiException.badRequest(fileName == null ? e.getMessage() : fileName + ": " + e.getMessage())
                .withProperty("rowErrors", e.errors())
                .withProperty("rowErrorCount", e.errorCount());
    }

    /**
     * Format rozpoznajemy po pierwszych bajtach, nie po nazwie: plik z końcówką .xls bywa w środku .xlsx (zip), a
     * Windows podaje typ (application/vnd.ms-excel) tylko po końcówce. Plik tekstowy z końcówką .xls (tabela HTML, XML
     * arkusza 2003, tekst z tabulatorami) czyta {@link TextSheetReader}.
     */
    private List<List<String>> sheet(MultipartFile file, String fileName) {
        try {
            byte[] bytes = file.getBytes();
            if (startsWith(bytes, OLE_SIGNATURE)) {
                return xlsReader.readFirstSheet(bytes);
            }
            if (startsWith(bytes, ZIP_SIGNATURE)) {
                return readXlsx(file);
            }
            if (TextSheetReader.looksLikeText(bytes)) {
                return textSheetReader.readFirstSheet(bytes);
            }
            log.warn("Nieznany format pliku {}: {}", fileName, HexFormat.of().formatHex(bytes, 0,
                    Math.min(bytes.length, 16)));
            throw ApiException.badRequest("Plik " + fileName + " to nie Excel (.xls ani .xlsx). Otwórz go w Excelu "
                    + "i zapisz jako skoroszyt .xlsx albo .xls.");
        } catch (InvalidWorkbookException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (IOException e) {
            log.warn("Nie udało się odczytać pliku {}", fileName, e);
            throw ApiException.badRequest("Nie udało się odczytać pliku. Sprawdź, czy nie jest uszkodzony.");
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private List<List<String>> readXlsx(MultipartFile file) throws IOException, InvalidWorkbookException {
        Path temp = Files.createTempFile("base-delivery-", ".xlsx");
        try {
            file.transferTo(temp);
            List<List<String>> rows = new ArrayList<>();
            xlsxReader.readFirstSheet(temp, (rowNumber, cells) -> {
                while (rows.size() < rowNumber - 1) {
                    rows.add(List.of());
                }
                rows.add(cells);
            });
            return rows;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
