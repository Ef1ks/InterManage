package com.intermanage.backend.pricecheck.controller;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.pricecheck.dto.PurchasePriceComparison;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService.Cadencier;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService.Sort;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService.Suppliers;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService.View;

/**
 * Porównanie cen zakupu w sklepach (kafelek w Raportach). Bon i faktura przyjęcia idą przez raport, bo jego kolumny
 * to też inne sklepy użytkownika, a raport wymaga tylko {@code REPORT_STORE_ARTICLES:VIEW}. Łączenie artykułów sklepów:
 * {@code /article-links} (moduł {@code product}).
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/purchase-prices")
@PreAuthorize("hasAuthority('REPORT_STORE_ARTICLES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class PurchasePriceComparisonController {

    private final PurchasePriceComparisonService service;

    public PurchasePriceComparisonController(PurchasePriceComparisonService service) {
        this.service = service;
    }

    /**
     * Strona wierszy; {@code stores} puste = wszystkie sklepy użytkownika. {@code onlyStore}: przy {@code view=ONLY}
     * towary kupione tylko w tym sklepie.
     */
    @GetMapping
    public PurchasePriceComparison report(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<UUID> stores,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) List<String> nomenclatures,
            @RequestParam(defaultValue = "ALL") View view,
            @RequestParam(required = false) UUID onlyStore,
            @RequestParam(defaultValue = "ALL") Cadencier cadencier,
            @RequestParam(defaultValue = "ALL") Suppliers suppliers,
            @RequestParam(defaultValue = "NAME") Sort sort,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, principal.getId(), new PurchasePriceComparisonService.Request(from, to, stores,
                query, nomenclatures, view, onlyStore, cadencier, suppliers, sort, offset, limit));
    }

    /** Artykuły innych sklepów raportu do połączenia z artykułem {@code itm8} sklepu {@code sourceStore}. */
    @GetMapping("/link-candidates")
    public List<PurchasePriceComparison.LinkTarget> linkCandidates(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<UUID> stores,
            @RequestParam UUID sourceStore,
            @RequestParam String itm8,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.linkCandidates(storeId, principal.getId(), from, to, stores, sourceStore, itm8);
    }

    /** Bon dostawy przyjęcia PZ sklepu z raportu. */
    @GetMapping("/stores/{documentStoreId}/documents/{documentId}/delivery-note")
    @PreAuthorize("hasAnyAuthority('REPORT_STORE_ARTICLES:VIEW', 'REPORT_PRICE_OPPORTUNITIES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public ResponseEntity<byte[]> deliveryNote(@PathVariable UUID storeId, @PathVariable UUID documentStoreId,
            @PathVariable UUID documentId, @AuthenticationPrincipal AppUserPrincipal principal) {
        var file = service.deliveryNote(storeId, principal.getId(), documentStoreId, documentId);
        return file(file.fileName(), file.contentType(), file.content());
    }

    /** Faktura KSeF przyjęcia PZ sklepu z raportu (PDF). */
    @GetMapping("/stores/{documentStoreId}/documents/{documentId}/invoice")
    @PreAuthorize("hasAnyAuthority('REPORT_STORE_ARTICLES:VIEW', 'REPORT_PRICE_OPPORTUNITIES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public ResponseEntity<byte[]> invoice(@PathVariable UUID storeId, @PathVariable UUID documentStoreId,
            @PathVariable UUID documentId, @AuthenticationPrincipal AppUserPrincipal principal) {
        var file = service.invoice(storeId, principal.getId(), documentStoreId, documentId);
        return file(file.fileName(), file.contentType(), file.content());
    }

    private static ResponseEntity<byte[]> file(String fileName, String contentType, byte[] content) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(contentType))
                .body(content);
    }
}
