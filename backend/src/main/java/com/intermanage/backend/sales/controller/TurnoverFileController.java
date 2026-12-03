package com.intermanage.backend.sales.controller;

import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

import com.intermanage.backend.common.exception.ApiException;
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

    /**
     * Multipart {@code file} (CSV), opcjonalnie {@code month} ("2026-11"; bez niego miesiąc z pliku) i decyzje przy
     * powtórzonych kodach nomenklatury: {@code choice=NIP|kod=idKategorii,idKategorii} (kilka).
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('SALES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public TurnoverFileResult fill(@PathVariable UUID storeId, @RequestParam(required = false) MultipartFile file,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(name = "choice", required = false) List<String> choice) {
        return turnover.fill(storeId, file, month, choices(choice));
    }

    private static Map<String, Set<UUID>> choices(List<String> values) {
        Map<String, Set<UUID>> result = new HashMap<>();
        for (String value : values == null ? List.<String>of() : values) {
            int split = value.lastIndexOf('=');
            if (split <= 0) {
                throw ApiException.badRequest("Nieprawidłowy wybór kolumny");
            }
            Set<UUID> ids = new HashSet<>();
            for (String id : value.substring(split + 1).split(",")) {
                if (!id.isBlank()) {
                    try {
                        ids.add(UUID.fromString(id.strip()));
                    } catch (IllegalArgumentException exception) {
                        throw ApiException.badRequest("Nieprawidłowy wybór kolumny");
                    }
                }
            }
            result.put(value.substring(0, split), ids);
        }
        return result;
    }
}
