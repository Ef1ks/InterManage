package com.intermanage.backend.pricecheck.controller;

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
import com.intermanage.backend.pricecheck.dto.PriceOpportunityReport;
import com.intermanage.backend.pricecheck.service.PriceOpportunityService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Okazje cenowe (kafelek w Raportach): mocne artykuły, na których można podnieść cenę albo kupić taniej. Uzasadnienia
 * AI to też odczyt raportu (zapisują się tylko jako pamięć odpowiedzi modelu), więc wystarcza {@code REPORT_PRICE_OPPORTUNITIES:VIEW}.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/price-opportunities")
@PreAuthorize("hasAuthority('REPORT_PRICE_OPPORTUNITIES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class PriceOpportunityController {

    private final PriceOpportunityService service;

    public PriceOpportunityController(PriceOpportunityService service) {
        this.service = service;
    }

    public record NotesRequest(@NotNull @Size(max = PriceOpportunityService.NOTE_BATCH) List<String> itm8s) {
    }

    @GetMapping
    public PriceOpportunityReport report(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "" + PriceOpportunityService.DEFAULT_DAYS) int days,
            @RequestParam(required = false) List<String> nomenclatures,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, principal.getId(), new PriceOpportunityService.Request(days, nomenclatures));
    }

    /** Uzasadnienia AI wybranych wierszy: zapisane od razu, brakujące jednym zapytaniem do modelu. */
    @PostMapping("/notes")
    public List<PriceOpportunityReport.NoteItem> notes(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "" + PriceOpportunityService.DEFAULT_DAYS) int days,
            @Valid @RequestBody NotesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.notes(storeId, principal.getId(), days, request.itm8s());
    }
}
