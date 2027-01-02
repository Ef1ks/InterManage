package com.intermanage.backend.bakery.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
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
import com.intermanage.backend.bakery.dto.BakeryArticle;
import com.intermanage.backend.bakery.dto.BakeryBon;
import com.intermanage.backend.bakery.dto.BakeryCheckRequest;
import com.intermanage.backend.bakery.dto.BakeryCheckResponse;
import com.intermanage.backend.bakery.dto.BakeryCheckSummary;
import com.intermanage.backend.bakery.dto.BakeryComparison;
import com.intermanage.backend.bakery.dto.BakeryCorrespondence;
import com.intermanage.backend.bakery.dto.BakeryHiddenArticlesRequest;
import com.intermanage.backend.bakery.dto.BakeryInvoiceCandidate;
import com.intermanage.backend.bakery.dto.BakeryLinkRequest;
import com.intermanage.backend.bakery.dto.BakeryMailDraft;
import com.intermanage.backend.bakery.dto.BakeryMailItem;
import com.intermanage.backend.bakery.dto.BakeryMailMessage;
import com.intermanage.backend.bakery.dto.BakeryMailRequest;
import com.intermanage.backend.bakery.dto.BakeryMultiScanResult;
import com.intermanage.backend.bakery.dto.BakeryRecentSupplier;
import com.intermanage.backend.bakery.dto.BakeryScanAssignRequest;
import com.intermanage.backend.bakery.dto.BakeryReturnSettings;
import com.intermanage.backend.bakery.dto.BakeryScanReading;
import com.intermanage.backend.bakery.dto.BakerySupplierArticles;
import com.intermanage.backend.bakery.dto.BakerySupplierEmailRequest;
import com.intermanage.backend.bakery.dto.BakeryWzRequest;
import com.intermanage.backend.bakery.dto.BakeryWzResponse;
import com.intermanage.backend.bakery.dto.BakeryWzReturnRequest;
import com.intermanage.backend.bakery.service.BakeryCheckService;
import com.intermanage.backend.bakery.service.BakeryComparisonService;
import com.intermanage.backend.bakery.service.BakeryMailService;
import com.intermanage.backend.bakery.service.BakeryReturnRuleService;
import com.intermanage.backend.bakery.service.BakerySupplierArticleService;
import com.intermanage.backend.document.service.DocumentService;

import jakarta.validation.Valid;

/**
 * Weryfikacja piekarni. Uprawnienie jak wprowadzanie danych (te same faktury i przypięcia kodów); bony i faktury są
 * częścią tej pracy, więc nie wymagają osobnego dostępu do Dokumentów i KSeF. Usunięcie weryfikacji i WZ oraz odpięcie
 * to znaczniki.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/bakery-checks")
public class BakeryCheckController {

    private static final String ACCESS =
            "hasAuthority('BAKERY_CHECK:VIEW') and @storeAccess.canAccess(authentication, #storeId)";

    private final BakeryCheckService service;
    private final BakeryComparisonService comparison;
    private final BakerySupplierArticleService supplierArticles;
    private final BakeryMailService mails;
    private final BakeryReturnRuleService returnRules;

    public BakeryCheckController(BakeryCheckService service, BakeryComparisonService comparison,
            BakerySupplierArticleService supplierArticles, BakeryMailService mails,
            BakeryReturnRuleService returnRules) {
        this.service = service;
        this.comparison = comparison;
        this.supplierArticles = supplierArticles;
        this.mails = mails;
        this.returnRules = returnRules;
    }

    /** E-mail piekarni do reklamacji, wspólny z kartą dostawcy (kontakt „reklamacje”). */
    @PutMapping("/suppliers/{supplierId}/email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void setSupplierEmail(@PathVariable UUID storeId, @PathVariable UUID supplierId,
            @Valid @RequestBody BakerySupplierEmailRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        mails.setSupplierEmail(storeId, supplierId, request.email(), principal.getId());
    }

    /** Mail z błędami faktury do sprawdzenia przed wysłaniem. */
    @GetMapping("/{id}/invoices/{invoiceId}/mail-draft")
    @PreAuthorize(ACCESS)
    public BakeryMailDraft mailDraft(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return mails.draft(storeId, id, invoiceId, principal.getId());
    }

    /** Mail do piekarni ze skrzynki ofert; z fakturą stawia ją w stan „czeka na korektę”. */
    @PostMapping("/{id}/mails")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(ACCESS)
    public BakeryMailItem sendMail(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody BakeryMailRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return mails.send(storeId, id, request, principal.getId());
    }

    @GetMapping("/{id}/mails")
    @PreAuthorize(ACCESS)
    public BakeryCorrespondence mails(@PathVariable UUID storeId, @PathVariable UUID id) {
        return mails.correspondence(storeId, id);
    }

    /** Nowe maile ze skrzynki (odpowiedzi piekarni) i korespondencja po nich. */
    @PostMapping("/{id}/mails/refresh")
    @PreAuthorize(ACCESS)
    public BakeryCorrespondence refreshMails(@PathVariable UUID storeId, @PathVariable UUID id) {
        return mails.refresh(storeId, id);
    }

    @GetMapping("/{id}/mails/{mailId}")
    @PreAuthorize(ACCESS)
    public BakeryMailMessage mail(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID mailId,
            @RequestParam boolean outgoing) {
        return mails.message(storeId, id, mailId, outgoing);
    }

    /** Sprawa korekty faktury zamknięta przez pracownika ({@code DELETE} otwiera ją z powrotem). */
    @PostMapping("/{id}/invoices/{invoiceId}/correction/closed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void closeCorrection(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        mails.closeCorrection(storeId, id, invoiceId, true, principal.getId());
    }

    @DeleteMapping("/{id}/invoices/{invoiceId}/correction/closed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void reopenCorrection(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        mails.closeCorrection(storeId, id, invoiceId, false, principal.getId());
    }

    @GetMapping("/deliveries")
    @PreAuthorize(ACCESS)
    public List<BakeryBon> deliveries(@PathVariable UUID storeId, @RequestParam UUID supplierId) {
        return service.deliveries(storeId, supplierId);
    }

    @GetMapping("/recent-suppliers")
    @PreAuthorize(ACCESS)
    public List<BakeryRecentSupplier> recentSuppliers(@PathVariable UUID storeId) {
        return service.recentSuppliers(storeId);
    }

    /** Artykuły dostawcy z zaznaczeniem, które są domyślnie na WZ. */
    @GetMapping("/suppliers/{supplierId}/articles")
    @PreAuthorize(ACCESS)
    public BakerySupplierArticles supplierArticles(@PathVariable UUID storeId, @PathVariable UUID supplierId) {
        return supplierArticles.get(storeId, supplierId);
    }

    @PutMapping("/suppliers/{supplierId}/articles")
    @PreAuthorize(ACCESS)
    public BakerySupplierArticles updateSupplierArticles(@PathVariable UUID storeId, @PathVariable UUID supplierId,
            @Valid @RequestBody BakeryHiddenArticlesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return supplierArticles.update(storeId, supplierId, request.hiddenProductIds(), principal.getId());
    }

    /** Jak dostawca rozlicza zwroty z WZ w każdym dniu tygodnia (bez ustawienia: korektą faktury). */
    @GetMapping("/suppliers/{supplierId}/return-rule")
    @PreAuthorize(ACCESS)
    public BakeryReturnSettings returnRule(@PathVariable UUID storeId, @PathVariable UUID supplierId) {
        return returnRules.get(storeId, supplierId);
    }

    @PutMapping("/suppliers/{supplierId}/return-rule")
    @PreAuthorize(ACCESS)
    public BakeryReturnSettings updateReturnRule(@PathVariable UUID storeId, @PathVariable UUID supplierId,
            @Valid @RequestBody BakeryReturnSettings request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return returnRules.update(storeId, supplierId, request, principal.getId());
    }

    @GetMapping("/articles/{itm8}")
    @PreAuthorize(ACCESS)
    public BakeryArticle article(@PathVariable UUID storeId, @PathVariable String itm8) {
        return service.article(storeId, itm8);
    }

    @GetMapping
    @PreAuthorize(ACCESS)
    public List<BakeryCheckSummary> list(@PathVariable UUID storeId, @RequestParam UUID supplierId) {
        return service.list(storeId, supplierId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse create(@PathVariable UUID storeId, @Valid @RequestBody BakeryCheckRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @GetMapping("/{id}")
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.delete(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }

    @GetMapping("/{id}/comparison")
    @PreAuthorize(ACCESS)
    public BakeryComparison comparison(@PathVariable UUID storeId, @PathVariable UUID id) {
        return comparison.compare(storeId, id);
    }

    @PostMapping("/{id}/documents")
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse attachDocument(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody BakeryLinkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.attachDocument(storeId, id, request.id(), principal.getId());
    }

    @DeleteMapping("/{id}/documents/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void detachDocument(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.detachDocument(storeId, id, documentId, principal.getId());
    }

    @GetMapping("/{id}/invoice-candidates")
    @PreAuthorize(ACCESS)
    public List<BakeryInvoiceCandidate> invoiceCandidates(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestParam(required = false) String query) {
        return service.invoiceCandidates(storeId, id, query);
    }

    @PostMapping("/{id}/invoices")
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse attachInvoice(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody BakeryLinkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.attachInvoice(storeId, id, request.id(), principal.getId());
    }

    @DeleteMapping("/{id}/invoices/{invoiceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void detachInvoice(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.detachInvoice(storeId, id, invoiceId, principal.getId());
    }

    /** Ponowny odczyt numerów WZ z faktur. */
    @PostMapping("/{id}/wz/sync")
    @PreAuthorize(ACCESS)
    public BakeryCheckResponse syncWz(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.syncWz(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/wz")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(ACCESS)
    public BakeryWzResponse addWz(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.addWz(storeId, id, principal.getId());
    }

    @PutMapping("/{id}/wz/{wzId}")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse updateWz(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @Valid @RequestBody BakeryWzRequest request) {
        return service.updateWz(storeId, id, wzId, request);
    }

    /** Jak rozliczono zwrot z tego WZ, wbrew dniu tygodnia z ustawień dostawcy. */
    @PutMapping("/{id}/wz/{wzId}/return")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse setWzReturn(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @RequestBody BakeryWzReturnRequest request) {
        return service.setWzReturn(storeId, id, wzId, request.settlement());
    }

    @DeleteMapping("/{id}/wz/{wzId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void deleteWz(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.deleteWz(storeId, id, wzId, principal.getId());
    }

    @PostMapping("/{id}/wz/{wzId}/restore")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse restoreWz(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId) {
        return service.restoreWz(storeId, id, wzId);
    }

    /**
     * Skan kilku WZ w jednym pliku: AI rozdziela strony na dokumenty po numerach WZ, każdy trafia do swojego kafelka
     * (albo nowego) i od razu jest odczytany.
     */
    @PostMapping("/{id}/scans")
    @PreAuthorize(ACCESS)
    public BakeryMultiScanResult readMultiScan(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestParam("file") MultipartFile file, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.readMultiScan(storeId, id, file, principal.getId());
    }

    @PutMapping("/{id}/wz/{wzId}/scan")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse attachScan(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @RequestParam("file") MultipartFile file, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.attachScan(storeId, id, wzId, file, principal.getId());
    }

    @GetMapping("/{id}/wz/{wzId}/scan")
    @PreAuthorize(ACCESS)
    public ResponseEntity<byte[]> scanFile(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId) {
        DocumentService.ExportFile file = service.scanFile(storeId, id, wzId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    @DeleteMapping("/{id}/wz/{wzId}/scan")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(ACCESS)
    public void detachScan(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId) {
        service.detachScan(storeId, id, wzId);
    }

    @PostMapping("/{id}/wz/{wzId}/scan/restore")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse restoreScan(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @Valid @RequestBody BakeryLinkRequest request) {
        return service.restoreScan(storeId, id, wzId, request.id());
    }

    /**
     * Odczyt przypiętego skanu przez AI: pozycje zostają przy skanie, ilości to propozycja do tabeli; {@code apply}
     * (telefon) zapisuje je od razu w WZ.
     */
    @PostMapping("/{id}/wz/{wzId}/scan/read")
    @PreAuthorize(ACCESS)
    public BakeryScanReading readScan(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @RequestParam(defaultValue = "false") boolean apply) {
        return service.readScan(storeId, id, wzId, apply);
    }

    /**
     * Przypięcie pozycji skanu do artykułu (albo bez artykułu); nazwa zostaje zapamiętana dla dostawcy i trafia na
     * pozycje o tej nazwie w innych WZ weryfikacji. Oddaje WZ z pozycjami skanu.
     */
    @PutMapping("/{id}/wz/{wzId}/scan/lines/{lineId}")
    @PreAuthorize(ACCESS)
    public BakeryWzResponse assignScanLine(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID wzId,
            @PathVariable UUID lineId, @RequestBody BakeryScanAssignRequest request,
            @RequestParam(defaultValue = "false") boolean apply, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.assignScanLine(storeId, id, wzId, lineId, request.productId(), apply, principal.getId());
    }
}
