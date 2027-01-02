package com.intermanage.backend.sales.controller;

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
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.PeriodSalesReport;
import com.intermanage.backend.sales.dto.PeriodSalesRequest;
import com.intermanage.backend.sales.dto.PeriodSalesSlice;
import com.intermanage.backend.sales.service.PeriodSalesService;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;

/** Sprzedaż za okres po nomenklaturze z filtrami, artykuły podrodziny i wydruk do wybranego poziomu. */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/period-sales")
@PreAuthorize("hasAuthority('REPORT_PERIOD_SALES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class PeriodSalesController {

    private final PeriodSalesService service;

    public PeriodSalesController(PeriodSalesService service) {
        this.service = service;
    }

    /**
     * {@code compareStore}: drugi sklep (swój albo zaprzyjaźniony) z tymi samymi filtrami obok naszego.
     * {@code joinStores}: sklepy, których sprzedaż jest zsumowana z naszą.
     */
    @GetMapping
    public PeriodSalesReport report(@PathVariable UUID storeId, @ModelAttribute PeriodSalesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, request, principal.getId());
    }

    /** Artykuły podrodziny {@code parent} ({@code brak} = bez nomenklatury) z tymi samymi filtrami. */
    @GetMapping("/articles")
    public List<PeriodSalesReport.Article> articles(@PathVariable UUID storeId,
            @ModelAttribute PeriodSalesRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.articles(storeId, request, principal.getId());
    }

    /** Sumy okresów podziału ({@code breakdown}, {@code weekStart}) z tymi samymi filtrami, do podglądu na ekranie. */
    @GetMapping("/periods")
    public List<PeriodSalesSlice> periods(@PathVariable UUID storeId, @ModelAttribute PeriodSalesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.periods(storeId, request, principal.getId());
    }

    /** EAN-y wszystkich artykułów raportu (te same filtry) do pliku .lst, od największej sprzedaży. */
    @GetMapping("/eans")
    public List<String> eans(@PathVariable UUID storeId, @ModelAttribute PeriodSalesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.eans(storeId, request, principal.getId());
    }

    /**
     * Wydruk PDF: te same filtry, {@code depth} = REGION, FAMILY (domyślnie), SUBFAMILY albo ARTICLE; bez drugiego
     * sklepu (porównanie ma Excel).
     */
    @GetMapping("/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @ModelAttribute PeriodSalesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ExportFile file = service.pdf(storeId, request, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    /** Excel z tymi samymi filtrami i poziomem ({@code depth}) co wydruk, z kolumnami drugiego sklepu. */
    @GetMapping("/xlsx")
    public ResponseEntity<byte[]> xlsx(@PathVariable UUID storeId, @ModelAttribute PeriodSalesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ExportFile file = service.xlsx(storeId, request, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
