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
import com.intermanage.backend.sales.dto.ReportTableRequest;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.sales.service.ReportTableService;

import jakarta.validation.Valid;

/**
 * Excel i wydruk tabeli dowolnego raportu z danymi z ekranu. Serwer składa tylko plik z tego, co przysłała
 * przeglądarka (raport ten użytkownik już widzi), więc wystarczy dostęp do sklepu.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/table")
public class ReportTableController {

    private final ReportTableService tableService;

    public ReportTableController(ReportTableService tableService) {
        this.tableService = tableService;
    }

    @PostMapping("/xlsx")
    @PreAuthorize(Access.STORE)
    public ResponseEntity<byte[]> xlsx(@PathVariable UUID storeId, @Valid @RequestBody ReportTableRequest request) {
        return file(tableService.xlsx(storeId, request));
    }

    @PostMapping("/pdf")
    @PreAuthorize(Access.STORE)
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @Valid @RequestBody ReportTableRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return file(tableService.pdf(storeId, request, principal.getId()));
    }

    private static ResponseEntity<byte[]> file(ExportFile file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
