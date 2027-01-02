package com.intermanage.backend.market.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.market.dto.HourlySalesReport;
import com.intermanage.backend.market.dto.MarketAccountRequest;
import com.intermanage.backend.market.dto.MarketDaysRequest;
import com.intermanage.backend.market.dto.MarketStatus;
import com.intermanage.backend.market.dto.TillPriceChangesReport;
import com.intermanage.backend.market.service.MarketAccountService;
import com.intermanage.backend.market.service.MarketAnalysisService;
import com.intermanage.backend.market.service.MarketReportService;

import jakarta.validation.Valid;

/**
 * Program kasowy Market: logowanie sklepu (Ustawienia sklepu → Agent sklepu), pobieranie dni (Import danych) i raporty.
 *
 * <pre>
 * GET  /api/stores/{storeId}/market                  stan pobierania, bez hasła (STORE_AGENT albo IMPORTS)
 * PUT  /api/stores/{storeId}/market/account          {login, password}; puste hasło zostawia zapisane (STORE_AGENT:EDIT)
 * POST /api/stores/{storeId}/market/run              sprzedaż godzinowa za dziś od razu (STORE_AGENT:EDIT)
 * POST /api/stores/{storeId}/market/days             {reports, from, to, again}: starsze dni do kolejki (IMPORTS:EDIT)
 * GET  /api/stores/{storeId}/reports/hourly-sales?day=&previousDay=
 * GET  /api/stores/{storeId}/reports/till-price-changes?from=&to=   nazwiska kasjerów tylko od rangi Kierownik
 * </pre>
 */
@RestController
@RequestMapping("/api/stores/{storeId}")
public class MarketController {

    private static final String STATUS = "hasAnyAuthority('STORE_AGENT:VIEW', 'IMPORTS:VIEW') and " + Access.STORE;
    private static final String SETTINGS = "hasAuthority('STORE_AGENT:EDIT') and " + Access.STORE;
    private static final String IMPORTS = "hasAuthority('IMPORTS:EDIT') and " + Access.STORE;
    private static final String HOURLY = "hasAuthority('REPORT_HOURLY_SALES:VIEW') and " + Access.STORE;
    private static final String TILL_PRICES = "hasAuthority('REPORT_TILL_PRICES:VIEW') and " + Access.STORE;

    private final MarketAccountService accounts;
    private final MarketReportService reports;
    private final MarketAnalysisService analysis;

    public MarketController(MarketAccountService accounts, MarketReportService reports, MarketAnalysisService analysis) {
        this.accounts = accounts;
        this.reports = reports;
        this.analysis = analysis;
    }

    @GetMapping("/market")
    @PreAuthorize(STATUS)
    public MarketStatus status(@PathVariable UUID storeId) {
        return reports.status(storeId);
    }

    @PutMapping("/market/account")
    @PreAuthorize(SETTINGS)
    public MarketStatus save(@PathVariable UUID storeId, @Valid @RequestBody MarketAccountRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        accounts.save(storeId, request, principal.getId());
        return reports.status(storeId);
    }

    @PostMapping("/market/run")
    @PreAuthorize(SETTINGS)
    public AgentMacroApi.Job run(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return reports.runNow(storeId, principal.getId());
    }

    @PostMapping("/market/days")
    @PreAuthorize(IMPORTS)
    public MarketStatus days(@PathVariable UUID storeId, @Valid @RequestBody MarketDaysRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return reports.request(storeId, request, principal.getId());
    }

    @GetMapping("/reports/hourly-sales")
    @PreAuthorize(HOURLY)
    public HourlySalesReport hourlySales(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousDay) {
        return analysis.hourly(storeId, day, previousDay);
    }

    @GetMapping("/reports/till-price-changes")
    @PreAuthorize(TILL_PRICES)
    public TillPriceChangesReport tillPriceChanges(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return analysis.priceChanges(storeId, principal.getId(), from, to);
    }
}
