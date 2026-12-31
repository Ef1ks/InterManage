package com.intermanage.backend.document.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LatinText;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.deliorder.repository.DeliOrderDocumentRepository;
import com.intermanage.backend.document.component.DeliveryNotePdf;
import com.intermanage.backend.document.component.DocumentPrint;
import com.intermanage.backend.document.component.DocumentReportParser;
import com.intermanage.backend.document.dto.CorrectedDelivery;
import com.intermanage.backend.document.dto.CorrectionTotals;
import com.intermanage.backend.document.dto.DocumentImportResponse;
import com.intermanage.backend.document.dto.DocumentLineRow;
import com.intermanage.backend.document.dto.DocumentPage;
import com.intermanage.backend.document.dto.DocumentReportClosing;
import com.intermanage.backend.document.dto.DocumentResponse;
import com.intermanage.backend.document.dto.DocumentTypeSummary;
import com.intermanage.backend.document.dto.DocumentsOverview;
import com.intermanage.backend.document.dto.InvoiceAmountCheck;
import com.intermanage.backend.document.dto.LinkedDeliOrder;
import com.intermanage.backend.document.dto.LinkedKsefInvoice;
import com.intermanage.backend.document.dto.ManualInvoice;
import com.intermanage.backend.document.dto.ParsedDocumentReport;
import com.intermanage.backend.document.entity.DeliveryCorrection;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentGratis;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentImport;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.mapper.DocumentMapper;
import com.intermanage.backend.document.repository.DocumentGratisRepository;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.repository.DocumentImportRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.repository.DocumentTransferReceiptRepository;
import com.intermanage.backend.document.repository.DeliveryReportClosingDeliveryRepository;
import com.intermanage.backend.document.repository.DocumentSearch;
import com.intermanage.backend.document.repository.DocumentTotalsRepository;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Dokumenty magazynowe z raportu Wejścia/Wyjścia (typy z {@link DocumentType}). Plik jest najpierw w całości czytany
 * i sprawdzany, potem w jednej transakcji scalany z dokumentami sklepu po typie i numerze wewnętrznym: nowe dokumenty
 * są dodawane, znane aktualizowane linia po linii (N° ligne + ITM8). Raporty mogą obejmować nakładające się okresy,
 * więc ten sam dokument przychodzi wielokrotnie - nic nie jest wtedy usuwane, a podsumowanie liczy się ze wszystkich
 * zapisanych linii.
 */
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private static final int HISTORY_SIZE = 30;
    /** Dokumentów jednego typu są tysiące; frontend dociąga kolejne strony przy przewijaniu. */
    public static final int PAGE_SIZE = 100;
    /** Klucz blokady to ten przedrostek + id sklepu; inny niż przy imporcie produktów, więc oba importy nie czekają na siebie. */
    private static final String IMPORT_LOCK_PREFIX = "document-import:";

    /**
     * Tyle dni po dacie dokumentu brak artykułu w nowszym raporcie to dokument wygenerowany ponownie (likwidacja, MM;
     * przyjęć i korekt nowszy raport nie zmienia, {@link DocumentType#isPermanent}). Później to skutek usunięcia artykułu z Mercalys: znika on z raportu także na starych dokumentach, choć jest na fakturze.
     */
    static final int LINE_REMOVAL_DAYS = 7;

    private final TransactionTemplate transaction;
    private final DocumentReportParser reportParser;
    private final DocumentMapper documentMapper;
    private final DocumentImportRepository imports;
    private final DocumentRepository documents;
    private final AppUserRepository users;
    private final StoreRepository stores;
    private final DeliOrderDocumentRepository deliOrderDocuments;
    private final DocumentGratisRepository gratis;
    private final DocumentKsefLinkService ksefLinks;
    private final DeliveryCorrectionService corrections;
    private final DocumentTransferReceiptRepository transferReceipts;
    private final SupplierRepository suppliers;
    private final NomenclatureRepository nomenclatures;
    private final DeliveryNotePdf deliveryNotePdf;
    private final InvoiceAmountCheckService amountCheckService;
    private final DocumentManualInvoiceService manualInvoices;
    private final DeliveryReportClosingDeliveryRepository closingDeliveries;
    private final DocumentTransferTargetRepository transferTargets;
    private final DocumentGratisArticleService gratisArticles;
    private final ApplicationEventPublisher events;

    /** Raport dokumentów sklepu zapisany: nowe przyjęcia PZ mogą zamknąć czekające sprawy innych modułów. */
    public record DocumentsImported(UUID storeId) {
    }

    public DocumentService(TransactionTemplate transaction, DocumentReportParser reportParser,
            DocumentMapper documentMapper, DocumentImportRepository imports, DocumentRepository documents,
            AppUserRepository users, StoreRepository stores, DeliOrderDocumentRepository deliOrderDocuments,
            DocumentGratisRepository gratis, DocumentKsefLinkService ksefLinks, DeliveryCorrectionService corrections,
            DocumentTransferReceiptRepository transferReceipts,
            SupplierRepository suppliers, NomenclatureRepository nomenclatures, DeliveryNotePdf deliveryNotePdf,
            InvoiceAmountCheckService amountCheckService, DocumentManualInvoiceService manualInvoices,
            DeliveryReportClosingDeliveryRepository closingDeliveries,
            DocumentTransferTargetRepository transferTargets, DocumentGratisArticleService gratisArticles,
            ApplicationEventPublisher events) {
        this.events = events;
        this.gratisArticles = gratisArticles;
        this.transferTargets = transferTargets;
        this.amountCheckService = amountCheckService;
        this.closingDeliveries = closingDeliveries;
        this.manualInvoices = manualInvoices;
        this.ksefLinks = ksefLinks;
        this.corrections = corrections;
        this.transferReceipts = transferReceipts;
        this.suppliers = suppliers;
        this.nomenclatures = nomenclatures;
        this.deliveryNotePdf = deliveryNotePdf;
        this.transaction = transaction;
        this.reportParser = reportParser;
        this.documentMapper = documentMapper;
        this.imports = imports;
        this.documents = documents;
        this.users = users;
        this.stores = stores;
        this.deliOrderDocuments = deliOrderDocuments;
        this.gratis = gratis;
    }

    /** Wszystkie typy w kolejności z {@link DocumentType}, także te bez dokumentów. */
    @Transactional(readOnly = true)
    public DocumentsOverview overview(UUID storeId) {
        Map<DocumentType, DocumentRepository.TypeCount> counts = new HashMap<>();
        documents.countByType(storeId).forEach(count -> counts.put(count.getType(), count));
        List<DocumentTypeSummary> types = Arrays.stream(DocumentType.values())
                .map(type -> {
                    DocumentRepository.TypeCount count = counts.get(type);
                    return documentMapper.toSummary(type, count != null ? count.getDocumentCount() : 0,
                            count != null ? count.getLastDocumentDate() : null);
                })
                .toList();
        return new DocumentsOverview(imports.findNewestReportGeneratedAt(storeId).orElse(null), types);
    }

    /**
     * Strona listy dokumentów typu; wyszukiwanie, filtry i sortowanie w bazie ({@link DocumentSearch}). {@code product}
     * szuka artykułu w liniach, {@code invoice} działa w przyjęciach i korektach od dostawcy, {@code corrections}
     * i {@code closed} (w zamkniętym raporcie okresowym) w przyjęciach. {@code hiddenSuppliers}: kody dostawców,
     * których dokumentów lista nie pokazuje. {@code markedAsError}: tylko przyjęcia oznaczone jako błąd (bez tego
     * lista ich nie pokazuje).
     */
    @Transactional(readOnly = true)
    public DocumentPage list(UUID storeId, String typeCode, int page, String query, String product,
            DocumentSearch.Presence invoice, DocumentSearch.Presence withCorrections, DocumentSearch.Presence closed,
            DocumentSearch.GratisFilter withGratis, DocumentSearch.ValueField hiddenValueField, BigDecimal hiddenValueFrom,
            BigDecimal hiddenValueTo, Collection<String> hiddenSuppliers, boolean markedAsError, String sort,
            String direction) {
        return list(storeId, typeCode, page, query, product, invoice, withCorrections, closed, withGratis,
                hiddenValueField, hiddenValueFrom, hiddenValueTo, DocumentSearch.ValueField.PURCHASE, null, null,
                hiddenSuppliers, markedAsError, sort, direction);
    }

    /** Jak wyżej; do tego {@code valueField} w przedziale [{@code valueFrom}, {@code valueTo}] (tylko te dokumenty). */
    @Transactional(readOnly = true)
    public DocumentPage list(UUID storeId, String typeCode, int page, String query, String product,
            DocumentSearch.Presence invoice, DocumentSearch.Presence withCorrections, DocumentSearch.Presence closed,
            DocumentSearch.GratisFilter withGratis, DocumentSearch.ValueField hiddenValueField, BigDecimal hiddenValueFrom,
            BigDecimal hiddenValueTo, DocumentSearch.ValueField valueField, BigDecimal valueFrom, BigDecimal valueTo,
            Collection<String> hiddenSuppliers, boolean markedAsError, String sort, String direction) {
        DocumentType type = type(typeCode);
        Specification<Document> matching = DocumentSearch.inStoreMatching(storeId, type, DocumentSearch.words(query),
                        markedAsError && type == DocumentType.PZ)
                .and(DocumentSearch.withProduct(DocumentSearch.words(product)))
                .and(DocumentSearch.withoutSuppliers(hiddenSuppliers))
                .and(DocumentSearch.withoutZeroDeliveries())
                .and(DocumentSearch.outsideValueRange(hiddenValueField, hiddenValueFrom, hiddenValueTo))
                .and(DocumentSearch.insideValueRange(valueField, valueFrom, valueTo));
        if (type.canBeGratis()) {
            matching = matching.and(DocumentSearch.withGratis(withGratis));
        }
        if (type.canLinkKsefInvoice() && invoice != DocumentSearch.Presence.ALL) {
            matching = matching.and(DocumentSearch.withInvoice(invoice, ksefLinks.nip(storeId)));
        }
        if (type == DocumentType.PZ) {
            matching = matching.and(DocumentSearch.withCorrections(withCorrections))
                    .and(DocumentSearch.inReportClosing(closed));
        }
        Page<Document> found = documents.findAll(matching,
                PageRequest.of(Math.max(page, 0), PAGE_SIZE, DocumentSearch.sort(sort, direction)));
        DocumentTotalsRepository.Totals totals = documents.totals(matching);
        DocumentRepository.TypeCount count = documents.countByType(storeId).stream()
                .filter(typeCount -> typeCount.getType() == type).findFirst().orElse(null);
        DocumentTypeSummary summary = documentMapper.toSummary(type, count != null ? count.getDocumentCount() : 0,
                count != null ? count.getLastDocumentDate() : null);
        Map<UUID, DocumentGratis> gratisByDocument = found.isEmpty() ? Map.of()
                : gratis.findActive(found.getContent().stream().map(Document::getId).toList()).stream()
                        .collect(Collectors.toMap(item -> item.getDocument().getId(), Function.identity()));
        Map<UUID, List<DeliveryCorrection>> correctionsByDelivery = corrections.correctionsOf(found.getContent());
        Map<UUID, Document> deliveries = corrections.deliveriesOf(found.getContent());
        Map<UUID, List<LinkedKsefInvoice>> ksefInvoices =
                ksefLinks.invoicesWithCorrections(storeId, found.getContent(), correctionsByDelivery);
        Map<UUID, CorrectionTotals> correctionTotals = new HashMap<>();
        found.getContent().forEach(document -> correctionTotals.put(document.getId(),
                corrections.totals(document, correctionsByDelivery.get(document.getId()))));
        Map<UUID, InvoiceAmountCheck> amountChecks =
                amountCheckService.checks(found.getContent(), ksefInvoices, correctionTotals);
        Map<UUID, List<ManualInvoice>> manual = manualInvoices.invoicesOf(found.getContent());
        Map<UUID, DocumentReportClosing> closings = type != DocumentType.PZ || found.isEmpty() ? Map.of()
                : closingDeliveries.findClosedDeliveries(found.getContent().stream().map(Document::getId).toList())
                        .stream().collect(Collectors.toMap(entry -> entry.getDelivery().getId(),
                                documentMapper::toReportClosing, (first, second) -> first));
        Map<UUID, DocumentTransferTarget> targets = type != DocumentType.MM || found.isEmpty() ? Map.of()
                : transferTargets.findActive(found.getContent().stream().map(Document::getId).toList()).stream()
                        .collect(Collectors.toMap(target -> target.getDocument().getId(), Function.identity()));
        Map<UUID, DocumentGratisArticleService.Marks> gratisMarks = gratisArticles.marks(storeId, found.getContent());
        return new DocumentPage(summary, imports.findNewestReportGeneratedAt(storeId).orElse(null),
                found.getContent().stream()
                        .map(document -> documentMapper.toSummary(document, gratisByDocument.get(document.getId()),
                                ksefInvoices.getOrDefault(document.getId(), List.of()),
                                correctionTotals.get(document.getId()),
                                deliveries.containsKey(document.getId())
                                        ? documentMapper.toLinkedDelivery(deliveries.get(document.getId())) : null,
                                amountChecks.get(document.getId()),
                                manual.getOrDefault(document.getId(), List.of()),
                                closings.get(document.getId()), targets.get(document.getId()),
                                gratisMarks.getOrDefault(document.getId(), DocumentGratisArticleService.Marks.NONE)))
                        .toList(),
                found.getNumber(),
                found.hasNext(), totals.count(), totals.purchaseValue(), totals.saleValueGross());
    }

    /**
     * Dokument z liniami i gratisem, jeśli go zarejestrowano; ruch międzymagazynowy także z zamówieniami garmażu,
     * które na nim jadą. Przyjęcie z przypiętymi korektami ma też linie i wartości po korektach, a korekta -
     * przyjęcie, do którego ją przypięto.
     */
    @Transactional(readOnly = true)
    public DocumentResponse document(UUID storeId, String typeCode, UUID id) {
        Document document = documents.findWithLines(storeId, type(typeCode), id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
        List<LinkedDeliOrder> deliOrders = document.getType() != DocumentType.MM ? List.of()
                : deliOrderDocuments.findActiveByDocumentId(document.getId()).stream()
                        .map(link -> new LinkedDeliOrder(link.getOrder().getId(), link.getOrder().getStore().getNumber(),
                                link.getOrder().getStore().getName(), link.getOrder().getDeliveryDate()))
                        .toList();
        Map<UUID, List<DeliveryCorrection>> links = corrections.correctionsOf(List.of(document));
        List<DeliveryCorrection> ofDelivery = links.getOrDefault(document.getId(), List.of());
        CorrectedDelivery corrected = ofDelivery.isEmpty() ? null
                : corrections.corrected(document, corrections.correctionDocuments(storeId, ofDelivery));
        Document delivery = corrections.deliveriesOf(List.of(document)).get(document.getId());
        Map<UUID, List<LinkedKsefInvoice>> ksefInvoices =
                ksefLinks.invoicesWithCorrections(storeId, List.of(document), links);
        CorrectionTotals totals = corrections.totals(document, ofDelivery);
        Map<UUID, CorrectionTotals> totalsByDocument = new HashMap<>();
        totalsByDocument.put(document.getId(), totals);
        return documentMapper.toResponse(document, deliOrders, gratis.findActive(document.getId()).orElse(null),
                ksefInvoices.getOrDefault(document.getId(), List.of()),
                ofDelivery.stream().map(documentMapper::toCorrectionResponse).toList(), corrected, totals,
                delivery != null ? documentMapper.toLinkedDelivery(delivery) : null,
                amountCheckService.checks(List.of(document), ksefInvoices, totalsByDocument).get(document.getId()),
                manualInvoices.invoicesOf(List.of(document)).getOrDefault(document.getId(), List.of()),
                document.getType() == DocumentType.MM ? transferTargets.findActive(document.getId()).orElse(null)
                        : null,
                document.getType() != DocumentType.MM ? null
                        : transferReceipts.findActiveByDocumentIds(List.of(document.getId())).stream().findFirst()
                                .map(documentMapper::toIncomingRef).orElse(null),
                gratisArticles.marksOf(storeId, document), gratisItm8s(storeId, document));
    }

    /** Artykuły z listy gratisów sklepu w liniach przeniesienia stanów (do wyróżnienia linii i podpowiedzi dostawcy). */
    private List<String> gratisItm8s(UUID storeId, Document document) {
        if (!document.getType().canBeGratis()) {
            return List.of();
        }
        Set<String> listed = gratisArticles.itm8s(storeId);
        return document.getLines().stream().map(DocumentLine::getItm8).filter(listed::contains).distinct().toList();
    }

    /**
     * Wydruk bonu dostawy przyjęcia PZ (PDF jak z systemu sklepu): linie i sumy po przypiętych korektach, więc
     * zmienia się, gdy dojdzie albo zmieni się korekta.
     */
    @Transactional(readOnly = true)
    public ExportFile deliveryNote(UUID storeId, String typeCode, UUID id, UUID userId) {
        Document document = documents.findWithLines(storeId, type(typeCode), id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
        if (document.getType() != DocumentType.PZ) {
            throw ApiException.badRequest("Bon dostawy drukuje się dla przyjęcia towaru");
        }
        List<Document> correctionDocuments = corrections.correctionDocuments(storeId,
                corrections.correctionsOf(List.of(document)).getOrDefault(document.getId(), List.of()));
        CorrectedDelivery corrected = corrections.corrected(document, correctionDocuments);
        Supplier supplier = document.getSupplierCode() == null ? null
                : suppliers.findImported(storeId).stream()
                        .filter(found -> document.getSupplierCode().equals(found.getCode())).findFirst().orElse(null);
        List<String> codes = corrected.lines().stream()
                .flatMap(line -> DocumentPrint.parentCodes(line.nomenclatureCode()).stream()).distinct().toList();
        Map<String, String> nomenclatureNames = codes.isEmpty() ? Map.of()
                : nomenclatures.findByStoreIdAndCodeIn(storeId, codes).stream()
                        .collect(Collectors.toMap(Nomenclature::getCode, Nomenclature::getName, (a, b) -> a));
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        byte[] pdf = deliveryNotePdf.pdf(new DeliveryNotePdf.Note(document, document.getStore(), supplier,
                corrected, correctionDocuments, nomenclatureNames, printedBy));
        return new ExportFile("bon-dostawy-" + document.bonNumber() + ".pdf",
                "application/pdf", pdf);
    }

    public record ExportFile(String fileName, String contentType, byte[] content) {
    }

    /**
     * Ręcznie poprawiony numer dokumentu dostawcy w przyjęciu PZ (po nim faktura KSeF wiąże się z dostawą). Numer
     * z raportu zostaje zapisany obok, a kolejne importy nie nadpisują poprawki.
     */
    @Transactional
    public DocumentResponse editSupplierDocumentNumber(UUID storeId, String typeCode, UUID id, String number,
            UUID userId) {
        Document document = editableDelivery(storeId, typeCode, id);
        String trimmed = number == null || number.isBlank() ? null : LatinText.of(number.strip());
        if (Objects.equals(trimmed, document.getReportSupplierDocumentNumber())) {
            document.restoreReportSupplierDocumentNumber();
        } else {
            document.editSupplierDocumentNumber(trimmed, userId != null ? users.getReferenceById(userId) : null);
        }
        documents.flush();
        // Po nowym numerze przyjęcie może mieć fakturę, której korekty czekają na przyjęcie.
        ksefLinks.attachPendingCorrections(storeId, userId);
        return document(storeId, typeCode, id);
    }

    /**
     * Oznacza przyjęcie PZ jako błąd: znika z listy, liczników i raportów (także z zamkniętego raportu przyjęć, który
     * dostaje je jako zmianę), zostaje pod swoim adresem. Przypięte faktury i korekty zostają przy nim.
     */
    @Transactional
    public DocumentResponse markAsError(UUID storeId, String typeCode, UUID id, UUID userId) {
        Document document = errorMarkable(storeId, typeCode, id);
        if (!document.isMarkedAsError()) {
            document.markAsError(userId != null ? users.getReferenceById(userId) : null);
            documents.flush();
        }
        return document(storeId, typeCode, id);
    }

    /** Cofa oznaczenie jako błąd: przyjęcie wraca na listę i do raportów. */
    @Transactional
    public DocumentResponse unmarkError(UUID storeId, String typeCode, UUID id) {
        Document document = errorMarkable(storeId, typeCode, id);
        if (document.isMarkedAsError()) {
            document.unmarkError();
            documents.flush();
        }
        return document(storeId, typeCode, id);
    }

    private Document errorMarkable(UUID storeId, String typeCode, UUID id) {
        Document document = documents.findHeader(storeId, type(typeCode), id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
        if (document.getType() != DocumentType.PZ) {
            throw ApiException.badRequest("Jako błąd można oznaczyć tylko przyjęcie towaru");
        }
        return document;
    }

    /** Cofa ręczną poprawkę: obowiązuje znowu numer z raportu. */
    @Transactional
    public DocumentResponse restoreSupplierDocumentNumber(UUID storeId, String typeCode, UUID id) {
        editableDelivery(storeId, typeCode, id).restoreReportSupplierDocumentNumber();
        documents.flush();
        ksefLinks.attachPendingCorrections(storeId, null);
        return document(storeId, typeCode, id);
    }

    private Document editableDelivery(UUID storeId, String typeCode, UUID id) {
        Document document = documents.findWithLines(storeId, type(typeCode), id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
        if (document.getType() != DocumentType.PZ) {
            throw ApiException.badRequest("Numer dokumentu dostawcy można poprawić tylko w przyjęciu towaru");
        }
        return document;
    }

    @Transactional(readOnly = true)
    public List<DocumentImportResponse> imports(UUID storeId) {
        return imports.findLatest(storeId, Limit.of(HISTORY_SIZE)).stream().map(documentMapper::toResponse).toList();
    }

    private static DocumentType type(String code) {
        return DocumentType.fromCode(code).orElseThrow(() -> ApiException.notFound("Nieznany typ dokumentu"));
    }

    public DocumentImportResponse importReport(UUID storeId, MultipartFile file, UUID userId) {
        String fileName = file.getOriginalFilename() != null
                ? Path.of(file.getOriginalFilename()).getFileName().toString() : "dokumenty.xlsx";
        if (file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik do importu");
        }
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".xlsx") && !lowerName.endsWith(".xlsm")) {
            throw ApiException.badRequest("Obsługujemy pliki .xlsx i .xlsm. Plik .xls zapisz w Excelu jako .xlsx.");
        }

        ParsedDocumentReport report = parse(file);
        DocumentImportResponse result = transaction.execute(status -> merge(storeId, report, fileName, userId));
        log.info("Import dokumentów do sklepu {} z {}: {} linii, zapisane {} (nowe dokumenty {}, uzupełnione {}), "
                + "pominięte {} ({})", storeId, fileName, result.totalLines(), result.savedLines(), result.createdCount(),
                result.updatedCount(), result.skippedLines(), result.skippedTypes());
        // Nowe przyjęcia i korekty mogą połączyć czekające korekty z KSeF; błąd nie psuje zapisanego importu.
        try {
            ksefLinks.attachPendingCorrections(storeId, userId);
        } catch (RuntimeException e) {
            log.warn("Nie udało się przypiąć korekt do przyjęć po imporcie dokumentów sklepu {}", storeId, e);
        }
        try {
            events.publishEvent(new DocumentsImported(storeId));
        } catch (RuntimeException e) {
            log.warn("Po imporcie dokumentów sklepu {}", storeId, e);
        }
        return result;
    }

    private ParsedDocumentReport parse(MultipartFile file) {
        Path temp = null;
        try {
            // Skoroszyt to archiwum zip, które trzeba czytać w dowolnej kolejności, więc potrzebny jest plik na dysku.
            temp = Files.createTempFile("document-import-", ".xlsx");
            file.transferTo(temp);
            return reportParser.parse(temp);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(e.getMessage())
                    .withProperty("rowErrors", e.errors())
                    .withProperty("rowErrorCount", e.errorCount());
        } catch (IOException e) {
            log.warn("Nie udało się odczytać pliku importu dokumentów", e);
            throw ApiException.badRequest("Nie udało się odczytać pliku. Sprawdź, czy nie jest uszkodzony.");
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

    private DocumentImportResponse merge(UUID storeId, ParsedDocumentReport report, String fileName, UUID userId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        if (report.storeNumber() == null) {
            // Bez numeru nie wiadomo, czyj to raport, a raport innego sklepu wgrałby się do wybranego.
            throw ApiException.badRequest("Nie widać numeru sklepu w nagłówku raportu. Wgraj raport wydrukowany "
                    + "z systemu sklepu.");
        }
        if (!store.hasNumber(report.storeNumber())) {
            throw ApiException.conflict("To raport sklepu " + report.storeNumber() + ", a wybrany jest sklep "
                    + store.getNumber() + " (" + store.getName() + "). Przełącz sklep albo wgraj właściwy plik.");
        }
        documents.lockForImport(IMPORT_LOCK_PREFIX + storeId);

        AppUser user = userId != null ? users.getReferenceById(userId) : null;
        String skippedTypes = report.skippedLinesByType().isEmpty() ? null
                : String.join(", ", report.skippedLinesByType().keySet().stream().sorted().toList());
        DocumentImport documentImport = imports.save(new DocumentImport(store, fileName, report.generatedAt(),
                report.periodFrom(), report.periodTo(), user, report.totalLines(), report.lines().size(),
                report.skippedLines(), skippedTypes));

        // Linie z pliku pogrupowane po typie i numerze dokumentu, w kolejności z raportu.
        Map<DocumentType, Map<String, List<DocumentLineRow>>> linesByDocument = new LinkedHashMap<>();
        for (DocumentLineRow line : report.lines()) {
            linesByDocument.computeIfAbsent(line.type(), type -> new LinkedHashMap<>())
                    .computeIfAbsent(line.documentNumber(), number -> new ArrayList<>()).add(line);
        }

        int created = 0;
        int updated = 0;
        int replacedLines = 0;
        int keptLines = 0;
        for (Map.Entry<DocumentType, Map<String, List<DocumentLineRow>>> byType : linesByDocument.entrySet()) {
            Map<String, Document> existing = new HashMap<>();
            documents.findWithLines(storeId, byType.getKey(), byType.getValue().keySet())
                    .forEach(document -> existing.put(document.getNumber(), document));
            for (Map.Entry<String, List<DocumentLineRow>> entry : byType.getValue().entrySet()) {
                List<DocumentLineRow> lines = entry.getValue();
                Document document = existing.get(entry.getKey());
                boolean isNew = document == null;
                boolean changed = false;
                boolean newerReport = false;
                boolean olderReport = false;
                if (isNew) {
                    document = new Document(store, lines.getFirst(), documentImport);
                } else {
                    newerReport = isNotOlder(report.generatedAt(), document.lastReportGeneratedAt());
                    olderReport = document.isOlderReport(report.generatedAt());
                    changed = document.applyHeader(lines.getFirst(), documentImport);
                }
                Map<String, DocumentLine> byKey = new HashMap<>();
                document.getLines().forEach(line -> byKey.put(line.lineKey(), line));
                // Przyjęcie i korekta: znany artykuł zostaje taki, jak w pierwszym raporcie, także pod starym numerem.
                boolean permanent = !isNew && document.getType().isPermanent();
                // Starszy raport niczego nie cofa: znany artykuł i ten zdjęty nowszym raportem pomija.
                boolean onlyNewArticles = permanent || olderReport;
                Set<String> knownArticles = document.getLines().stream().map(DocumentLine::getItm8)
                        .collect(Collectors.toSet());
                if (olderReport && !permanent
                        && lines.stream().anyMatch(line -> !knownArticles.contains(line.itm8()))) {
                    knownArticles.addAll(documents.findReplacedArticles(document.getId()));
                }
                Set<String> keysInFile = new HashSet<>();
                Set<String> articlesInFile = new HashSet<>();
                for (DocumentLineRow line : lines) {
                    keysInFile.add(line.lineKey());
                    articlesInFile.add(line.itm8());
                    if (onlyNewArticles && knownArticles.contains(line.itm8())) {
                        continue;
                    }
                    changed |= document.applyLine(line, byKey.get(line.lineKey()));
                }
                if (newerReport && !permanent) {
                    List<DocumentLine> missing = byKey.values().stream()
                            .filter(line -> !keysInFile.contains(line.lineKey())).toList();
                    List<DocumentLine> outdated = removalAllowed(document, report.generatedAt()) ? missing
                            : missing.stream().filter(line -> articlesInFile.contains(line.getItm8())).toList();
                    keptLines += missing.size() - outdated.size();
                    int replaced = replaceLines(document, outdated, documentImport);
                    replacedLines += replaced;
                    changed |= replaced > 0;
                }
                document.recalculateSummary();
                if (isNew) {
                    documents.save(document);
                    created++;
                } else if (changed) {
                    updated++;
                }
            }
        }

        documentImport.recordResult(created, updated);
        if (replacedLines > 0) {
            log.info("Import dokumentów sklepu {}: {} linii zastąpionych nowszym raportem", store.getNumber(),
                    replacedLines);
        }
        if (keptLines > 0) {
            log.warn("Import dokumentów sklepu {} z {}: {} linii zostaje, choć raport ich nie ma",
                    store.getNumber(), fileName, keptLines);
        }
        return documentMapper.toResponse(documentImport);
    }

    /**
     * Czy artykuł, którego nie ma w nowszym raporcie, wypada z dokumentu, który sklep może wygenerować
     * ponownie (przyjęć i korekt nie dotyczy). Tylko w pierwszych dniach: raporty za październik i listopad 2026
     * z 11.12.2026 (sklep 10023) nie miały na starych dokumentach artykułów usuniętych z Mercalys.
     */
    private static boolean removalAllowed(Document document, LocalDateTime reportGeneratedAt) {
        return !reportGeneratedAt.toLocalDate()
                .isAfter(document.getDocumentDate().toLocalDate().plusDays(LINE_REMOVAL_DAYS));
    }

    /**
     * Linie znane z wcześniejszego raportu, które już nie obowiązują: Mercalys przenumerował je albo sklep
     * wygenerował dokument ponownie bez tej pozycji ({@link #removalAllowed}).
     * Idą do {@code document_lines_replaced}. Zostaje tylko linia z wpisanymi ilościami przyjętymi w sklepie
     * docelowym MM.
     */
    private int replaceLines(Document document, List<DocumentLine> missing, DocumentImport documentImport) {
        if (missing.isEmpty()) {
            return 0;
        }
        Set<UUID> kept = new HashSet<>(documents.findLinesWithReceivedQuantities(
                missing.stream().map(DocumentLine::getId).toList()));
        List<DocumentLine> replaced = missing.stream().filter(line -> !kept.contains(line.getId())).toList();
        if (replaced.isEmpty()) {
            return 0;
        }
        documents.replaceLines(replaced.stream().map(DocumentLine::getId).toList(), documentImport.getId());
        document.dropReplacedLines(replaced);
        return replaced.size();
    }

    /** Nowszy albo ten sam raport; bez daty wygenerowania nie wiadomo, więc linii nie zastępujemy. */
    private static boolean isNotOlder(LocalDateTime report, LocalDateTime previous) {
        return report != null && (previous == null || !report.isBefore(previous));
    }
}
