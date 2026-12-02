package com.intermanage.backend.sales.controller;

import java.time.YearMonth;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.sales.dto.TurnoverFileResult;
import com.intermanage.backend.sales.service.TurnoverFileService;

/** Plik obrotów z dostawcami: szablon z portalu wraca z zakupem netto sklepu w kategoriach. Niczego nie zapisuje. */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/supplier-turnover/file")
public class TurnoverFileController {

    private final TurnoverFileService turnover;

    public TurnoverFileController(TurnoverFileService turnover) {
        this.turnover = turnover;
    }

    /** Multipart {@code file} (CSV) i opcjonalnie {@code month} ("2026-11"; bez niego miesiąc z pliku). */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('SALES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public TurnoverFileResult fill(@PathVariable UUID storeId, @RequestParam(required = false) MultipartFile file,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return turnover.fill(storeId, file, month);
    }
}
