package com.intermanage.backend.bakery.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.bakery.component.BakeryScanReader;
import com.intermanage.backend.bakery.component.DeliveryNotes;
import com.intermanage.backend.bakery.dto.BakeryArticle;
import com.intermanage.backend.bakery.dto.BakeryBon;
import com.intermanage.backend.bakery.dto.BakeryCheckRequest;
import com.intermanage.backend.bakery.dto.BakeryCheckResponse;
import com.intermanage.backend.bakery.dto.BakeryCheckSummary;
import com.intermanage.backend.bakery.dto.BakeryInvoice;
import com.intermanage.backend.bakery.dto.BakeryInvoiceCandidate;
import com.intermanage.backend.bakery.dto.BakeryMultiScanResult;
import com.intermanage.backend.bakery.dto.BakeryRecentSupplier;
import com.intermanage.backend.bakery.dto.BakeryScanLine;
import com.intermanage.backend.bakery.dto.BakeryScanReading;
import com.intermanage.backend.bakery.dto.BakeryWzRequest;
import com.intermanage.backend.bakery.dto.BakeryWzResponse;
import com.intermanage.backend.bakery.entity.BakeryCheck;
import com.intermanage.backend.bakery.entity.BakeryCheckDocument;
import com.intermanage.backend.bakery.entity.BakeryCheckInvoice;
import com.intermanage.backend.bakery.entity.BakeryCorrectionStatus;
import com.intermanage.backend.bakery.entity.BakeryReturnSettlement;
import com.intermanage.backend.bakery.entity.BakeryScanMatch;
import com.intermanage.backend.bakery.entity.BakeryScanName;
import com.intermanage.backend.bakery.entity.BakeryWz;
import com.intermanage.backend.bakery.entity.BakeryWzLine;
import com.intermanage.backend.bakery.entity.BakeryWzScan;
import com.intermanage.backend.bakery.entity.BakeryWzScanLine;
import com.intermanage.backend.bakery.mapper.BakeryMapper;
import com.intermanage.backend.bakery.repository.BakeryCatalogRepository;
import com.intermanage.backend.bakery.repository.BakeryCheckDocumentRepository;
import com.intermanage.backend.bakery.repository.BakeryCheckInvoiceRepository;
import com.intermanage.backend.bakery.repository.BakeryCheckRepository;
import com.intermanage.backend.bakery.repository.BakeryScanNameRepository;
import com.intermanage.backend.bakery.repository.BakeryWzRepository;
import com.intermanage.backend.bakery.repository.BakeryWzScanLineRepository;
import com.intermanage.backend.bakery.repository.BakeryWzScanRepository;
import com.intermanage.backend.common.component.PdfPages;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.document.dto.CorrectedDelivery;
import com.intermanage.backend.document.dto.CorrectionTotals;
import com.intermanage.backend.document.dto.LinkedKsefInvoice;
import com.intermanage.backend.document.entity.DeliveryCorrection;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.service.DeliveryCorrectionService;
import com.intermanage.backend.document.service.DeliveryKsefCorrectionService;
import com.intermanage.backend.document.service.DocumentKsefLinkService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.mail.component.MailboxSender;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceSearch;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplier.service.SupplierDirectoryService;

/**
 * Weryfikacja piekarni: faktura zbiorcza obejmuje kilka WZ, więc pracownik wpisuje ilości z każdego papierowego WZ,
 * i zwroty dopisane na nich długopisem, a {@link BakeryComparisonService} porównuje sumę WZ z bonem (fakturą
 * wprowadzoną do systemu sklepu, bez korekt), a zwroty z korektami faktury od dostawcy. Punktem wyjścia
 * jest bon: jego faktura ma w polach WZ numery dokumentów, z których powstają kafelki. Bez bonu (jeszcze nie ma go
 * w raporcie) przypina się samą fakturę, a kafelki da się też dodawać ręcznie.
 */
@Service
public class BakeryCheckService {

    /** Bonów i faktur do wyboru szukamy tyle dni wstecz. */
    static final int LOOKBACK_DAYS = 120;
    private static final int LIST_SIZE = 50;
    private static final int RECENT_SUPPLIERS = 8;

    private final BakeryCheckRepository checks;
    private final BakeryCheckDocumentRepository checkDocuments;
    private final BakeryCheckInvoiceRepository checkInvoices;
    private final BakeryWzRepository wzs;
    private final BakeryWzScanRepository scans;
    private final BakeryWzScanLineRepository scanLines;
    private final BakeryScanNameRepository scanNames;
    private final BakeryCatalogRepository catalog;
    private final BakerySupplierArticleService supplierArticles;
    private final BakeryScanReader scanReader;
    private final BakeryMapper mapper;
    private final SupplierRepository suppliers;
    private final DocumentRepository documents;
    private final DeliveryCorrectionService corrections;
    private final DeliveryKsefCorrectionService ksefCorrections;
    private final DocumentKsefLinkService ksefLinks;
    private final KsefInvoiceService ksefInvoices;
    private final KsefInvoiceRepository invoices;
    private final KsefInvoiceReader invoiceReader;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final SupplierDirectoryService supplierDirectory;
    private final MailboxSender mailbox;
    private final BakeryReturnRuleService returnRules;
    private final TransactionTemplate transaction;

    public BakeryCheckService(BakeryCheckRepository checks, BakeryCheckDocumentRepository checkDocuments,
            BakeryCheckInvoiceRepository checkInvoices, BakeryWzRepository wzs, BakeryWzScanRepository scans,
            BakeryWzScanLineRepository scanLines, BakeryScanNameRepository scanNames,
            BakeryCatalogRepository catalog, BakerySupplierArticleService supplierArticles, BakeryScanReader scanReader,
            BakeryMapper mapper, SupplierRepository suppliers, DocumentRepository documents, DeliveryCorrectionService corrections,
            DeliveryKsefCorrectionService ksefCorrections, DocumentKsefLinkService ksefLinks,
            KsefInvoiceService ksefInvoices, KsefInvoiceRepository invoices, KsefInvoiceReader invoiceReader,
            ProductRepository products, AppUserRepository users, SupplierDirectoryService supplierDirectory,
            MailboxSender mailbox, BakeryReturnRuleService returnRules, PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.checkDocuments = checkDocuments;
        this.checkInvoices = checkInvoices;
        this.wzs = wzs;
        this.scans = scans;
        this.scanLines = scanLines;
        this.scanNames = scanNames;
        this.catalog = catalog;
        this.supplierArticles = supplierArticles;
        this.scanReader = scanReader;
        this.mapper = mapper;
        this.suppliers = suppliers;
        this.documents = documents;
        this.corrections = corrections;
        this.ksefCorrections = ksefCorrections;
        this.ksefLinks = ksefLinks;
        this.ksefInvoices = ksefInvoices;
        this.invoices = invoices;
        this.invoiceReader = invoiceReader;
        this.products = products;
        this.users = users;
        this.supplierDirectory = supplierDirectory;
        this.mailbox = mailbox;
        this.returnRules = returnRules;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Przyjęcia dostawcy z ostatnich {@link #LOOKBACK_DAYS} dni, od najnowszego, bez przyjęć za 0 zł. */
    @Transactional(readOnly = true)
    public List<BakeryBon> deliveries(UUID storeId, UUID supplierId) {
        Supplier supplier = supplier(storeId, supplierId);
        if (supplier.getCode() == null) {
            return List.of();
        }
        LocalDateTime tomorrow = LocalDate.now(StoreTime.ZONE).plusDays(1).atStartOfDay();
        List<Document> found = documents.findBySupplierWithLines(storeId, List.of(DocumentType.PZ), supplier.getCode(),
                        tomorrow.minusDays(LOOKBACK_DAYS), tomorrow).stream()
                .filter(document -> document.getPurchaseValue().signum() > 0)
                .sorted(Comparator.comparing(Document::getDocumentDate).reversed())
                .toList();
        return bons(storeId, found);
    }

    private List<BakeryBon> bons(UUID storeId, List<Document> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<DeliveryCorrection>> correctionsOf = corrections.correctionsOf(found);
        Map<UUID, List<LinkedKsefInvoice>> invoicesOf = ksefLinks.invoicesOf(storeId, found);
        Map<UUID, UUID> checkOf = checks.findActiveByDocuments(found.stream().map(Document::getId).toList()).stream()
                .collect(Collectors.toMap(link -> link.getDocument().getId(), link -> link.getCheck().getId(),
                        (first, second) -> first));
        return found.stream().map(document -> {
            CorrectionTotals totals = corrections.totals(document, correctionsOf.get(document.getId()));
            return new BakeryBon(document.getId(), document.getNumber(), document.bonNumber(),
                    document.getDocumentDate(), document.getSupplierDocumentNumber(), document.getPurchaseValue(),
                    totals != null ? totals.purchaseValue() : null, totals != null ? totals.count() : 0,
                    invoicesOf.getOrDefault(document.getId(), List.of()).stream()
                            .map(LinkedKsefInvoice::invoiceNumber).toList(),
                    checkOf.get(document.getId()));
        }).toList();
    }

    /** Dostawcy, których ostatnio sprawdzano w tym sklepie: start bez pustej strony. */
    @Transactional(readOnly = true)
    public List<BakeryRecentSupplier> recentSuppliers(UUID storeId) {
        return checks.findRecentSuppliers(storeId, Limit.of(RECENT_SUPPLIERS));
    }

    /** Ostatnie weryfikacje dostawcy, od najnowszej. */
    @Transactional(readOnly = true)
    public List<BakeryCheckSummary> list(UUID storeId, UUID supplierId) {
        List<BakeryCheck> found = checks.findBySupplier(storeId, supplierId, Limit.of(LIST_SIZE));
        if (found.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = found.stream().map(BakeryCheck::getId).toList();
        Map<UUID, List<String>> bons = checks.findDocuments(ids).stream()
                .collect(Collectors.groupingBy(link -> link.getCheck().getId(),
                        Collectors.mapping(link -> link.getDocument().bonNumber(), Collectors.toList())));
        List<BakeryCheckInvoice> links = checks.findInvoices(ids);
        Map<UUID, List<String>> numbers = links.stream()
                .collect(Collectors.groupingBy(link -> link.getCheck().getId(),
                        Collectors.mapping(link -> link.getInvoice().getInvoiceNumber(), Collectors.toList())));
        List<UUID> requested = links.stream().filter(link -> link.getCorrectionRequestedAt() != null)
                .map(link -> link.getInvoice().getId()).toList();
        List<KsefInvoice> corrections = requested.isEmpty() ? List.of()
                : ksefCorrections.correctionsOfInvoices(storeId, requested);
        Map<UUID, Long> awaiting = links.stream()
                .filter(link -> correctionStatus(link, corrections) == BakeryCorrectionStatus.AWAITING)
                .collect(Collectors.groupingBy(link -> link.getCheck().getId(), Collectors.counting()));
        Map<UUID, List<BakeryWz>> notes = wzs.findWithLines(ids).stream()
                .collect(Collectors.groupingBy(wz -> wz.getCheck().getId()));
        return found.stream().map(check -> {
            List<BakeryWz> wz = notes.getOrDefault(check.getId(), List.of());
            List<LocalDate> dates = wz.stream().map(BakeryWz::getDeliveryDate).filter(Objects::nonNull).sorted().toList();
            return new BakeryCheckSummary(check.getId(), check.getCreatedAt(),
                    check.getCreatedBy() != null ? check.getCreatedBy().getDisplayName() : null,
                    bons.getOrDefault(check.getId(), List.of()), numbers.getOrDefault(check.getId(), List.of()),
                    wz.size(), (int) wz.stream().filter(BakeryCheckService::filled).count(),
                    dates.isEmpty() ? null : dates.getFirst(), dates.isEmpty() ? null : dates.getLast(),
                    awaiting.getOrDefault(check.getId(), 0L).intValue());
        }).toList();
    }

    private static boolean filled(BakeryWz wz) {
        return wz.getLines().stream().anyMatch(line -> line.getQuantity() != null || line.getReturnQuantity() != null);
    }

    @Transactional(readOnly = true)
    public BakeryCheckResponse get(UUID storeId, UUID id) {
        return response(storeId, check(storeId, id), List.of());
    }

    /**
     * Nowa weryfikacja. Bon przypięty już do innej weryfikacji otwiera ją zamiast tworzyć drugą, bo te same WZ wpisane
     * dwa razy dawałyby dwie różne odpowiedzi na jedno pytanie.
     */
    public BakeryCheckResponse create(UUID storeId, BakeryCheckRequest request, UUID userId) {
        UUID existing = request.documentId() == null ? null : transaction.execute(status -> {
            bon(storeId, request.documentId());
            return activeCheckOf(request.documentId());
        });
        if (existing != null) {
            return read(storeId, existing);
        }
        UUID id = transaction.execute(status -> {
            Supplier supplier = supplier(storeId, request.supplierId());
            return checks.save(new BakeryCheck(storeId, supplier, users.getReferenceById(userId))).getId();
        });
        return request.documentId() == null ? read(storeId, id)
                : attachDocument(storeId, id, request.documentId(), userId);
    }

    private BakeryCheckResponse read(UUID storeId, UUID id) {
        return transaction.execute(status -> response(storeId, check(storeId, id), List.of()));
    }

    private UUID activeCheckOf(UUID documentId) {
        return checks.findActiveByDocuments(List.of(documentId)).stream().findFirst()
                .map(link -> link.getCheck().getId()).orElse(null);
    }

    @Transactional
    public void delete(UUID storeId, UUID id, UUID userId) {
        BakeryCheck check = check(storeId, id);
        if (!check.isDeleted()) {
            check.delete(users.getReferenceById(userId));
        }
    }

    @Transactional
    public BakeryCheckResponse restore(UUID storeId, UUID id) {
        BakeryCheck check = find(storeId, id);
        check.restore();
        return response(storeId, check, List.of());
    }

    /** Przypina bon i jego faktury; każda faktura dokłada kafelki z numerami swoich WZ. */
    public BakeryCheckResponse attachDocument(UUID storeId, UUID id, UUID documentId, UUID userId) {
        List<UUID> invoiceIds = transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            Document document = bon(storeId, documentId);
            UUID other = activeCheckOf(documentId);
            if (other != null && !other.equals(id)) {
                throw ApiException.conflict("Bon " + document.bonNumber() + " jest już w innej weryfikacji");
            }
            if (other == null) {
                checkDocuments.saveAndFlush(new BakeryCheckDocument(check, document, users.getReferenceById(userId)));
            }
            return ksefLinks.invoicesOf(storeId, List.of(document)).getOrDefault(documentId, List.of()).stream()
                    .filter(invoice -> !invoice.correction()).map(LinkedKsefInvoice::id).toList();
        });
        return attachInvoices(storeId, id, invoiceIds, userId);
    }

    @Transactional
    public void detachDocument(UUID storeId, UUID id, UUID documentId, UUID userId) {
        check(storeId, id);
        checks.findDocuments(List.of(id)).stream().filter(link -> link.getDocument().getId().equals(documentId))
                .forEach(link -> link.remove(users.getReferenceById(userId)));
    }

    public BakeryCheckResponse attachInvoice(UUID storeId, UUID id, UUID invoiceId, UUID userId) {
        return attachInvoices(storeId, id, List.of(invoiceId), userId);
    }

    @Transactional
    public void detachInvoice(UUID storeId, UUID id, UUID invoiceId, UUID userId) {
        check(storeId, id);
        checks.findInvoices(List.of(id)).stream().filter(link -> link.getInvoice().getId().equals(invoiceId))
                .forEach(link -> link.remove(users.getReferenceById(userId)));
    }

    /** Ponowny odczyt numerów WZ z przypiętych faktur (np. gdy KSeF nie oddał XML przy przypinaniu). */
    public BakeryCheckResponse syncWz(UUID storeId, UUID id, UUID userId) {
        List<UUID> invoiceIds = transaction.execute(status -> {
            check(storeId, id);
            return checks.findInvoices(List.of(id)).stream().map(link -> link.getInvoice().getId()).toList();
        });
        return attachInvoices(storeId, id, invoiceIds, userId);
    }

    private record InvoiceNotes(UUID invoiceId, List<DeliveryNotes.Note> notes) {
    }

    /**
     * Przypina faktury i dokłada kafelki WZ, których jeszcze nie ma. XML idzie poza transakcją, bo przy pierwszym
     * odczycie pobiera się z KSeF w limicie: niedostępny nie cofa przypięcia, tylko trafia do {@code notices}.
     */
    private BakeryCheckResponse attachInvoices(UUID storeId, UUID id, List<UUID> invoiceIds, UUID userId) {
        List<String> notices = new ArrayList<>();
        List<InvoiceNotes> read = new ArrayList<>();
        for (UUID invoiceId : invoiceIds) {
            KsefInvoiceSummary summary = ksefInvoices.summary(storeId, invoiceId);
            if (summary.correction()) {
                continue;
            }
            try {
                byte[] xml = ksefInvoices.xml(storeId, invoiceId).content();
                KsefInvoiceReader.Invoice invoice = invoiceReader.read(xml);
                read.add(new InvoiceNotes(invoiceId, DeliveryNotes.parse(invoiceReader.deliveryNotes(xml),
                        invoice.periodFrom(), invoice.periodTo())));
            } catch (ApiException e) {
                notices.add("Numery WZ z faktury " + summary.invoiceNumber() + " będą później: " + e.getMessage());
            } catch (KsefInvoiceReader.InvalidInvoiceException e) {
                notices.add("Nie udało się odczytać faktury " + summary.invoiceNumber() + ": " + e.getMessage());
            }
        }
        return transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            AppUser user = users.getReferenceById(userId);
            Set<UUID> pinned = checks.findInvoices(List.of(id)).stream().map(link -> link.getInvoice().getId())
                    .collect(Collectors.toSet());
            for (UUID invoiceId : invoiceIds) {
                if (pinned.add(invoiceId)) {
                    checkInvoices.save(new BakeryCheckInvoice(check, invoices.getReferenceById(invoiceId), user));
                }
            }
            Set<String> known = new HashSet<>(wzs.findNumbers(id));
            int position = wzs.lastPosition(id);
            for (InvoiceNotes notes : read) {
                for (DeliveryNotes.Note note : notes.notes()) {
                    if (known.add(note.number())) {
                        wzs.save(new BakeryWz(check, ++position, note.number(), note.date(), note.estimated(),
                                invoices.getReferenceById(notes.invoiceId()), user));
                    }
                }
            }
            checks.flush();
            return response(storeId, check, notices);
        });
    }

    /** Faktury i korekty dostawcy do przypięcia, od najnowszej. */
    @Transactional(readOnly = true)
    public List<BakeryInvoiceCandidate> invoiceCandidates(UUID storeId, UUID id, String query) {
        Supplier supplier = check(storeId, id).getSupplier();
        String nip = DataEntryLinkService.digits(supplier.getNip());
        String words = (nip + " " + (query == null ? "" : query)).strip();
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        return ksefInvoices.list(storeId, 0, new KsefInvoiceSearch.Filter(words, today.minusDays(LOOKBACK_DAYS), today,
                        KsefInvoiceSearch.Entered.ALL, KsefInvoiceSearch.Kind.ALL, null, true), "issueDate", "desc")
                .invoices().stream()
                .map(invoice -> new BakeryInvoiceCandidate(invoice.id(), invoice.invoiceNumber(), invoice.issueDate(),
                        invoice.netAmount(), invoice.correction(), invoice.correctedInvoices()))
                .toList();
    }

    /** Artykuł z kartoteki po ITM8: pozycja dopisana do WZ z listy towarów. */
    @Transactional(readOnly = true)
    public BakeryArticle article(UUID storeId, String itm8) {
        return products.findByStoreIdAndItm8(storeId, itm8).map(mapper::toArticle)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu w kartotece"));
    }

    @Transactional
    public BakeryWzResponse addWz(UUID storeId, UUID id, UUID userId) {
        BakeryCheck check = check(storeId, id);
        BakeryWz wz = new BakeryWz(check, wzs.lastPosition(id) + 1, null, null, false, null,
                users.getReferenceById(userId));
        return mapper.toResponse(wzs.saveAndFlush(wz));
    }

    /** Zapis ilości kafelka; idzie sam, zaraz po wpisaniu, więc znane wiersze są aktualizowane w miejscu. */
    @Transactional
    public BakeryWzResponse updateWz(UUID storeId, UUID id, UUID wzId, BakeryWzRequest request) {
        BakeryWz wz = wz(storeId, id, wzId);
        if (wz.isDeleted()) {
            throw ApiException.conflict("Ten dokument WZ jest usunięty");
        }
        wz.describe(blankToNull(request.number()), request.deliveryDate());
        List<BakeryWzRequest.Line> kept = request.lines().stream()
                .filter(line -> line.manual() || nonZero(line.quantity()) || nonZero(line.returnQuantity()))
                .toList();
        Set<UUID> productIds = kept.stream().map(BakeryWzRequest.Line::productId).collect(Collectors.toSet());
        if (productIds.size() != kept.size()) {
            throw ApiException.badRequest("Artykuł może być w WZ tylko raz");
        }
        Map<UUID, Product> found = productIds.isEmpty() ? Map.of()
                : catalog.findInStore(storeId, productIds).stream()
                        .collect(Collectors.toMap(Product::getId, Function.identity()));
        if (found.size() != productIds.size()) {
            throw ApiException.badRequest("Nie znaleziono artykułu w kartotece sklepu");
        }
        wz.getLines().removeIf(line -> !productIds.contains(line.getProduct().getId()));
        Map<UUID, BakeryWzLine> current = wz.getLines().stream()
                .collect(Collectors.toMap(line -> line.getProduct().getId(), Function.identity()));
        for (BakeryWzRequest.Line line : kept) {
            BakeryWzLine target = current.get(line.productId());
            if (target == null) {
                target = new BakeryWzLine(wz, found.get(line.productId()));
                wz.getLines().add(target);
            }
            target.set(line.quantity(), line.scannedQuantity(), line.returnQuantity(), line.scannedReturnQuantity(),
                    line.manual());
        }
        return mapper.toResponse(wzs.saveAndFlush(wz));
    }

    /** Wyjątek jednego WZ: jak rozliczono jego zwrot ({@code null} wraca do dnia tygodnia z ustawień). */
    @Transactional
    public BakeryWzResponse setWzReturn(UUID storeId, UUID id, UUID wzId, BakeryReturnSettlement settlement) {
        BakeryWz wz = wz(storeId, id, wzId);
        if (wz.isDeleted()) {
            throw ApiException.conflict("Ten dokument WZ jest usunięty");
        }
        wz.setReturnSettlement(settlement);
        return mapper.toResponse(wzs.saveAndFlush(wz));
    }

    @Transactional
    public void deleteWz(UUID storeId, UUID id, UUID wzId, UUID userId) {
        BakeryWz wz = wz(storeId, id, wzId);
        if (!wz.isDeleted()) {
            wz.delete(users.getReferenceById(userId));
        }
    }

    @Transactional
    public BakeryWzResponse restoreWz(UUID storeId, UUID id, UUID wzId) {
        BakeryWz wz = wz(storeId, id, wzId);
        wz.restore();
        return mapper.toResponse(wz);
    }

    /** Skan WZ; poprzedni zostaje w bazie, a kafelek wskazuje nowy. */
    @Transactional
    public BakeryWzResponse attachScan(UUID storeId, UUID id, UUID wzId, MultipartFile file, UUID userId) {
        BakeryWz wz = wz(storeId, id, wzId);
        byte[] content = ScanFiles.content(file);
        String contentType = ScanFiles.contentType(content);
        if (contentType == null) {
            throw ApiException.badRequest("Wgraj zdjęcie (JPG, PNG, WEBP) albo PDF dokumentu");
        }
        wz.setScan(scans.save(new BakeryWzScan(storeId, ScanFiles.fileName(file, contentType), contentType, content,
                users.getReferenceById(userId))));
        return mapper.toResponse(wzs.saveAndFlush(wz));
    }

    /** Odpięcie skanu: plik zostaje, „Przywróć” to {@link #restoreScan}. */
    @Transactional
    public void detachScan(UUID storeId, UUID id, UUID wzId) {
        wz(storeId, id, wzId).setScan(null);
    }

    @Transactional
    public BakeryWzResponse restoreScan(UUID storeId, UUID id, UUID wzId, UUID scanId) {
        BakeryWz wz = wz(storeId, id, wzId);
        wz.setScan(scans.findByIdAndStoreId(scanId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono skanu")));
        return mapper.toResponse(wzs.saveAndFlush(wz));
    }

    @Transactional(readOnly = true)
    public DocumentService.ExportFile scanFile(UUID storeId, UUID id, UUID wzId) {
        BakeryWzScan scan = wz(storeId, id, wzId).getScan();
        if (scan == null) {
            throw ApiException.notFound("Ten dokument WZ nie ma skanu");
        }
        return new DocumentService.ExportFile(scan.getFileName(), scan.getContentType(), scan.getContent());
    }

    private record ScanInput(UUID scanId, UUID supplierId, byte[] content, String contentType,
            List<BakeryArticle> articles) {
    }

    private static final int NAME_LENGTH = 255;
    /** Najwięcej stron skanu kilku WZ naraz (faktura to zwykle 5-10 WZ po 1-2 strony). */
    static final int MULTI_SCAN_PAGES = 30;

    private static List<String> articleNames(List<BakeryArticle> articles) {
        return articles.stream()
                .map(article -> article.name() + (article.ean() != null ? " (EAN " + article.ean() + ")" : ""))
                .toList();
    }

    /**
     * Odczyt przypiętego skanu przez model, poza transakcją (kilka sekund). Pozycje zostają przy skanie (poprzedni
     * odczyt jest oznaczony, nie usunięty), a nazwa, którą pracownik już przypiął u tego dostawcy, ma pierwszeństwo przed
     * dopasowaniem modelu. Ilości to propozycja do tabeli, zapisywana jak wpis ręczny.
     */
    public BakeryScanReading readScan(UUID storeId, UUID id, UUID wzId, boolean apply) {
        ScanInput input = transaction.execute(status -> {
            BakeryWz wz = wz(storeId, id, wzId);
            if (wz.getScan() == null) {
                throw ApiException.badRequest("Najpierw wgraj skan tego dokumentu WZ");
            }
            return new ScanInput(wz.getScan().getId(), wz.getCheck().getSupplier().getId(), wz.getScan().getContent(),
                    wz.getScan().getContentType(), articles(storeId, wz.getCheck()));
        });
        BakeryScanReader.Reading reading;
        try {
            reading = scanReader.read(input.content(), input.contentType(), articleNames(input.articles()));
        } catch (BakeryScanReader.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Nie udało się odczytać skanu: " + e.getMessage());
        }
        List<BakeryScanLine> lines = transaction.execute(status -> {
            BakeryWz wz = wz(storeId, id, wzId);
            BakeryWzScan scan = scans.findByIdAndStoreId(input.scanId(), storeId)
                    .orElseThrow(() -> ApiException.notFound("Nie znaleziono skanu"));
            return storeReading(storeId, wz, scan, List.copyOf(scan.getLines()), input.supplierId(),
                    input.articles(), reading, apply).stream().map(mapper::toScanLine).toList();
        });
        return new BakeryScanReading(reading.documentNumber(), reading.deliveryDate(), lines);
    }

    /**
     * Pozycje odczytu przy skanie: poprzednie są oznaczone, a zapamiętana nazwa dostawcy ma pierwszeństwo przed
     * numerem z listy, który wskazał model. {@code previous}: pozycje, z których ilości są teraz w WZ (poprzedni odczyt
     * albo skan, który ten zastępuje). Z {@code apply} ilości, numer i datę zapisuje od razu w WZ.
     */
    private List<BakeryWzScanLine> storeReading(UUID storeId, BakeryWz wz, BakeryWzScan scan,
            List<BakeryWzScanLine> previous, UUID supplierId, List<BakeryArticle> articles,
            BakeryScanReader.Reading reading, boolean apply) {
        Map<UUID, ScanTotal> before = scanTotals(previous);
        scan.getLines().forEach(BakeryWzScanLine::replace);
        Map<String, BakeryScanName> remembered = scanNames.findActive(storeId, supplierId).stream()
                .collect(Collectors.toMap(BakeryScanName::getNameKey, Function.identity(), (a, b) -> a));
        List<UUID> modelIds = reading.lines().stream().map(line -> {
            int no = line.articleNo();
            return no >= 1 && no <= articles.size() ? articles.get(no - 1).productId() : null;
        }).toList();
        Set<UUID> wanted = modelIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, Product> modelProducts = wanted.isEmpty() ? Map.of()
                : catalog.findInStore(storeId, wanted).stream()
                        .collect(Collectors.toMap(Product::getId, Function.identity()));
        List<BakeryWzScanLine> created = new ArrayList<>();
        for (int i = 0; i < reading.lines().size(); i++) {
            BakeryScanReader.Line line = reading.lines().get(i);
            String name = line.name().length() > NAME_LENGTH ? line.name().substring(0, NAME_LENGTH) : line.name();
            BakeryScanName known = remembered.get(nameKey(name));
            Product product = known != null ? known.getProduct()
                    : modelIds.get(i) == null ? null : modelProducts.get(modelIds.get(i));
            BakeryScanMatch source = known != null ? BakeryScanMatch.REMEMBERED : BakeryScanMatch.AI;
            created.add(scanLines.save(new BakeryWzScanLine(scan, i + 1, name, line.quantity(),
                    line.returnQuantity(), line.note(), product, source)));
        }
        // Lista w pamięci (strona bez właściciela relacji) pokazuje nowy odczyt jeszcze w tej transakcji.
        scan.getLines().clear();
        scan.getLines().addAll(created);
        if (apply) {
            // Data szacowana z okresu faktury ustępuje dacie z dokumentu.
            wz.describe(wz.getNumber() != null ? wz.getNumber() : blankToNull(reading.documentNumber()),
                    wz.getDeliveryDate() != null && (!wz.isDateEstimated() || reading.deliveryDate() == null)
                            ? wz.getDeliveryDate() : reading.deliveryDate());
            applyScanTotals(wz, before, created, listed(articles));
        }
        return created;
    }

    private record MultiInput(UUID supplierId, List<BakeryArticle> articles) {
    }

    /** Dokument ze skanu kilku WZ przypisany do kafelka; dwa odczytane z tym samym numerem łączą się w jeden. */
    private static final class ScanPart {
        final BakeryWz wz;
        final boolean created;
        final List<Integer> pages = new ArrayList<>();
        final List<BakeryScanReader.Line> lines = new ArrayList<>();
        String number;
        LocalDate date;

        ScanPart(BakeryWz wz, boolean created) {
            this.wz = wz;
            this.created = created;
        }

        void add(List<Integer> pages, BakeryScanReader.Reading reading) {
            pages.stream().filter(page -> !this.pages.contains(page)).forEach(this.pages::add);
            lines.addAll(reading.lines());
            number = number != null ? number : blankToNull(reading.documentNumber());
            date = date != null ? date : reading.deliveryDate();
        }
    }

    /**
     * Skan kilku WZ w jednym pliku (PDF z całego okresu faktury): model rozdziela strony na dokumenty po numerach WZ
     * i od razu je czyta. Dokument trafia do kafelka o tym numerze (z faktury albo dodanego wcześniej), a bez niego
     * zakłada nowy. Każdy kafelek dostaje jako skan tylko swoje strony, a ilości wpisują się same, jak z telefonu.
     */
    public BakeryMultiScanResult readMultiScan(UUID storeId, UUID id, MultipartFile file, UUID userId) {
        byte[] content = ScanFiles.content(file);
        String contentType = ScanFiles.contentType(content);
        if (contentType == null) {
            throw ApiException.badRequest("Wgraj PDF albo zdjęcie dokumentów WZ");
        }
        boolean pdf = "application/pdf".equals(contentType);
        int pageCount;
        try {
            pageCount = pdf ? PdfPages.count(content) : 1;
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się otworzyć pliku PDF");
        }
        if (pageCount > MULTI_SCAN_PAGES) {
            throw ApiException.badRequest("Skan ma " + pageCount + " stron, a naraz da się odczytać najwyżej "
                    + MULTI_SCAN_PAGES + ". Podziel go na mniejsze pliki.");
        }
        MultiInput input = transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            return new MultiInput(check.getSupplier().getId(), articles(storeId, check));
        });
        List<BakeryScanReader.Document> documents;
        try {
            documents = scanReader.readMany(content, contentType, articleNames(input.articles()));
        } catch (BakeryScanReader.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Nie udało się odczytać skanu: " + e.getMessage());
        }
        String baseName = ScanFiles.fileName(file, contentType).replaceFirst("\\.[^.]+$", "");
        return transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            AppUser user = users.getReferenceById(userId);
            List<BakeryWz> tiles = new ArrayList<>(wzs.findWithLines(List.of(id)));
            int position = wzs.lastPosition(id);
            Map<UUID, ScanPart> parts = new LinkedHashMap<>();
            for (BakeryScanReader.Document document : documents) {
                List<Integer> pages = document.pages().stream().filter(page -> page >= 1 && page <= pageCount)
                        .toList();
                if (pages.isEmpty() && pageCount == 1) {
                    pages = List.of(1);
                }
                String number = blankToNull(document.reading().documentNumber());
                if (pages.isEmpty() || (number == null && document.reading().lines().isEmpty())) {
                    continue;
                }
                BakeryWz wz = number == null ? null : DeliveryNotes.find(tiles, BakeryWz::getNumber, number);
                boolean created = wz == null;
                if (created) {
                    wz = wzs.save(new BakeryWz(check, ++position, number, document.reading().deliveryDate(), false,
                            null, user));
                    tiles.add(wz);
                }
                BakeryWz target = wz;
                parts.computeIfAbsent(wz.getId(), key -> new ScanPart(target, created))
                        .add(pages, document.reading());
            }
            Set<Integer> used = new HashSet<>();
            List<BakeryMultiScanResult.Part> result = new ArrayList<>();
            for (ScanPart part : parts.values()) {
                part.pages.sort(Comparator.naturalOrder());
                used.addAll(part.pages);
                byte[] pages;
                try {
                    pages = pdf ? PdfPages.subset(content, part.pages) : content;
                } catch (IOException e) {
                    throw ApiException.badRequest("Nie udało się podzielić pliku PDF");
                }
                String label = part.number != null ? " WZ " + part.number.replaceAll("[^\\p{L}\\p{N}._ -]", "-") : "";
                String name = baseName + label + (pdf ? ".pdf" : contentType.equals("image/png") ? ".png"
                        : contentType.equals("image/webp") ? ".webp" : ".jpg");
                BakeryWz wz = part.wz;
                List<BakeryWzScanLine> previous = wz.getScan() == null ? List.of() : List.copyOf(wz.getScan().getLines());
                BakeryWzScan scan = scans.save(new BakeryWzScan(storeId, name, contentType, pages, user));
                wz.setScan(scan);
                List<BakeryWzScanLine> lines = storeReading(storeId, wz, scan, previous, input.supplierId(),
                        input.articles(), new BakeryScanReader.Reading(part.number, part.date, part.lines), true);
                result.add(new BakeryMultiScanResult.Part(wz.getId(), wz.getNumber(), List.copyOf(part.pages),
                        part.created, lines.size(), (int) lines.stream().filter(line -> line.getProduct() == null)
                                .count()));
            }
            List<Integer> skipped = new ArrayList<>();
            for (int page = 1; page <= pageCount; page++) {
                if (!used.contains(page)) {
                    skipped.add(page);
                }
            }
            checks.flush();
            return new BakeryMultiScanResult(response(storeId, check, List.of()), result, skipped);
        });
    }

    /**
     * Artykuł pozycji skanu wybrany przez pracownika (także {@code null}: bez artykułu). Nazwa z WZ zostaje
     * zapamiętana dla dostawcy, więc kolejny odczyt jego WZ przypnie ją sam, a pozycje o tej nazwie w pozostałych WZ
     * tej weryfikacji (już odczytanych) dostają ten artykuł od razu, z ilościami w swoich WZ. Pozycje wybrane ręcznie
     * zostają. Ilości bieżącego WZ zapisuje tylko z {@code apply} (przeglądarka przenosi je w polach kafelka).
     */
    @Transactional
    public BakeryWzResponse assignScanLine(UUID storeId, UUID id, UUID wzId, UUID lineId, UUID productId,
            boolean apply, UUID userId) {
        BakeryWz wz = wz(storeId, id, wzId);
        List<BakeryWzScanLine> current = wz.getScan() == null ? List.of() : wz.getScan().getLines();
        BakeryWzScanLine line = current.stream().filter(found -> found.getId().equals(lineId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono pozycji skanu"));
        Product product = productId == null ? null
                : catalog.findInStore(storeId, Set.of(productId)).stream().findFirst()
                        .orElseThrow(() -> ApiException.badRequest("Nie znaleziono artykułu w kartotece sklepu"));
        List<BakeryWz> tiles = wzs.findWithLines(List.of(id)).stream().filter(tile -> tile.getScan() != null)
                .toList();
        Map<UUID, Map<UUID, ScanTotal>> before = new HashMap<>();
        tiles.forEach(tile -> before.put(tile.getId(), scanTotals(tile.getScan().getLines())));
        before.putIfAbsent(wz.getId(), scanTotals(current));
        AppUser user = users.getReferenceById(userId);
        line.assign(product, user);
        Supplier supplier = wz.getCheck().getSupplier();
        String key = nameKey(line.getName());
        Set<UUID> changed = new HashSet<>();
        if (!key.isEmpty()) {
            Optional<BakeryScanName> known = scanNames.findActive(storeId, supplier.getId(), key);
            boolean same = known.map(name -> Objects.equals(id(name.getProduct()), productId)).orElse(false);
            if (!same) {
                known.ifPresent(name -> {
                    name.remove(user);
                    scanNames.saveAndFlush(name);
                });
                scanNames.save(new BakeryScanName(storeId, supplier, key, line.getName(), product, user));
            }
            for (BakeryWz tile : tiles) {
                for (BakeryWzScanLine other : tile.getScan().getLines()) {
                    if (other != line && other.getSource() != BakeryScanMatch.MANUAL
                            && !Objects.equals(id(other.getProduct()), productId)
                            && key.equals(nameKey(other.getName()))) {
                        other.remember(product);
                        changed.add(tile.getId());
                    }
                }
            }
        }
        if (apply) {
            changed.add(wz.getId());
        } else {
            changed.remove(wz.getId());
        }
        if (!changed.isEmpty()) {
            Set<UUID> listed = listed(articles(storeId, wz.getCheck()));
            for (BakeryWz tile : tiles.isEmpty() ? List.of(wz) : tiles) {
                if (changed.contains(tile.getId())) {
                    applyScanTotals(tile, before.get(tile.getId()), tile.getScan().getLines(), listed);
                }
            }
        }
        return mapper.toResponse(wz);
    }

    private static Set<UUID> listed(List<BakeryArticle> articles) {
        return articles.stream().map(BakeryArticle::productId).collect(Collectors.toSet());
    }

    private record ScanTotal(BigDecimal quantity, BigDecimal returned) {
    }

    /** Ilości ze skanu zsumowane na artykuł (dwie pozycje WZ bywają tym samym artykułem). */
    private static Map<UUID, ScanTotal> scanTotals(List<BakeryWzScanLine> lines) {
        Map<UUID, ScanTotal> totals = new HashMap<>();
        for (BakeryWzScanLine line : lines) {
            if (line.getProduct() == null) {
                continue;
            }
            totals.merge(line.getProduct().getId(), new ScanTotal(line.getQuantity(), line.getReturnQuantity()),
                    (a, b) -> new ScanTotal(add(a.quantity(), b.quantity()), add(a.returned(), b.returned())));
        }
        return totals;
    }

    private static BigDecimal add(BigDecimal a, BigDecimal b) {
        return a == null ? b : b == null ? a : a.add(b);
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    /**
     * Ilości ze skanu zapisane od razu w tabeli WZ (telefon, skan kilku WZ, inne WZ przy przypięciu nazwy), jak
     * w kafelku: artykuł dostaje sumę swoich pozycji, a artykuł, z którego pozycja odeszła, traci ilość tylko wtedy, gdy
     * nikt jej nie zmienił. Artykuł spoza listy WZ ({@code listed}) dochodzi jako dopisany ręcznie.
     */
    private void applyScanTotals(BakeryWz wz, Map<UUID, ScanTotal> before, List<BakeryWzScanLine> after,
            Set<UUID> listed) {
        Map<UUID, ScanTotal> next = scanTotals(after);
        Map<UUID, Product> products = new HashMap<>();
        after.stream().filter(line -> line.getProduct() != null)
                .forEach(line -> products.put(line.getProduct().getId(), line.getProduct()));
        Map<UUID, BakeryWzLine> lines = wz.getLines().stream()
                .collect(Collectors.toMap(line -> line.getProduct().getId(), Function.identity()));
        Set<UUID> ids = new HashSet<>(before.keySet());
        ids.addAll(next.keySet());
        for (UUID productId : ids) {
            ScanTotal was = before.getOrDefault(productId, new ScanTotal(null, null));
            ScanTotal now = next.getOrDefault(productId, new ScanTotal(null, null));
            BakeryWzLine line = lines.get(productId);
            if (line == null) {
                if (now.quantity() == null && now.returned() == null) {
                    continue;
                }
                line = new BakeryWzLine(wz, products.get(productId));
                wz.getLines().add(line);
            }
            BigDecimal quantity = now.quantity() != null ? now.quantity()
                    : was.quantity() != null && same(line.getQuantity(), was.quantity()) ? null : line.getQuantity();
            BigDecimal returned = now.returned() != null ? now.returned()
                    : was.returned() != null && same(line.getReturnQuantity(), was.returned()) ? null
                            : line.getReturnQuantity();
            line.set(quantity, now.quantity() != null ? now.quantity() : null, returned,
                    now.returned() != null ? now.returned() : null, line.isManual() || !listed.contains(productId));
        }
        wz.getLines().removeIf(line -> !line.isManual() && !nonZero(line.getQuantity())
                && !nonZero(line.getReturnQuantity()));
        wzs.saveAndFlush(wz);
    }

    private static UUID id(Product product) {
        return product == null ? null : product.getId();
    }

    /** Nazwa z WZ do porównań: model raz oddaje polskie litery, raz nie, a odstępy i kropki bywają różne. */
    static String nameKey(String name) {
        String key = ReportText.normalize(name);
        return key.length() > NAME_LENGTH ? key.substring(0, NAME_LENGTH) : key;
    }

    private BakeryCheckResponse response(UUID storeId, BakeryCheck check, List<String> notices) {
        Supplier supplier = check.getSupplier();
        List<Document> pinned = checks.findDocuments(List.of(check.getId())).stream()
                .map(BakeryCheckDocument::getDocument).toList();
        return new BakeryCheckResponse(check.getId(), supplier.getId(), supplier.getName(), supplier.getNip(),
                supplierDirectory.complaintsEmail(storeId, supplier.getId()), mailbox.address(),
                bons(storeId, pinned), invoices(storeId, check),
                wzs.findWithLines(List.of(check.getId())).stream().map(mapper::toResponse).toList(),
                articles(storeId, check), scanReader.available(), notices, returnRules.of(supplier.getId()));
    }

    /** Przypięte faktury (ze stanem korekty po wysłaniu błędów) i ich korekty, które dołączają się same. */
    private List<BakeryInvoice> invoices(UUID storeId, BakeryCheck check) {
        Map<UUID, BakeryInvoice> result = new LinkedHashMap<>();
        List<BakeryCheckInvoice> links = checks.findInvoices(List.of(check.getId()));
        List<KsefInvoice> corrections = ksefCorrections.correctionsOfInvoices(storeId,
                links.stream().map(link -> link.getInvoice().getId()).toList());
        links.forEach(link -> result.put(link.getInvoice().getId(), invoice(link.getInvoice(), true,
                correctionStatus(link, corrections), link.getCorrectionRequestedAt())));
        corrections.forEach(invoice -> result.putIfAbsent(invoice.getId(),
                invoice(invoice, false, BakeryCorrectionStatus.NONE, null)));
        return List.copyOf(result.values());
    }

    private static BakeryInvoice invoice(KsefInvoice invoice, boolean pinned, BakeryCorrectionStatus status,
            java.time.Instant requestedAt) {
        return new BakeryInvoice(invoice.getId(), invoice.getInvoiceNumber(), invoice.getIssueDate(),
                invoice.getNetAmount(), invoice.isCorrection(), pinned, status, requestedAt);
    }

    /**
     * Stan korekty przypiętej faktury: czeka od wysłania błędów, aż przyjdzie korekta tej faktury wystawiona w dniu
     * wysłania albo później (wcześniejsza jest już w porównaniu) albo pracownik zamknie sprawę.
     */
    static BakeryCorrectionStatus correctionStatus(BakeryCheckInvoice link, List<KsefInvoice> corrections) {
        if (link.getCorrectionRequestedAt() == null) {
            return BakeryCorrectionStatus.NONE;
        }
        if (link.getCorrectionClosedAt() != null) {
            return BakeryCorrectionStatus.CLOSED;
        }
        LocalDate requested = LocalDate.ofInstant(link.getCorrectionRequestedAt(), StoreTime.ZONE);
        String number = link.getInvoice().getInvoiceNumber();
        boolean received = corrections.stream()
                .filter(correction -> correction.getIssueDate() != null && !correction.getIssueDate().isBefore(requested))
                .anyMatch(correction -> correction.getCorrectedInvoices().stream()
                        .anyMatch(ref -> number.equals(ref.invoiceNumber())));
        return received ? BakeryCorrectionStatus.RECEIVED : BakeryCorrectionStatus.AWAITING;
    }

    /**
     * Artykuły dostawcy z kartoteki bez odznaczonych i artykuły z przypiętych przyjęć, po nazwie. Przyjęcie ma
     * pierwszeństwo przed odznaczeniem, bo pokazuje, że towar przyjechał (a kartoteka bywa nieaktualna).
     */
    private List<BakeryArticle> articles(UUID storeId, BakeryCheck check) {
        Map<UUID, Product> found = new HashMap<>();
        supplierArticles.shownInCatalog(storeId, check.getSupplier())
                .forEach(product -> found.put(product.getId(), product));
        List<Document> pinned = checks.findDocuments(List.of(check.getId())).stream()
                .map(BakeryCheckDocument::getDocument).toList();
        if (!pinned.isEmpty()) {
            Set<String> itm8s = new HashSet<>();
            for (Document document : pinned) {
                corrected(storeId, document).lines().forEach(line -> itm8s.add(line.itm8()));
            }
            products.findByStoreIdAndItm8In(storeId, itm8s).forEach(product -> found.put(product.getId(), product));
        }
        return found.values().stream()
                .sorted(Comparator.comparing(Product::getName, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(mapper::toArticle).toList();
    }

    /** Linie przyjęcia tak, jak je wprowadzono, bez korekt ({@code delivery} może być bez wczytanych linii). */
    public List<DocumentLine> enteredLines(UUID storeId, Document delivery) {
        return documents.findWithLines(storeId, DocumentType.PZ, delivery.getId())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przyjęcia")).getLines();
    }

    /** Przyjęcie po korektach ({@code delivery} może być bez wczytanych linii). */
    public CorrectedDelivery corrected(UUID storeId, Document delivery) {
        Document withLines = documents.findWithLines(storeId, DocumentType.PZ, delivery.getId())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przyjęcia"));
        List<DeliveryCorrection> links = corrections.correctionsOf(List.of(withLines))
                .getOrDefault(withLines.getId(), List.of());
        return corrections.corrected(withLines, corrections.correctionDocuments(storeId, links));
    }

    private Supplier supplier(UUID storeId, UUID id) {
        return suppliers.findInStore(storeId, id)
                .orElseThrow(() -> ApiException.badRequest("Wybierz dostawcę z listy dostawców sklepu"));
    }

    private Document bon(UUID storeId, UUID documentId) {
        return documents.findHeader(storeId, DocumentType.PZ, documentId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przyjęcia"));
    }

    private BakeryCheck find(UUID storeId, UUID id) {
        return checks.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono weryfikacji"));
    }

    private BakeryCheck check(UUID storeId, UUID id) {
        BakeryCheck check = find(storeId, id);
        if (check.isDeleted()) {
            throw ApiException.notFound("Ta weryfikacja jest usunięta");
        }
        return check;
    }

    private BakeryWz wz(UUID storeId, UUID id, UUID wzId) {
        check(storeId, id);
        return wzs.findInCheck(id, wzId).orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu WZ"));
    }

    private static boolean nonZero(BigDecimal value) {
        return value != null && value.signum() != 0;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
