package com.intermanage.backend.stocktake.controller;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.stocktake.dto.AnomalyDtos;
import com.intermanage.backend.stocktake.service.StocktakeAnomalyService;

import jakarta.validation.Valid;

/** Anomalie inwentaryzacji; {@code sourceId} to wgrany wydruk (Weryfikacja inwentury) albo trwająca inwentaryzacja. */
@RestController
@RequestMapping("/api/stores/{storeId}/stocktake-anomalies/{sourceId}")
public class StocktakeAnomalyController {

    private static final String VIEW = "hasAnyAuthority('STOCKTAKE:VIEW', 'INVENTORY_COUNT:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAnyAuthority('STOCKTAKE:EDIT', 'INVENTORY_COUNT:EDIT') and " + Access.STORE;

    private final StocktakeAnomalyService service;

    public StocktakeAnomalyController(StocktakeAnomalyService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public AnomalyDtos.Overview overview(@PathVariable UUID storeId, @PathVariable UUID sourceId) {
        return service.overview(storeId, sourceId);
    }

    @PutMapping("/previous-date")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setPreviousDate(@PathVariable UUID storeId, @PathVariable UUID sourceId,
            @Valid @RequestBody AnomalyDtos.DateRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        service.setPreviousDate(storeId, sourceId, request.previousDate(), principal.getId());
    }

    @PostMapping("/reports")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void start(@PathVariable UUID storeId, @PathVariable UUID sourceId,
            @Valid @RequestBody AnomalyDtos.StartRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.start(storeId, sourceId, request.regions(), principal.getId());
    }

    @GetMapping("/reports/{reportId}")
    @PreAuthorize(VIEW)
    public AnomalyDtos.Details report(@PathVariable UUID storeId, @PathVariable UUID sourceId,
            @PathVariable UUID reportId) {
        return service.report(storeId, sourceId, reportId);
    }

    @GetMapping("/reports/{reportId}/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @PathVariable UUID sourceId,
            @PathVariable UUID reportId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("anomalie-inwentaryzacji.pdf", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(service.pdf(storeId, sourceId, reportId, principal.getUsername()));
    }

    /** „Sprawdzone” przy pozycji raportu i jego cofnięcie. */
    @PostMapping("/checks")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void check(@PathVariable UUID storeId, @PathVariable UUID sourceId,
            @Valid @RequestBody AnomalyDtos.CheckRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.check(storeId, sourceId, request, principal.getId());
    }
}
