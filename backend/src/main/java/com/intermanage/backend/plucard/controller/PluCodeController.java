package com.intermanage.backend.plucard.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.plucard.dto.PluCardArticle;
import com.intermanage.backend.plucard.dto.PluCodeBatchRequest;
import com.intermanage.backend.plucard.dto.PluCodeCreateRequest;
import com.intermanage.backend.plucard.dto.PluCodeLabelsRequest;
import com.intermanage.backend.plucard.dto.PluCodeResponse;
import com.intermanage.backend.plucard.dto.PluCodeRetryRequest;
import com.intermanage.backend.plucard.service.PluCodeService;

import jakarta.validation.Valid;

/**
 * Kod PLU dla artykułu na prośbę z asystenta AI: wolny kod 24 (gdy artykuł go nie ma) i makro Karty PLU. Narzędzie
 * Wprowadzania danych jak dopięcie kodów, więc {@code DATA_ENTRY}: odczyt VIEW, zlecenia i ich zmiany EDIT.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/plu-codes")
public class PluCodeController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('DATA_TOOLS:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('ARTICLE_CHANGES:VIEW')" + STORE;

    private final PluCodeService service;

    public PluCodeController(PluCodeService service) {
        this.service = service;
    }

    /** Okno „Zmień Kartę PLU” na karcie artykułu: numer, teksty wpisane ostatnio z programu i stan zlecenia. */
    @GetMapping("/article")
    @PreAuthorize(VIEW)
    public PluCardArticle article(@PathVariable UUID storeId, @RequestParam String itm8) {
        return service.cardArticle(storeId, itm8);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public PluCodeResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    public PluCodeResponse create(@PathVariable UUID storeId, @Valid @RequestBody PluCodeCreateRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/batch")
    @PreAuthorize(EDIT)
    public List<PluCodeResponse> createAll(@PathVariable UUID storeId, @Valid @RequestBody PluCodeBatchRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.createAll(storeId, request.items(), principal.getId());
    }

    @PostMapping("/retry")
    @PreAuthorize(EDIT)
    public List<PluCodeResponse> retryAll(@PathVariable UUID storeId, @Valid @RequestBody PluCodeRetryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retryAll(storeId, request.ids(), principal.getId());
    }

    /** Cenówki z telefonu: plik zapisuje komputer sklepu. VIEW jak cenówki z Wprowadzania danych. */
    @PostMapping("/labels")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void labels(@PathVariable UUID storeId, @Valid @RequestBody PluCodeLabelsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.queueLabels(storeId, request.ids(), principal.getId(), principal.getUsername());
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT)
    public PluCodeResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(EDIT)
    public PluCodeResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public PluCodeResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
