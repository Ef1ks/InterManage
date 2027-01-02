package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.service.TodaySalesMacroService;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.TodayPanel;
import com.intermanage.backend.sales.dto.TodaySalesReport;
import com.intermanage.backend.sales.service.TodaySalesService;

/**
 * Sprzedaż trwającego dnia.
 *
 * <pre>
 * GET  /api/stores/{storeId}/reports/today                       panel „Dzisiaj”, bez marży (DASHBOARD albo SALES)
 * GET  /api/stores/{storeId}/reports/today-sales                 po nomenklaturze (SALES:VIEW)
 * GET  /api/stores/{storeId}/reports/today-sales/articles?code=  artykuły podrodziny, pusty kod = bez nomenklatury
 * POST /api/stores/{storeId}/reports/today-sales/run             „Pobierz teraz” (STORE_AGENT:EDIT)
 * </pre>
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports")
public class TodaySalesController {

    private static final String PANEL = "hasAnyAuthority('DASHBOARD:VIEW', 'SALES:VIEW') and " + Access.STORE;
    private static final String SALES = "hasAuthority('REPORT_TODAY_SALES:VIEW') and " + Access.STORE;
    private static final String RUN = "hasAuthority('STORE_AGENT:EDIT') and " + Access.STORE;

    private final TodaySalesService today;
    private final TodaySalesMacroService macros;

    public TodaySalesController(TodaySalesService today, TodaySalesMacroService macros) {
        this.today = today;
        this.macros = macros;
    }

    @GetMapping("/today")
    @PreAuthorize(PANEL)
    public TodayPanel panel(@PathVariable UUID storeId) {
        return today.panel(storeId);
    }

    @GetMapping("/today-sales")
    @PreAuthorize(SALES)
    public TodaySalesReport report(@PathVariable UUID storeId) {
        return today.report(storeId);
    }

    @GetMapping("/today-sales/articles")
    @PreAuthorize(SALES)
    public List<TodaySalesReport.Article> articles(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "") String code) {
        return today.articles(storeId, code);
    }

    @PostMapping("/today-sales/run")
    @PreAuthorize(RUN)
    public AgentMacroApi.Job run(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.runNow(storeId, principal.getId());
    }
}
