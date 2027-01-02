package com.intermanage.backend.sales.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.MarginGapReport;
import com.intermanage.backend.sales.service.MarginGapService;

/** Gorsza marża wobec innego sklepu (tryb porównania sprzedaży ze sklepem). */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/margin-gap")
@PreAuthorize("hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class MarginGapController {

    private final MarginGapService service;

    public MarginGapController(MarginGapService service) {
        this.service = service;
    }

    /**
     * Jeden poziom drzewa pod {@code parent} (pusty = rejony, kod podrodziny albo {@code unassigned=true} =
     * artykuły). {@code worseOnly} zostawia artykuły z marżą % niższą o {@code minGap} p.p. (przy {@code minQuantity}
     * sztukach i {@code minSale} zł sprzedaży brutto), a {@code reason} tylko z tym powodem.
     */
    @GetMapping
    public MarginGapReport report(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam UUID compareStore,
            @RequestParam(required = false) String parent,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(defaultValue = "SALES") MarginGapReport.Basis basis,
            @RequestParam(defaultValue = "false") boolean worseOnly,
            @RequestParam(required = false) BigDecimal minGap,
            @RequestParam(required = false) BigDecimal minQuantity,
            @RequestParam(required = false) BigDecimal minSale,
            @RequestParam(required = false) MarginGapReport.Reason reason,
            @RequestParam(required = false) List<String> nomenclatures,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, principal.getId(), new MarginGapService.Request(from, to, compareStore, parent,
                unassigned, basis, worseOnly, minGap, minQuantity, minSale, reason, nomenclatures));
    }
}
