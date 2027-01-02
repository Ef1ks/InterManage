package com.intermanage.backend.dataentry.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InvoiceXml;
import com.intermanage.backend.dataentry.component.PriceControlFile;
import com.intermanage.backend.dataentry.dto.BaseSupplierCodeItem;
import com.intermanage.backend.dataentry.dto.BaseSupplierCodeRequest;
import com.intermanage.backend.dataentry.dto.CatalogListItem;
import com.intermanage.backend.dataentry.dto.CatalogListPage;
import com.intermanage.backend.dataentry.dto.CatalogListRequest;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.DataEntryDelivery;
import com.intermanage.backend.dataentry.dto.DataEntryInvoice;
import com.intermanage.backend.dataentry.dto.DataEntryInvoiceItem;
import com.intermanage.backend.dataentry.dto.DataEntryInvoicePage;
import com.intermanage.backend.dataentry.dto.InvoiceBulkRequest;
import com.intermanage.backend.dataentry.dto.InvoiceBulkResult;
import com.intermanage.backend.dataentry.dto.InvoiceBulkUndoRequest;
import com.intermanage.backend.dataentry.dto.InvoiceMarkRequest;
import com.intermanage.backend.dataentry.dto.SkippedSupplier;
import com.intermanage.backend.dataentry.dto.SkippedSupplierRequest;
import com.intermanage.backend.dataentry.dto.CorrectionDelivery;
import com.intermanage.backend.dataentry.dto.CorrectionDeliveryLine;
import com.intermanage.backend.dataentry.dto.ExportRequest;
import com.intermanage.backend.dataentry.dto.NomenclatureItem;
import com.intermanage.backend.dataentry.dto.PriceBenchmark;
import com.intermanage.backend.dataentry.dto.ProductLink;
import com.intermanage.backend.dataentry.dto.ProductLinkRequest;
import com.intermanage.backend.dataentry.component.LabelFile;
import com.intermanage.backend.dataentry.component.OrderFile;
import com.intermanage.backend.dataentry.dto.LabelRequest;
import com.intermanage.backend.dataentry.dto.OrderFileRequest;
import com.intermanage.backend.dataentry.dto.ProtocolRequest;
import com.intermanage.backend.dataentry.dto.SuggestionRequest;
import com.intermanage.backend.dataentry.dto.SuggestionResponse;
import com.intermanage.backend.dataentry.dto.PendingArticle;
import com.intermanage.backend.dataentry.dto.ProductDraftRequest;
import com.intermanage.backend.dataentry.dto.ProductDraftResult;
import com.intermanage.backend.dataentry.dto.ProductDraftUndoRequest;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;
import com.intermanage.backend.dataentry.dto.PriceControlFiles;
import com.intermanage.backend.dataentry.dto.PriceControlSeenRequest;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.dto.TemporaryXmlRequest;
import com.intermanage.backend.dataentry.dto.XmlDocument;
import com.intermanage.backend.dataentry.dto.XmlExportItem;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.entity.DataEntryXmlExport;
import com.intermanage.backend.dataentry.service.BaseSupplierCodeService;
import com.intermanage.backend.dataentry.service.DataEntryCorrectionService;
import com.intermanage.backend.dataentry.service.DataEntryInvoiceService;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.dataentry.service.DataEntrySuggestionService;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryXmlService;
import com.intermanage.backend.ksef.component.KsefInvoicePdf;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.ksef.service.KsefSupplierAccessService;
import com.intermanage.backend.store.entity.ProtocolKind;

import jakarta.validation.Valid;

/**
 * Wprowadzanie danych: faktura z KSeF w tabeli (z kartoteką sklepu), artykuły po EAN-ie, nomenklatura, propozycje AI
 * dla nowych artykułów (EDIT, bo każde wywołanie modelu kosztuje), plik XML faktury dla programu sklepu, eksport
 * tabeli do Excela i protokoły PROTO1-6.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/data-entry")
public class DataEntryController {

    private static final String VIEW =
            "hasAuthority('DATA_ENTRY:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    /** Podpowiedzi, makra i pliki dla programu sklepu, wspólne dla wszystkich narzędzi danych. */
    private static final String SHARED =
            "hasAuthority('DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)";

    private final DataEntryService service;
    private final DataEntrySuggestionService suggestionService;
    private final DataEntryProtocolService protocolService;
    private final DataEntryLinkService linkService;
    private final DataEntryInvoiceService invoiceService;
    private final DataEntryXmlService xmlService;
    private final DataEntryProductFileService productFileService;
    private final DataEntryPriceControlService priceControlService;
    private final DataEntryCorrectionService corrections;
    private final BaseSupplierCodeService baseSupplierCodes;
    private final KsefSupplierAccessService supplierAccess;

    public DataEntryController(DataEntryService service, DataEntrySuggestionService suggestionService,
            DataEntryProtocolService protocolService, DataEntryLinkService linkService,
            DataEntryInvoiceService invoiceService, DataEntryXmlService xmlService,
            DataEntryProductFileService productFileService, DataEntryPriceControlService priceControlService,
            DataEntryCorrectionService corrections, BaseSupplierCodeService baseSupplierCodes,
            KsefSupplierAccessService supplierAccess) {
        this.supplierAccess = supplierAccess;
        this.service = service;
        this.baseSupplierCodes = baseSupplierCodes;
        this.suggestionService = suggestionService;
        this.protocolService = protocolService;
        this.linkService = linkService;
        this.invoiceService = invoiceService;
        this.xmlService = xmlService;
        this.productFileService = productFileService;
        this.priceControlService = priceControlService;
        this.corrections = corrections;
    }

    /**
     * Faktury KSeF są częścią pracy narzędzia, więc wystarczy {@code DATA_ENTRY:VIEW} (bez osobnego dostępu do KSeF).
     * To samo okno wczytuje fakturę w Zakupie mięsa, więc wystarcza też {@code MEAT_PURCHASES:VIEW}.
     */
    private static final String INVOICES = "hasAnyAuthority('DATA_ENTRY:VIEW', 'MEAT_PURCHASES:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)";
    /** Wydruk faktury: też Przyjęcie dostaw (faktura dostawy w „Nowe dostawy”). */
    private static final String INVOICE_PDF =
            "hasAnyAuthority('DATA_ENTRY:VIEW', 'MEAT_PURCHASES:VIEW', 'DELIVERY_INTAKE:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)";
    /** Lista towarów i propozycje przypięcia: też Przyjęcie dostaw (wybór artykułu pozycji bez EAN-u w podglądzie). */
    private static final String LOOKUP = "hasAnyAuthority('DATA_TOOLS:VIEW', 'DELIVERY_INTAKE:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)";

    /**
     * Okno wczytywania: faktury ({@code kind=INVOICES}) albo korekty ({@code CORRECTIONS}) sklepu, strony po 100;
     * {@code status}: NEW do wczytania (domyślnie, pobrane też), DONE wczytane i nie moje, ALL; {@code internalId} jak
     * w Fakturach KSeF (puste = IDWew sklepu i bez IDWew, OWN, NONE, MINE = moje i nierozpoznane);
     * {@code myDeliveries}: tylko faktury z przyjęciem PZ w sklepie i korekty faktur, które je mają;
     * {@code quantityChanges}: bez korekt tylko na kwoty (nieodczytane zostają).
     */
    @GetMapping("/invoices")
    @PreAuthorize(INVOICES)
    public DataEntryInvoicePage invoices(@PathVariable UUID storeId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) String query, @RequestParam(required = false) String internalId,
            @RequestParam(defaultValue = "INVOICES") String kind,
            @RequestParam(defaultValue = "NEW") DataEntryInvoiceService.ListStatus status,
            @RequestParam(defaultValue = "false") boolean showSkipped,
            @RequestParam(defaultValue = "false") boolean myDeliveries,
            @RequestParam(defaultValue = "false") boolean quantityChanges,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceService.list(storeId, principal.getId(), page, query, internalId, "CORRECTIONS".equals(kind),
                status, showSkipped, myDeliveries, quantityChanges);
    }

    /** Znacznik faktury: LOADED po wczytaniu do tabeli, NOT_MINE "nie moja faktura" (DOWNLOADED daje pobranie PDF). */
    @PostMapping("/invoices/{invoiceId}/marks")
    @PreAuthorize(INVOICES)
    public DataEntryInvoiceItem mark(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @Valid @RequestBody InvoiceMarkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceService.mark(storeId, invoiceId, request.kind(), principal.getId());
    }

    /**
     * Działanie na zaznaczonych fakturach (podanych albo wszystkich pasujących do filtrów listy): wczytane, nie moje
     * albo z powrotem do wczytania.
     */
    @PostMapping("/invoices/bulk")
    @PreAuthorize(INVOICES)
    public InvoiceBulkResult bulk(@PathVariable UUID storeId, @Valid @RequestBody InvoiceBulkRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceService.bulk(storeId, request, principal.getId());
    }

    /** „Cofnij” działania zbiorczego. */
    @PostMapping("/invoices/bulk/undo")
    @PreAuthorize(INVOICES)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void undoBulk(@PathVariable UUID storeId, @RequestBody InvoiceBulkUndoRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        invoiceService.undoBulk(storeId, request, principal.getId());
    }

    /** Faktura wraca na listę "Do wczytania" (znaczniki sklepu dostają znacznik usunięcia). */
    @DeleteMapping("/invoices/{invoiceId}/marks")
    @PreAuthorize(INVOICES)
    public DataEntryInvoiceItem restoreInvoice(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceService.restore(storeId, invoiceId, principal.getId());
    }

    /** PDF faktury: {@code variant=BASIC} (domyślnie, do wprowadzania) albo FULL; zapisuje informację "pobrana". */
    @GetMapping("/invoices/{invoiceId}/pdf")
    @PreAuthorize(INVOICE_PDF)
    public ResponseEntity<byte[]> invoicePdf(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @RequestParam(defaultValue = "BASIC") KsefInvoicePdf.Variant variant,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        supplierAccess.requireReadable(principal.getId(), storeId, invoiceId);
        KsefInvoiceService.ExportFile file = invoiceService.pdf(storeId, invoiceId, variant, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(file.content());
    }

    @GetMapping("/skipped-suppliers")
    @PreAuthorize(INVOICES)
    public List<SkippedSupplier> skippedSuppliers(@PathVariable UUID storeId) {
        return invoiceService.skippedSuppliers(storeId);
    }

    /**
     * Reguła dostawcy w oknie wczytywania (niezależnie od pomijanych w Fakturach KSeF): {@code mode} HIDDEN pomijany,
     * DONE odkładany do wczytanych.
     */
    @PostMapping("/skipped-suppliers")
    @PreAuthorize(INVOICES)
    public SkippedSupplier skipSupplier(@PathVariable UUID storeId, @Valid @RequestBody SkippedSupplierRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceService.skip(storeId, request, principal.getId());
    }

    @DeleteMapping("/skipped-suppliers/{id}")
    @PreAuthorize(INVOICES)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unskipSupplier(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        invoiceService.unskip(storeId, id, principal.getId());
    }

    @PostMapping("/skipped-suppliers/{id}/restore")
    @PreAuthorize(INVOICES)
    public SkippedSupplier restoreSkippedSupplier(@PathVariable UUID storeId, @PathVariable UUID id) {
        return invoiceService.restoreSkipped(storeId, id);
    }

    /**
     * Kody dostawców z refaktur bazy SCA PR ("DDDKodDostawcy") z przypisaniem do dostawcy; wspólne dla firmy. Po
     * przypisaniu wyszukiwarka faktur znajduje refaktury po nazwie dostawcy.
     */
    @GetMapping("/base-supplier-codes")
    @PreAuthorize(INVOICES)
    public List<BaseSupplierCodeItem> baseSupplierCodes(@PathVariable UUID storeId) {
        return baseSupplierCodes.list(storeId);
    }

    /** Przypisanie kodu: {@code supplierId} z listy dostawców sklepu albo sama nazwa; poprzednie dostaje znacznik. */
    @PutMapping("/base-supplier-codes/{code}")
    @PreAuthorize(INVOICES)
    public BaseSupplierCodeItem.Assignment assignBaseSupplierCode(@PathVariable UUID storeId,
            @PathVariable String code, @Valid @RequestBody BaseSupplierCodeRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return baseSupplierCodes.assign(storeId, code, request, principal.getId());
    }

    @DeleteMapping("/base-supplier-codes/assignments/{id}")
    @PreAuthorize(INVOICES)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeBaseSupplierCode(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        baseSupplierCodes.remove(storeId, id, principal.getId());
    }

    @PostMapping("/base-supplier-codes/assignments/{id}/restore")
    @PreAuthorize(INVOICES)
    public BaseSupplierCodeItem.Assignment restoreBaseSupplierCode(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return baseSupplierCodes.restore(storeId, id, principal.getId());
    }

    /** Pozycje faktury z KSeF z artykułami z kartoteki; {@code source}: skąd wziąć EAN (domyślnie AUTO). */
    @GetMapping("/invoices/{invoiceId}")
    @PreAuthorize(INVOICES)
    public DataEntryInvoice invoice(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @RequestParam(required = false) String source, @AuthenticationPrincipal AppUserPrincipal principal) {
        supplierAccess.requireReadable(principal.getId(), storeId, invoiceId);
        return service.invoice(storeId, invoiceId, source);
    }

    /** Przyjęcia do faktury korygującej: faktur korygowanych i pasujące do {@code query}. */
    @GetMapping("/invoices/{invoiceId}/correction-deliveries")
    @PreAuthorize(INVOICES)
    public List<CorrectionDelivery> correctionDeliveries(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @RequestParam(required = false) String query, @AuthenticationPrincipal AppUserPrincipal principal) {
        supplierAccess.requireReadable(principal.getId(), storeId, invoiceId);
        return corrections.deliveries(storeId, invoiceId, query);
    }

    /** Linie przyjęcia wybranego do faktury korygującej, z artykułami z kartoteki. */
    @GetMapping("/invoices/{invoiceId}/correction-deliveries/{documentId}/lines")
    @PreAuthorize(INVOICES)
    public List<CorrectionDeliveryLine> correctionDeliveryLines(@PathVariable UUID storeId,
            @PathVariable UUID invoiceId, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        supplierAccess.requireReadable(principal.getId(), storeId, invoiceId);
        return corrections.lines(storeId, invoiceId, documentId);
    }

    /**
     * Przyjęcie PZ z raportu (Weryfikacja przyjęć, przepłacone, ceny zakupu…) do tabeli: faktury KSeF, które konto może
     * otworzyć, i linie bonu po korektach.
     */
    @GetMapping("/deliveries/{documentId}")
    @PreAuthorize(VIEW)
    public DataEntryDelivery delivery(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return corrections.delivery(storeId, documentId, invoiceId -> {
            try {
                supplierAccess.requireReadable(principal.getId(), storeId, invoiceId);
                return true;
            } catch (ApiException e) {
                return false;
            }
        });
    }

    /** Artykuły z kartoteki dla wpisanych EAN-ów albo ITM8 ({@code ?ean=…&ean=…}). */
    @GetMapping("/products")
    @PreAuthorize(SHARED)
    public List<CatalogProduct> products(@PathVariable UUID storeId, @RequestParam List<String> ean) {
        return service.lookup(storeId, ean, true);
    }

    /**
     * Wolne kody 240001-242999 (pełne EAN-y) do zakładania nowych artykułów ważonych; też dla przyjęcia dostaw (nowy
     * artykuł w „Przypisz artykuły”).
     */
    @GetMapping("/free-scale-codes")
    @PreAuthorize(LOOKUP)
    public List<String> freeScaleCodes(@PathVariable UUID storeId) {
        return service.freeScaleCodes(storeId);
    }

    /**
     * Lista towarów z kartoteki z filtrem nad każdą kolumną (fragment, {@code *} = dowolny ciąg), nomenklaturą,
     * przedziałami cen i sortowaniem po stanie; strony po 100 od {@code page} = 0.
     */
    @GetMapping("/catalog")
    @PreAuthorize(LOOKUP)
    public CatalogListPage catalog(@PathVariable UUID storeId, @ModelAttribute CatalogListRequest request) {
        return service.catalogList(storeId, request);
    }

    /** Propozycje artykułów do przypięcia pozycji bez EAN-u: podobne nazwy, najpierw towar dostawcy o tym NIP-ie. */
    @GetMapping("/link-suggestions")
    @PreAuthorize(LOOKUP)
    public List<CatalogListItem> linkSuggestions(@PathVariable UUID storeId, @RequestParam String text,
            @RequestParam(required = false) String sellerNip) {
        return linkService.suggestions(storeId, text, sellerNip);
    }

    /** Przypina kod pozycji dostawcy do artykułu: kolejne faktury tego dostawcy wczytują go od razu. */
    @PostMapping("/links")
    @PreAuthorize(SHARED)
    public ProductLink link(@PathVariable UUID storeId, @Valid @RequestBody ProductLinkRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return linkService.link(storeId, request, principal.getId());
    }

    /** Odpięcie (znacznik). */
    @DeleteMapping("/links/{linkId}")
    @PreAuthorize(SHARED)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unlink(@PathVariable UUID storeId, @PathVariable UUID linkId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        linkService.unlink(storeId, linkId, principal.getId());
    }

    @GetMapping("/nomenclatures")
    @PreAuthorize(SHARED)
    public List<NomenclatureItem> nomenclatures(@PathVariable UUID storeId) {
        return service.nomenclature(storeId);
    }

    @GetMapping("/price-benchmarks")
    @PreAuthorize(VIEW)
    public List<PriceBenchmark> priceBenchmarks(@PathVariable UUID storeId) {
        return service.priceBenchmarks(storeId);
    }

    @PostMapping("/suggestions")
    @PreAuthorize(EDIT)
    public SuggestionResponse suggestions(@PathVariable UUID storeId, @Valid @RequestBody SuggestionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return suggestionService.suggest(storeId, request, principal.getId());
    }

    @PostMapping("/export/xlsx")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> export(@PathVariable UUID storeId, @Valid @RequestBody ExportRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DataEntryService.ExportFile file = service.export(storeId, request, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file.content());
    }

    /**
     * Plik XML faktury dla programu sklepu; zapisuje go przeglądarka w wybranym folderze. Nagłówek {@code X-Xml-Export-Id}
     * to wpis, który po udanym zapisie na dysku potwierdza {@code POST /xml-history/{id}/saved} (dopiero wtedy jest
     * w historii).
     */
    @PostMapping("/export/xml")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> exportXml(@PathVariable UUID storeId, @Valid @RequestBody ExportRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DataEntryXmlService.ExportedFile file = xmlService.export(storeId, request, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header(XML_EXPORT_ID, file.id().toString())
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, XML_EXPORT_ID)
                .contentType(new MediaType(MediaType.APPLICATION_XML, InvoiceXml.CHARSET))
                .body(file.content());
    }

    private static final String XML_EXPORT_ID = "X-Xml-Export-Id";

    /** Plik nowych i zmienionych artykułów (CADBEZP, .xls) dla programu sklepu, zapisywany razem z plikiem XML. */
    @PostMapping("/export/product-file")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> exportProductFile(@PathVariable UUID storeId,
            @Valid @RequestBody ProductFileRequest request) {
        DataEntryService.ExportFile file = productFileService.file(storeId, request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.ms-excel"))
                .body(file.content());
    }

    /**
     * Program sklepu poprawnie wczytał plik CADBEZP: nowe artykuły z pliku zostają szkicami, które rozstrzyga kolejny
     * raport kartoteki.
     */
    @PostMapping("/product-drafts")
    @PreAuthorize(SHARED)
    public ProductDraftResult confirmProductFile(@PathVariable UUID storeId,
            @Valid @RequestBody ProductDraftRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return productFileService.confirm(storeId, request, principal.getId());
    }

    /** Artykuły wprowadzone do programu sklepu, których nie ma jeszcze w kartotece (do przypisania pozycji faktury). */
    @GetMapping("/product-drafts")
    @PreAuthorize(LOOKUP)
    public List<PendingArticle> pendingArticles(@PathVariable UUID storeId) {
        return productFileService.pending(storeId);
    }

    /** „Cofnij” potwierdzenia pliku CADBEZP. */
    @PostMapping("/product-drafts/undo")
    @PreAuthorize(SHARED)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void undoProductDrafts(@PathVariable UUID storeId, @Valid @RequestBody ProductDraftUndoRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        productFileService.undo(storeId, request.ids(), principal.getId());
    }

    /**
     * Plik CTRLPRIX (zmienione ceny sprzedaży) zapisywany razem z plikiem XML w folderze plików PROTO; od razu trafia do
     * historii. W nagłówku kod dostawcy do komunikatu.
     */
    @PostMapping("/export/price-control")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> exportPriceControl(@PathVariable UUID storeId,
            @Valid @RequestBody PriceControlRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return priceControlFile(priceControlService.generate(storeId, request, principal.getId(),
                principal.getUsername()));
    }

    /** Niewgrane pliki CTRLPRIX sklepu (wszystkie) i ostatnie wgrane. */
    @GetMapping("/price-control-files")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlFiles(@PathVariable UUID storeId) {
        return priceControlService.history(storeId);
    }

    /** Liczba niewgranych zmian cen do licznika w menu. */
    @GetMapping("/price-control-files/pending-count")
    @PreAuthorize(SHARED)
    public Map<String, Long> priceControlPendingCount(@PathVariable UUID storeId) {
        return Map.of("count", priceControlService.pendingCount(storeId));
    }

    /** Pliki widziane w folderze z końcówką .TraiteN: program sklepu je wczytał. */
    @PostMapping("/price-control-files/seen")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlSeen(@PathVariable UUID storeId,
            @Valid @RequestBody PriceControlSeenRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return priceControlService.seen(storeId, request, principal.getId());
    }

    @PutMapping("/price-control-files/{id}/loaded")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlMarkLoaded(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return priceControlService.markLoaded(storeId, id, principal.getId());
    }

    @DeleteMapping("/price-control-files/{id}/loaded")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlUnmarkLoaded(@PathVariable UUID storeId, @PathVariable UUID id) {
        return priceControlService.unmarkLoaded(storeId, id);
    }

    @DeleteMapping("/price-control-files/{id}")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlDelete(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return priceControlService.delete(storeId, id, principal.getId());
    }

    @PostMapping("/price-control-files/{id}/restore")
    @PreAuthorize(SHARED)
    public PriceControlFiles priceControlRestore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return priceControlService.restore(storeId, id);
    }

    /** Plik CTRLPRIX z historii, z tą samą nazwą i treścią. */
    @GetMapping("/price-control-files/{id}/file")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> priceControlFile(@PathVariable UUID storeId, @PathVariable UUID id) {
        return priceControlFile(priceControlService.file(storeId, id));
    }

    /** Ponowny zapis zmiany cen: ta sama treść pod nazwą z bieżącą godziną (program sklepu pomija znane nazwy). */
    @PostMapping("/price-control-files/{id}/resave")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> priceControlResave(@PathVariable UUID storeId, @PathVariable UUID id) {
        return priceControlFile(priceControlService.resave(storeId, id));
    }

    private static ResponseEntity<byte[]> priceControlFile(DataEntryPriceControlFile file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.getFileName(), StandardCharsets.UTF_8).build().toString())
                .header(SUPPLIER_CODE, file.getSupplierCode() != null ? file.getSupplierCode() : "")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, SUPPLIER_CODE)
                .contentType(MediaType.parseMediaType(PriceControlFile.CONTENT_TYPE))
                .body(file.getContent());
    }

    private static final String SUPPLIER_CODE = "X-Supplier-Code";

    /** Przeglądarka zapisała plik na dysku: od teraz jest w historii. Ta sama tabela co przy generowaniu pliku. */
    @PostMapping("/xml-history/{id}/saved")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void xmlSaved(@PathVariable UUID storeId, @PathVariable UUID id, @Valid @RequestBody ExportRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        xmlService.confirmSaved(storeId, id, request, principal.getId());
    }

    /** 10 ostatnich zapisów tymczasowych sklepu, od najnowszego. */
    @GetMapping("/xml-temporary")
    @PreAuthorize(VIEW)
    public List<XmlExportItem> xmlTemporary(@PathVariable UUID storeId) {
        return xmlService.temporary(storeId);
    }

    /** "Zapisz tymczasowo": plik XML i tabela z przeglądarki, bez zapisu na dysku; ponad 10 najstarszy znika. */
    @PostMapping("/xml-temporary")
    @PreAuthorize(VIEW)
    public XmlExportItem saveTemporary(@PathVariable UUID storeId, @Valid @RequestBody TemporaryXmlRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return xmlService.saveTemporary(storeId, request.export(), request.draft(), principal.getId());
    }

    @DeleteMapping("/xml-temporary/{id}")
    @PreAuthorize(VIEW)
    public List<XmlExportItem> deleteTemporary(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return xmlService.deleteTemporary(storeId, id, principal.getId());
    }

    @PostMapping("/xml-temporary/{id}/restore")
    @PreAuthorize(VIEW)
    public List<XmlExportItem> restoreTemporary(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return xmlService.restoreTemporary(storeId, id, principal.getId());
    }

    /** 100 ostatnich plików XML zapisanych w sklepie przez "Zapisz XML", od najnowszego. */
    @GetMapping("/xml-history")
    @PreAuthorize(VIEW)
    public List<XmlExportItem> xmlHistory(@PathVariable UUID storeId) {
        return xmlService.history(storeId);
    }

    /** Plik z historii albo zapis tymczasowy jako dokument do tabeli (zapis tymczasowy z tabelą w {@code draft}). */
    @GetMapping("/xml-history/{id}")
    @PreAuthorize(VIEW)
    public XmlDocument xmlHistoryDocument(@PathVariable UUID storeId, @PathVariable UUID id) {
        return xmlService.fromHistory(storeId, id);
    }

    /** Plik z historii do ponownego pobrania, taki jak przy zapisie. */
    @GetMapping("/xml-history/{id}/file")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> xmlHistoryFile(@PathVariable UUID storeId, @PathVariable UUID id) {
        DataEntryXmlExport file = xmlService.file(storeId, id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.getFileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(new MediaType(MediaType.APPLICATION_XML, InvoiceXml.CHARSET))
                .body(file.getContent());
    }

    /** Plik XML faktury z dysku (własny albo od dostawcy) jako dokument do tabeli. */
    @PostMapping("/xml-documents")
    @PreAuthorize(VIEW)
    public XmlDocument readXml(@PathVariable UUID storeId, @RequestParam("file") MultipartFile file) {
        try {
            return xmlService.fromFile(storeId, file.getOriginalFilename(), file.getBytes());
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku");
        }
    }

    /** Plik PROTO1-PROTO6 protokołu z artykułów tabeli; zapisuje go przeglądarka w folderze plików PROTO. */
    @PostMapping("/protocols/{kind}")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> protocol(@PathVariable UUID storeId, @PathVariable ProtocolKind kind,
            @Valid @RequestBody ProtocolRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        ProtocolKind.requireNotTransfer(kind);
        DataEntryProtocolService.ProtocolFile file =
                protocolService.generate(storeId, kind, request, principal.getUsername());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(ProtoFile.CONTENT_TYPE))
                .body(file.content());
    }

    /** Plik etykiet cenowych ETIQUETTE z artykułów tabeli; zapisuje go przeglądarka w folderze plików PROTO. */
    @PostMapping("/export/labels")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> labels(@PathVariable UUID storeId, @Valid @RequestBody LabelRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DataEntryProtocolService.ProtocolFile file = protocolService.labels(request, principal.getUsername());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(LabelFile.CONTENT_TYPE))
                .body(file.content());
    }

    /** Plik zamówienia COMMANDE z artykułów tabeli; zapisuje go przeglądarka w folderze plików PROTO. */
    @PostMapping("/export/order")
    @PreAuthorize(SHARED)
    public ResponseEntity<byte[]> order(@PathVariable UUID storeId, @Valid @RequestBody OrderFileRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DataEntryProtocolService.ProtocolFile file = protocolService.order(request, principal.getUsername());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(OrderFile.CONTENT_TYPE))
                .body(file.content());
    }
}
