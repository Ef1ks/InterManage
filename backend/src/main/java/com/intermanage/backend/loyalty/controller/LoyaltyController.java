package com.intermanage.backend.loyalty.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.loyalty.dto.LoyaltyStatus;
import com.intermanage.backend.loyalty.service.LoyaltyCalculationService;

/**
 * Wierność na bieżąco (Raporty sprzedaży → Wierność): {@code GET /api/stores/{storeId}/reports/loyalty?from=&to=}
 * (REPORT_LOYALTY:VIEW, najwyżej 366 dni) i {@code PUT .../loyalty/categories/{categoryId}} z {@code {regionCode}} (REPORT_LOYALTY:EDIT):
 * wiersz wierności dla kategorii pliku obrotów w tym sklepie, puste = nie liczyć.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/loyalty")
public class LoyaltyController {

    private final LoyaltyCalculationService loyalty;

    public LoyaltyController(LoyaltyCalculationService loyalty) {
        this.loyalty = loyalty;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('REPORT_LOYALTY:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public LoyaltyStatus status(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return loyalty.status(storeId, from, to);
    }

    /** Wybór sklepu: do którego wiersza wierności idzie zakup DDD z kategorii pliku obrotów. */
    public record TargetRequest(String regionCode) {
    }

    @PutMapping("/categories/{categoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('REPORT_LOYALTY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public void setTarget(@PathVariable UUID storeId, @PathVariable UUID categoryId,
            @RequestBody TargetRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        loyalty.setTarget(storeId, categoryId, request.regionCode(), principal.getId());
    }
}
