package com.intermanage.backend.salefix.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.salefix.dto.SaleFixCreateRequest;
import com.intermanage.backend.salefix.dto.SaleFixResponse;
import com.intermanage.backend.salefix.service.SaleFixService;

import jakarta.validation.Valid;

/**
 * Naprawa kart artykułów z asystenta AI (jednostka miary, Przejście na kasy, VAT 0). Stan zlecenia jest przy
 * propozycji w rozmowie, więc osobnego odczytu nie ma.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/sale-fixes")
@PreAuthorize("hasAuthority('ARTICLE_CHANGES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class SaleFixController {

    private final SaleFixService service;

    public SaleFixController(SaleFixService service) {
        this.service = service;
    }

    @PostMapping
    public SaleFixResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody SaleFixCreateRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    public SaleFixResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    public SaleFixResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public SaleFixResponse restore(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(storeId, id, principal.getId());
    }
}
