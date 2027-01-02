package com.intermanage.backend.produce.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.produce.dto.ProduceLinkCandidate;
import com.intermanage.backend.produce.dto.ProduceOverview;
import com.intermanage.backend.produce.dto.ProducePriceRequest;
import com.intermanage.backend.produce.dto.ProducePriceResult;
import com.intermanage.backend.produce.service.ProduceService;

import jakarta.validation.Valid;

/**
 * Kontrola cen zakupów świeżych: jak dostawa z bazy i wprowadzanie danych ({@code PRODUCE_PRICES:VIEW}), bo ceny warzyw ustala ten, kto
 * wprowadza dostawy; nowe ceny to pliki i makra dla programu sklepu (praca narzędziem).
 */
@RestController
@RequestMapping("/api/stores/{storeId}/produce")
public class ProduceController {

    private static final String ACCESS =
            "hasAuthority('PRODUCE_PRICES:VIEW') and @storeAccess.canAccess(authentication, #storeId)";

    private final ProduceService produce;

    public ProduceController(ProduceService produce) {
        this.produce = produce;
    }

    @GetMapping
    @PreAuthorize(ACCESS)
    public ProduceOverview overview(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return produce.overview(storeId, principal.getId());
    }

    @PostMapping("/prices")
    @PreAuthorize(ACCESS)
    public ProducePriceResult changePrices(@PathVariable UUID storeId, @Valid @RequestBody ProducePriceRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return produce.changePrices(storeId, request, principal.getId(), principal.getUsername());
    }

    @GetMapping("/batches/{batchId}/pdf")
    @PreAuthorize(ACCESS)
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @PathVariable UUID batchId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DocumentService.ExportFile file = produce.pdf(storeId, batchId, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(file.content());
    }

    /** Akceptacja całej dostawy: pozycje zostają w obecnej cenie, dostawa znika z tabeli. */
    @PostMapping("/batches/{batchId}/accept")
    @PreAuthorize(ACCESS)
    public void acceptBatch(@PathVariable UUID storeId, @PathVariable UUID batchId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        produce.acceptBatch(storeId, batchId, principal.getId());
    }

    /** Cofnięcie akceptacji dostawy („Przywróć”). */
    @PostMapping("/batches/{batchId}/restore")
    @PreAuthorize(ACCESS)
    public void restoreBatch(@PathVariable UUID storeId, @PathVariable UUID batchId) {
        produce.restoreBatch(storeId, batchId);
    }

    /** Warzywa innego sklepu do okna łączenia artykułów. */
    @GetMapping("/link-candidates")
    @PreAuthorize(ACCESS)
    public List<ProduceLinkCandidate> linkCandidates(@PathVariable UUID storeId, @RequestParam UUID store,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return produce.linkCandidates(storeId, store, principal.getId());
    }
}
