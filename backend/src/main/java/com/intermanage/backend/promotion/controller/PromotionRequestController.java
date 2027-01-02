package com.intermanage.backend.promotion.controller;

import java.util.List;
import java.util.UUID;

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
import com.intermanage.backend.promotion.dto.PriceChangeArticle;
import com.intermanage.backend.promotion.dto.PromotionCreateRequest;
import com.intermanage.backend.promotion.dto.PromotionRequestResponse;
import com.intermanage.backend.promotion.service.PromotionRequestService;

import jakarta.validation.Valid;

/**
 * Promocje zakładane z asystenta AI oraz zmiany ceny z asystenta i z karty artykułu. Poza {@code ARTICLE_CHANGES:VIEW} serwis wymaga rangi Kierownik albo wyższej. Stan
 * zlecenia jest przy propozycji w rozmowie, a zmiany ceny artykułu także w {@code /article}.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/promotion-requests")
@PreAuthorize("hasAuthority('ARTICLE_CHANGES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class PromotionRequestController {

    private final PromotionRequestService service;

    public PromotionRequestController(PromotionRequestService service) {
        this.service = service;
    }

    /** Okno „Zmień cenę” na karcie artykułu: obecne ceny, wymagana marża i stan ostatniej zmiany. */
    @GetMapping("/article")
    @PreAuthorize("hasAuthority('DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public PriceChangeArticle article(@PathVariable UUID storeId, @RequestParam String itm8,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.priceArticle(storeId, itm8, principal.getId());
    }

    @PostMapping
    public List<PromotionRequestResponse> create(@PathVariable UUID storeId,
            @Valid @RequestBody PromotionCreateRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    public PromotionRequestResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    public PromotionRequestResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public PromotionRequestResponse restore(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(storeId, id, principal.getId());
    }
}
