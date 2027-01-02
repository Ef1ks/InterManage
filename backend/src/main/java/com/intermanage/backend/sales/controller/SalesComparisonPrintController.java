package com.intermanage.backend.sales.controller;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.SalesComparisonPrintRequest;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.sales.service.SalesComparisonPrintService;

import jakarta.validation.Valid;

/** Wydruk porównania sprzedaży (POST, bo lista rozwiniętych pozycji bywa długa). */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/sales-comparison")
@PreAuthorize("hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') and " + Access.STORE)
public class SalesComparisonPrintController {

    private final SalesComparisonPrintService service;

    public SalesComparisonPrintController(SalesComparisonPrintService service) {
        this.service = service;
    }

    @PostMapping("/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @Valid @RequestBody SalesComparisonPrintRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ExportFile file = service.pdf(storeId, request, principal.getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
